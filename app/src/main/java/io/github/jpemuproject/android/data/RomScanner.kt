// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

/** フォルダの中の1つのファイル（Storage Access Framework の文書） */
data class DocFile(
    val docId: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val lastModified: Long,
)

/**
 * ディスクシステムのディスクの先頭にある、ゲームの記号（3文字）。
 * ディスクは遊ぶと中身が書き変わり、CRC では見分けられないので、パッケージ画像はこの記号で探す。
 * CRC（32ビット）と同じ表に入れられるように、33ビット目を立てた数にする。
 */
object FdsCode {
    private val MARK = "*NINTENDO-HVC*".toByteArray()

    fun of(code: String): Long? =
        if (code.length != 3) null else code.fold(0x100L) { v, c -> (v shl 8) or (c.code and 0xFF).toLong() }

    /** ファイルの先頭（ヘッダーはあってもなくてもよい）から読む。ディスクシステムのディスクでなければ null */
    fun of(head: ByteArray, size: Int): Long? {
        for (at in intArrayOf(0, 16)) {
            if (size < at + 19 || head[at] != 1.toByte()) continue
            if (MARK.indices.all { head[at + 1 + it] == MARK[it] }) return of(String(head, at + 16, 3, Charsets.ISO_8859_1))
        }
        return null
    }
}

/** ROM のファイル。ZIP のときは innerName に中のファイル名が入る */
data class RomFile(
    val docId: String,
    val name: String,
    val size: Long,
    val lastModified: Long,
    val crc: Long,
    val crcNoHeader: Long?,          // ヘッダーを除いた CRC。ディスクシステムでは、代わりにゲームの記号（FdsCode）
    val innerName: String?,
)

/**
 * 選んでもらったフォルダ（ツリー）の中を見て、ROM の CRC32 を計算する。
 * 前回から変わっていないファイルは、保存しておいた CRC を使う。
 */
object RomScanner {
    /** ZIP の中のファイル名の文字コード（UTF-8 の印が無い ZIP は、日本で作られたものが多いので Shift_JIS として読む） */
    val ZIP_NAMES: java.nio.charset.Charset = java.nio.charset.Charset.forName("windows-31j")

