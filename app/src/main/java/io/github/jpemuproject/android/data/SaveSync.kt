// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.io.File

/**
 * コアが自分で作るセーブのファイル（メモリーカードなど）。
 * roots はセーブのあるフォルダ、match はその中でセーブにあたるファイル（キャッシュや設定は写さない）。
 * unit は、いくつかのファイルで1つのセーブになるときの、まとまりのフォルダ。null なら1つのファイルが1つのセーブ。
 * inSystem は、コアがセーブの場所ではなく system の中に作るとき。
 */
class SaveFiles(val roots: List<String>, match: String = ".+", unit: String? = null, val inSystem: Boolean = false) {
    val match = Regex(match)
    private val unit = unit?.let { Regex("^(?:$it)(?=/)") }

    /** このファイルが入っているまとまり */
    fun unitOf(path: String): String = unit?.find(path)?.value ?: path
}

/**
 * コアが自分で作るセーブを、選んだ保存先の機種のフォルダとそろえる。
 * コアは選んだフォルダに直接は書けないので、始める前に start() で取り込み、遊んでいる間と終わったあとに push() で写す。
 * 前にそろえたときの大きさと日時を控えておき（manifest）、変わったほうをもう片方へ写す。
 * 両方が変わっていたら、まとまり（SaveFiles.unit）ごとに新しいほうを使い、使わなかったほうは backup に残す。
 * どちらかで消えたファイルを、もう片方からも消すことはしない（使わなかったほうにだけあるファイルは、混ざらないように、残してから消す）。
 */
