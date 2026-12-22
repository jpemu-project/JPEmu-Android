// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** 空き容量が足りない */
class NoSpaceException(val needMb: Long) : Exception()

/** ディスクの1枚 */
data class Disc(val docId: String, val name: String)

/**
 * 遊ぶために、ROM を作業用の場所（アプリのキャッシュ）に写す。コアは、選んだフォルダの中を直接は読めないため。
 * 大きなゲームで毎回待たなくてよいように、最後に遊んだ1本は残しておき、同じものならそのまま使う。
 */
class RomLoader(private val ctx: Context, val tree: Uri, private val sys: GameSystem, private val dir: File) {
    private val resolver = ctx.contentResolver

    private fun uri(docId: String) = RomScanner.docUri(tree, docId)
    private fun open(docId: String): InputStream = resolver.openInputStream(uri(docId)) ?: throw IllegalStateException("cannot open")

    /** 何枚組かのゲームなら、その全部（順番どおり）。1枚だけなら空 */
    fun discs(docId: String, name: String): List<Disc> {
        if (!sys.disc) return emptyList()
        val near = RomScanner.children(ctx, tree, RomScanner.parentOf(ctx, tree, docId)).filter { !it.isDir }
        val names = if (DiscFiles.ext(name) == "m3u") DiscFiles.m3u(DiscFiles.decode(open(docId).use { it.readBytes() }))
            else DiscFiles.sameSet(name, near.map { it.name }.filter(sys::acceptsExtension))
        return names.mapNotNull { n -> near.firstOrNull { it.name.equals(n, ignoreCase = true) }?.let { Disc(it.docId, it.name) } }
    }

    /** 写して、コアに渡すファイルを返す。progress は 0〜1（分からなければ呼ばない） */
    fun prepare(docId: String, name: String, progress: (Float) -> Unit): File {
        dir.mkdirs()
        val info = info(docId)
        // 目次があるゲームは、中のファイルだけが変わることもあるので、その大きさと日時も見る
        val sheet = if (DiscFiles.isSheet(name)) Sheet(docId, name) else null
        val key = "${sys.id}|$docId|${info.first}|${info.second}" + sheet?.files.orEmpty().joinToString("") { "|${it.size}|${it.lastModified}" }
        reuse(key)?.let { return it }
        dir.listFiles()?.forEach { it.deleteRecursively() }   // 前に遊んだものは消す

        val ext = DiscFiles.ext(name)
        val out = when {
            ext == "zip" -> unzip(docId, name, info.first, progress)
            sheet != null -> copySheet(sheet, progress)
            else -> {
                checkSpace(info.first)
                File(dir, RomScanner.safe(name)).also { f -> open(docId).use { copy(it, f, Meter(info.first, progress)) } }
            }
        }
        // 大きさも控えておく（キャッシュは、端末の空きが減ると一部だけ消されることがある）
        if (info.first > 0) File(dir, KEY).writeText(
            (listOf(key, out.relativeTo(dir).path) + dir.walkTopDown().filter { it.isFile && it.name != KEY }.map { "${it.length()}\t${it.relativeTo(dir).path}" }).joinToString("\n")
        )
        return out
    }

    private fun reuse(key: String): File? {
        val lines = File(dir, KEY).takeIf { it.exists() }?.readLines() ?: return null
        if (lines.size < 3 || lines[0] != key) return null
        val whole = lines.drop(2).all { l -> File(dir, l.substringAfter('\t')).length() == l.substringBefore('\t').toLongOrNull() }
        return if (whole) File(dir, lines[1]) else null
    }

    /** 大きさと更新日時 */
    private fun info(docId: String): Pair<Long, Long> {
        val cols = arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        return try {
            resolver.query(uri(docId), cols, null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null }
        } catch (_: Exception) { null } ?: (0L to 0L)
    }

    private fun checkSpace(size: Long) {
        // 端末がいっぱいにならないように、少し余らせる
        if (dir.usableSpace < size + (200L shl 20)) throw NoSpaceException((size shr 20) + 200)
    }

    /** 目次のファイルと、そこに書いてあるファイル */
    private inner class Sheet(docId: String, val name: String) {
        val text = DiscFiles.decode(open(docId).use { it.readBytes() })
        val files: List<DocFile> = run {
            val near = RomScanner.children(ctx, tree, RomScanner.parentOf(ctx, tree, docId))
            DiscFiles.namesIn(name, text).mapNotNull { n ->
                near.firstOrNull { it.name.equals(n, ignoreCase = true) }
                    ?: if (DiscFiles.ext(name) == "ccd" && n.endsWith(".sub")) null else throw IllegalStateException("not found: $n")
            }
        }
    }