    fun children(ctx: Context, tree: Uri, docId: String): List<DocFile> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = mutableListOf<DocFile>()
        try {
            ctx.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    out.add(
                        DocFile(
                            docId = c.getString(0),
                            name = c.getString(1) ?: "",
                            isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                            size = if (c.isNull(3)) 0 else c.getLong(3),
                            lastModified = if (c.isNull(4)) 0 else c.getLong(4),
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun rootDocId(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree)

    fun docUri(tree: Uri, docId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)

    /** フォルダの中（サブフォルダも3段まで）の、この機種の拡張子のファイル */
    fun listRoms(ctx: Context, tree: Uri, folderDocId: String, sys: GameSystem): List<DocFile> {
        val out = mutableListOf<DocFile>()
        fun walk(id: String, depth: Int) {
            for (f in children(ctx, tree, id)) {
                if (f.isDir) { if (depth < 3) walk(f.docId, depth + 1) }
                else if (sys.acceptsExtension(f.name)) out.add(f)
            }
        }
        walk(folderDocId, 0)
        return out
    }

    /** ROM の CRC を計算する（ZIP なら中のこの機種の ROM。いくつもあれば一番大きいもの） */
    fun compute(ctx: Context, tree: Uri, f: DocFile, sys: GameSystem): RomFile? {
        val input = ctx.contentResolver.openInputStream(docUri(tree, f.docId)) ?: return null
        input.use { s ->
            if (!f.name.endsWith(".zip", ignoreCase = true)) {
                val (crc, noHeader, _) = crc(s)
                return RomFile(f.docId, f.name, f.size, f.lastModified, crc, noHeader, null)
            }
            val zip = ZipInputStream(s.buffered(1 shl 16), ZIP_NAMES)
            var best: Triple<String, Pair<Long, Long?>, Long>? = null       // 名前, CRC, 大きさ
            var bestAny: Triple<String, Pair<Long, Long?>, Long>? = null
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val inner = e.name.substringAfterLast('/')
                val ext = inner.substringAfterLast('.', "").lowercase()
                val (crc, noHeader, size) = crc(zip)
                val t = Triple(e.name, crc to noHeader, size)
                if (ext in sys.extensions && (best == null || size > best.third)) best = t
                if (bestAny == null || size > bestAny.third) bestAny = t
            }
            val pick = best ?: bestAny ?: return null
            return RomFile(f.docId, f.name, f.size, f.lastModified, pick.second.first, pick.second.second, pick.first)
        }
    }

    /**
     * ファイル全体の CRC32 と、16バイトのヘッダー（iNES "NES\x1A"）を除いた CRC32 を同時に計算する。
     * ディスクシステムのディスクは、2つ目がゲームの記号になる。
     * 返す値：(全体, ヘッダーを除いたもの, 大きさ)
     */
    fun crc(s: InputStream): Triple<Long, Long?, Long> {
        val full = CRC32()
        var noHeader: CRC32? = null
        val buf = ByteArray(1 shl 16)
        var total = 0L
        var n = readAtLeast(s, buf, 64)
        val fds = FdsCode.of(buf, n)
        if (n > 0) {
            full.update(buf, 0, n)
            total += n
            if (n >= 16 && buf[3] == 0x1A.toByte() &&
                buf[0] == 'N'.code.toByte() && buf[1] == 'E'.code.toByte() && buf[2] == 'S'.code.toByte()
            ) {
                noHeader = CRC32().apply { update(buf, 16, n - 16) }
            }
        }
        while (true) {
            n = s.read(buf)
            if (n <= 0) break
            full.update(buf, 0, n)
            noHeader?.update(buf, 0, n)
            total += n
        }
        return Triple(full.value, fds ?: noHeader?.value, total)
    }

    private fun readAtLeast(s: InputStream, buf: ByteArray, min: Int): Int {
        var n = 0
        while (n < min) {
            val r = s.read(buf, n, buf.size - n)
            if (r <= 0) break
            n += r
        }
        return n
    }

    /** 遊ぶために ROM を作業用のファイルに写す（ZIP なら中のファイルを取り出す）。写したファイルを返す */
    fun extractForPlay(ctx: Context, docUri: Uri, name: String, sys: GameSystem, dir: File): File {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }   // 前に遊んだものは消す
        val input = ctx.contentResolver.openInputStream(docUri) ?: throw IllegalStateException("cannot open")
        input.use { s ->
            if (!name.endsWith(".zip", ignoreCase = true)) {
                val out = File(dir, safe(name))
                out.outputStream().use { copy(s, it) }
                return out
            }
            // ZIP：中のこの機種の拡張子のファイルのうち、一番大きいものを使う（無ければ一番大きいファイル）
            val zip = ZipInputStream(s.buffered(1 shl 16), ZIP_NAMES)
            var best: File? = null
            var bestMatches = false
            var bestName = ""
            var n = 0
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val inner = e.name.substringAfterLast('/')
                val matches = inner.substringAfterLast('.', "").lowercase() in sys.extensions
                if (bestMatches && !matches) continue
                val tmp = File(dir, "part${n++}.tmp")
                tmp.outputStream().use { copy(zip, it) }
                val cur = best
                if (cur == null || (matches && !bestMatches) || tmp.length() > cur.length()) {
                    cur?.delete()
                    best = tmp
                    bestMatches = matches
                    bestName = inner
                } else tmp.delete()
            }
            val pick = best ?: throw IllegalStateException("empty zip: $name")
            val out = File(dir, safe(bestName))
            pick.renameTo(out)
            return out
        }
    }

    private fun copy(i: InputStream, o: OutputStream) {
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = i.read(buf)
            if (n <= 0) break
            o.write(buf, 0, n)
        }
    }

    /** ファイル名に使えない文字を置き換える */
    fun safe(name: String): String =
        name.map { if (it == '/' || it == '\\' || it == ':' || it == '*' || it == '?' || it == '"' || it == '<' || it == '>' || it == '|' || it < ' ') '_' else it }
            .joinToString("").ifBlank { "_" }
}