class SaveSync(
    private val local: File, private val remote: SaveDir, private val spec: SaveFiles,
    private val manifest: File, backup: File, private val id: String,
) {
    private val backup = SaveBackup(backup)

    /** 前にそろえたときの、アプリの中と保存先のファイル。pushing は、保存先に書いている途中だった */
    private class Entry(val l: FileInfo, val r: FileInfo, val pushing: Boolean)

    private val known = HashMap<String, Entry>()

    init {
        val lines = if (manifest.exists()) manifest.readLines() else emptyList()
        // 保存先を変えたときは、控えを使わない
        if (lines.firstOrNull() == id) for (line in lines.drop(1)) {
            val c = line.split('\t')
            val n = c.drop(1).map { it.toLongOrNull() ?: 0L }
            if (n.size == 5) known[c[0]] = Entry(FileInfo(n[0], n[1]), FileInfo(n[2], n[3]), n[4] == 1L)
        }
    }

    private fun save() {
        manifest.parentFile?.mkdirs()
        val t = File(manifest.path + ".tmp")
        t.writeText((listOf(id) + known.map { (p, e) -> "$p\t${e.l.size}\t${e.l.time}\t${e.r.size}\t${e.r.time}\t${if (e.pushing) 1 else 0}" }).joinToString("\n"))
        t.moveTo(manifest)
    }

    private fun file(path: String) = if (path.isEmpty()) local else File(local, path)
    private fun info(path: String) = file(path).let { FileInfo(it.length(), it.lastModified()) }

    private fun locals(): Map<String, FileInfo> = spec.roots.flatMap { r -> file(r).walkTopDown().filter { it.isFile }.toList() }
        .associate { it.relativeTo(local).invariantSeparatorsPath to FileInfo(it.length(), it.lastModified()) }
        .filterKeys { spec.match.matches(it) }

    /** ゲームを始める前に、両方をそろえる。保存先を読めなければ例外（古いセーブのまま始めないように） */
    fun start() {
        val l = locals()
        val r = remote.list(spec.roots).filterKeys { spec.match.matches(it) }
        try {
            for ((_, paths) in (l.keys + r.keys).groupBy(spec::unitOf)) align(paths, l, r)
        } finally { save() }
    }

    private fun align(paths: List<String>, l: Map<String, FileInfo>, r: Map<String, FileInfo>) {
        val lc = HashSet<String>()            // アプリの中で変わったもの
        val rc = HashSet<String>()            // 保存先で変わったもの
        for (p in paths) {
            val m = known[p]
            val a = l[p]
            val b = r[p]
            if (a != null && b != null && m?.l != a && m?.r != b && same(p, a, b)) { known[p] = Entry(a, b, false); continue }
            if (a != null && (m == null || m.pushing || m.l != a || b == null)) lc.add(p)
            // 前に写している途中で止まったなら、保存先にあるのは途中まで書いたもののことがある。それ以外は、ほかの端末が書いたもの
            if (b != null && m?.r != b && !(m?.pushing == true && a != null && isStartOf(remote.open(p), file(p).inputStream()))) rc.add(p)
        }
        if (lc.isNotEmpty() && rc.isNotEmpty()) {
            if (lc.maxOf { l[it]!!.time } >= rc.maxOf { r[it]!!.time }) {
                // アプリの中のほうに、まとまりごとそろえる（保存先のほうは、push が上書きする前に残す）
                for (p in rc) if (l[p] != null) lc.add(p) else {
                    // 保存先にだけあるもの。残しておき、次からも取り込まない
                    backup.keep(p, remote.open(p))
                    known[p] = Entry(FileInfo(0, 0), r[p]!!, false)
                }
                rc.clear()
            } else {
                lc.forEach { backup.keep(it, file(it).inputStream()) }
                paths.forEach { if (r[it] != null && (it in lc || l[it] == null)) rc.add(it) }
                rc.forEach { pull(it, r[it]!!) }
                lc.forEach { if (r[it] == null) { file(it).delete(); known.remove(it) } }
                return
            }
        }
        rc.forEach { pull(it, r[it]!!) }
        // 書けないだけなら、遊ぶのは止めない（アプリの中には残っていて、あとでまた写す）
        lc.forEach { try { push(it) } catch (_: Exception) { } }
    }

    /**
     * アプリの中で変わったものを、保存先に写す。quiet は、最後に変わってからこの時間（ミリ秒）がたったものだけにする
     * （コアが書いている途中のものを写さないように）。写せないものがあれば、残りを写してから例外にする
     */
    fun push(quiet: Long) {
        val now = System.currentTimeMillis()
        var error: Exception? = null
        for ((p, a) in locals()) {
            val m = known[p]
            if (m != null && !m.pushing && m.l == a) continue
            if (quiet > 0 && now - a.time in 0 until quiet) continue
            try { push(p) } catch (e: Exception) { error = e }
        }
        error?.let { throw it }
    }

    private fun push(p: String) {
        val before = info(p)
        val copy = File(manifest.path + ".copy").also { it.parentFile?.mkdirs() }
        try {
            file(p).copyTo(copy, true)
            if (info(p) != before) return          // 写している間に変わったので、次の機会にする
            // 知らないうちに、ほかの端末が書いたセーブがあれば、上書きする前に残す
            val b = remote.find(p)
            if (b != null && b != known[p]?.r && !isStartOf(remote.open(p), copy.inputStream()) && crc(remote.open(p)) != wrote[p]) backup.keep(p, remote.open(p))
            // 途中で止まったら、次に始めるときにアプリの中のほうを使う
            known[p] = Entry(before, b ?: FileInfo(0, 0), true)
            save()
            remote.write(p, copy)
            wrote[p] = crc(copy.inputStream())
            known[p] = Entry(before, remote.find(p) ?: throw IllegalStateException("not written: $p"), false)
            save()
        } finally { copy.delete() }
    }

    private fun pull(p: String, b: FileInfo) {
        val t = File(manifest.path + ".copy").also { it.parentFile?.mkdirs() }
        try {
            remote.open(p).use { i -> t.outputStream().use { i.copyTo(it, 1 shl 16) } }
            if (b.size > 0 && t.length() != b.size) throw IllegalStateException("incomplete: $p")
            val f = file(p)
            f.parentFile?.mkdirs()
            if (b.time > 0) t.setLastModified(b.time)
            t.moveTo(f)
            known[p] = Entry(info(p), b, false)
        } finally { t.delete() }
    }

    private fun same(p: String, a: FileInfo, b: FileInfo): Boolean {
        if (b.size > 0 && a.size != b.size) return false
        return crc(remote.open(p)) == crc(file(p).inputStream())
    }

    /** 今回、保存先に書いたものの CRC（クラウドが、あとから日時だけを変えることがあるため） */
    private val wrote = HashMap<String, Long>()

    private fun crc(i: java.io.InputStream): Long = i.use {
        val c = java.util.zip.CRC32()
        val buf = ByteArray(1 shl 16)
        while (true) { val n = it.read(buf); if (n <= 0) break; c.update(buf, 0, n) }
        c.value
    }
}