    /** 目次のファイルと、そこに書いてあるファイルをまとめて写す */
    private fun copySheet(s: Sheet, progress: (Float) -> Unit): File {
        checkSpace(s.files.sumOf { it.size })
        val meter = Meter(s.files.sumOf { it.size }, progress)
        // 日本語の名前を読めないコアがあるので、中のファイルは番号の名前にする
        val short = DiscFiles.shortNames(s.name, s.text)
        s.files.forEach { f -> open(f.docId).use { copy(it, File(dir, short(f.name)), meter) } }
        val sheet = File(dir, if (DiscFiles.ext(s.name) == "ccd") "game.ccd" else RomScanner.safe(s.name))
        sheet.writeText(DiscFiles.rename(s.name, s.text, short))
        return sheet
    }

    /** ZIP の中の、この機種のファイル（extensions の順に優先し、同じなら一番大きいもの）を取り出す */
    private fun unzip(docId: String, name: String, size: Long, progress: (Float) -> Unit): File {
        // 進み具合は、読んだ ZIP の量で数える
        val meter = Meter(size, progress)
        val counting = object : InputStream() {
            val s = open(docId)
            override fun read(): Int = s.read().also { if (it >= 0) meter.add(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = s.read(b, off, len).also { if (it > 0) meter.add(it) }
            override fun close() = s.close()
        }
        val order = sys.extensions.toList()
        fun rank(n: String) = order.indexOf(DiscFiles.ext(n)).let { if (it < 0) Int.MAX_VALUE else it }
        var best: File? = null
        var bestName = ""
        var count = 0
        val entries = mutableListOf<Pair<String, File>>()   // CD のゲームの、出したファイル全部
        ZipInputStream(counting.buffered(1 shl 16), RomScanner.ZIP_NAMES).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val inner = e.name.substringAfterLast('/')
                // CD のゲームは、目次と組になっているファイルも要るので、全部を残す
                if (!sys.disc && best != null && rank(inner) > rank(bestName)) continue
                if (e.size > 0) checkSpace(e.size)
                // 別のフォルダに同じ名前のファイルがあることがあるので、1つずつ別の場所に置く
                val f = File(dir, "${count++}/${RomScanner.safe(inner)}")
                f.parentFile?.mkdirs()
                copy(zip, f, null)
                val cur = best
                if (cur == null || rank(inner) < rank(bestName) || (rank(inner) == rank(bestName) && f.length() > cur.length())) {
                    if (!sys.disc) cur?.parentFile?.deleteRecursively()
                    best = f
                    bestName = e.name
                } else if (!sys.disc) f.parentFile?.deleteRecursively()
                if (sys.disc) entries.add(e.name to f)
            }
        }
        val b = best ?: throw IllegalStateException("empty zip: $name")
        return if (DiscFiles.isSheet(b.name)) gather(b, bestName, entries) else b
    }

    /** ZIP から出した目次と、そこに書いてあるファイルを、1つのフォルダに番号の名前でまとめる（copySheet と同じ形） */
    private fun gather(sheet: File, path: String, entries: List<Pair<String, File>>): File {
        val name = path.substringAfterLast('/')
        val folder = path.substringBeforeLast('/', "")
        val text = DiscFiles.decode(sheet.readBytes())
        val short = DiscFiles.shortNames(name, text)
        val to = File(dir, "disc").apply { mkdirs() }
        for (n in DiscFiles.namesIn(name, text)) {
            val same = entries.filter { it.first.substringAfterLast('/').equals(n, ignoreCase = true) }
            // 目次と同じフォルダ、その中のフォルダ、ほか、の順に探す
            val f = same.firstOrNull { it.first.substringBeforeLast('/', "") == folder } ?: same.firstOrNull { it.first.startsWith("$folder/") } ?: same.firstOrNull()
            if (f == null) { if (DiscFiles.ext(name) == "ccd" && n.endsWith(".sub")) continue else throw IllegalStateException("not found: $n") }
            if (!f.second.renameTo(File(to, short(n)))) throw IllegalStateException("cannot move $n")
        }
        val out = File(to, if (DiscFiles.ext(name) == "ccd") "game.ccd" else RomScanner.safe(name))
        out.writeText(DiscFiles.rename(name, text, short))
        dir.listFiles()?.forEach { if (it != to) it.deleteRecursively() }
        return out
    }

    private class Meter(val total: Long, val progress: (Float) -> Unit) {
        var done = 0L
        var shown = -1
        fun add(n: Int) {
            done += n
            if (total <= 0) return
            val p = (done * 100 / total).toInt().coerceAtMost(100)
            if (p != shown) { shown = p; progress(p / 100f) }
        }
    }

    private fun copy(i: InputStream, to: File, meter: Meter?) = to.outputStream().use { o ->
        val buf = ByteArray(1 shl 18)
        while (true) {
            val n = i.read(buf)
            if (n <= 0) break
            o.write(buf, 0, n)
            meter?.add(n)
        }
    }

    private companion object { const val KEY = "rom.key" }
}
