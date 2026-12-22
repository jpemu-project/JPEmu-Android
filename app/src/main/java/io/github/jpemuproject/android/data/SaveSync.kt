// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.io.File

/**
 * コアが自分で作るセーブのファイル（メモリーカードなど）。
 * roots はセーブのあるフォルダ、match はその中でセーブにあたるファイル（キャッシュや設定は写さない）。
 * inSystem は、コアがセーブの場所ではなく system の中に作るとき。
 */
class SaveFiles(val roots: List<String>, match: String = ".+", val inSystem: Boolean = false) {
    val match = Regex(match)
}

/**
 * コアが自分で作るセーブを、選んだ保存先の機種のフォルダとそろえる。
 * コアは選んだフォルダに直接は書けないので、始める前に start() で取り込み、遊んでいる間と終わったあとに push() で写す。
 * 前にそろえたときの大きさと日時を控えておき（manifest）、変わったほうをもう片方へ写す。
 * 両方が変わっていたら、フォルダごとに新しいほうを使い、使わなかったほうは backup に残す。
 * どちらかで消えたファイルを、もう片方からも消すことはしない。
 */
class SaveSync(
    private val local: File, private val remote: SaveDir, private val spec: SaveFiles,
    private val manifest: File, private val backup: File, private val id: String,
) {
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
        // いくつかのファイルで1つのセーブになる機種があるので、どちらを使うかはフォルダごとに決める
        for ((_, paths) in (l.keys + r.keys).groupBy { it.substringBeforeLast('/', "") }) {
            val lc = HashSet<String>()            // アプリの中で変わったもの
            val rc = HashSet<String>()            // 保存先で変わったもの
            var conflict = false
            for (p in paths) {
                val m = known[p]
                val a = l[p]
                val b = r[p]
                if (a != null && (m == null || m.pushing || m.l != a || b == null)) lc.add(p)
                if (b != null && (m == null || (!m.pushing && m.r != b))) rc.add(p)
                if (p in lc && p in rc) {
                    if (same(p, a!!, b!!)) { lc.remove(p); rc.remove(p); known[p] = Entry(a, b, false) } else conflict = true
                }
            }
            if (conflict) {
                val localWins = lc.maxOf { l[it]!!.time } >= rc.maxOf { r[it]!!.time }
                val both = lc.filter { it in rc }
                if (localWins) {
                    both.forEach { p -> keep(p) { to -> remote.open(p).use { i -> to.outputStream().use { i.copyTo(it) } } } }
                    rc.removeAll(both.toSet())
                } else {
                    both.forEach { p -> keep(p) { to -> file(p).copyTo(to, true) } }
                    lc.removeAll(both.toSet())
                }
            }
            rc.forEach { pull(it, r[it]!!) }
            // 書けないだけなら、遊ぶのは止めない（アプリの中には残っていて、あとでまた写す）
            lc.forEach { try { push(it) } catch (_: Exception) { } }
        }
        save()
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
            // 途中で止まったら、次に始めるときにアプリの中のほうを使う
            known[p] = Entry(before, known[p]?.r ?: FileInfo(0, 0), true)
            save()
            remote.write(p, copy)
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
        return remote.open(p).use { it.readBytes() }.contentEquals(file(p).readBytes())
    }

    private val stamp by lazy { java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date()) }

    /** 使わなかったほうを残しておく（新しい10回分） */
    private fun keep(p: String, copy: (File) -> Unit) {
        val to = File(backup, "$stamp/$p")
        to.parentFile?.mkdirs()
        copy(to)
        backup.listFiles().orEmpty().sortedByDescending { it.name }.drop(10).forEach { it.deleteRecursively() }
    }
}
