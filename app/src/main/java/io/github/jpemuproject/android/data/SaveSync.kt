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
 * 両方が変わっていたら、まとまり（SaveFiles.unit）ごとに新しいほうを使い、使わなかったほうは、まとまりごと backup に残す。
 * どちらかで消えたファイルを、もう片方からも消すことはしない（使わなかったほうにだけあるファイルは、混ざらないように、残してから消す）。
 */
class SaveSync(
    private val local: File, private val remote: SaveDir, private val spec: SaveFiles,
    private val manifest: File, backup: File, private val id: String,
) {
    private val backup = SaveBackup(backup)

    /**
     * 前にそろえたときの、アプリの中と保存先のファイル。pushing は、保存先に書いている途中だった。
     * crc は、そのとき保存先にあった中身（クラウドが、あとから日時だけを変えることがあるため）。-1 なら分からない。
     * cut は、保存先にあるのが、前にこのアプリが途中まで書いたもの
     */
    private class Entry(val l: FileInfo, val r: FileInfo, val pushing: Boolean, val crc: Long, val cut: Boolean = false)

    private val known = HashMap<String, Entry>()

    init {
        val lines = if (manifest.exists()) manifest.readLines() else emptyList()
        // 保存先を変えたときは、控えを使わない
        if (lines.firstOrNull() == id) for (line in lines.drop(1)) {
            val c = line.split('\t')
            val n = c.drop(1).map { it.toLongOrNull() ?: 0L }
            if (n.size >= 5) known[c[0]] = Entry(FileInfo(n[0], n[1]), FileInfo(n[2], n[3]), n[4] != 0L, n.getOrElse(5) { -1L }, n[4] == 2L)
        }
    }

    private fun save() {
        manifest.parentFile?.mkdirs()
        val t = File(manifest.path + ".tmp")
        t.writeText((listOf(id) + known.map { (p, e) -> "$p\t${e.l.size}\t${e.l.time}\t${e.r.size}\t${e.r.time}\t${if (e.cut) 2 else if (e.pushing) 1 else 0}\t${e.crc}" }).joinToString("\n"))
        t.moveTo(manifest)
    }

    private fun file(path: String) = if (path.isEmpty()) local else File(local, path)
    /** 保存先に書いているものの写し。書き終わったら消す（途中で止まったとき、保存先にあるのが途中のものか見分けるため） */
    private fun sending(path: String) = File(manifest.path + ".push", path)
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

    /** 保存先にあるもの。SAME は前にそろえたときのまま、CUT は前にこのアプリが（途中まで）書いたもの、OTHER はほかの端末が書いたもの */
    private enum class Was { SAME, CUT, OTHER }

    private fun was(p: String, b: FileInfo): Was {
        val m = known[p] ?: return Was.OTHER
        val same = if (m.cut) Was.CUT else Was.SAME
        // 日時を返さない保存先では、大きさが同じでも、中身が変わっていることがある
        if (m.r == b && b.time > 0) return same
        if (m.crc >= 0 && crcOf(remote.open(p)) == m.crc) { known[p] = Entry(m.l, b, m.pushing, m.crc, m.cut); return same }   // 日時だけが変わった
        // 前に写している途中で止まったなら、途中まで書いたもののことがある
        val sent = sending(p).takeIf { it.exists() } ?: file(p)
        return if (m.pushing && sent.exists() && isStartOf(remote.open(p), sent.inputStream())) Was.CUT else Was.OTHER
    }

    private fun align(paths: List<String>, l: Map<String, FileInfo>, r: Map<String, FileInfo>) {
        val lc = HashSet<String>()            // アプリの中で変わったもの
        val rc = HashSet<String>()            // 保存先で変わったもの
        val cut = HashSet<String>()           // 保存先にあるのが、途中まで書いたもの。取り込まない
        for (p in paths) {
            val m = known[p]
            val a = l[p]
            val b = r[p]
            val w = b?.let { was(p, it) }
            if (a != null && b != null && w == Was.OTHER && (b.size <= 0 || a.size == b.size)) {
                val crc = crcOf(file(p).inputStream())
                if (crc == crcOf(remote.open(p))) { known[p] = Entry(a, b, false, crc); sending(p).delete(); continue }
            }
            if (a != null && (m == null || m.pushing || m.l != a || b == null)) lc.add(p)
            if (w == Was.OTHER) rc.add(p)
            if (w == Was.CUT && a != null) cut.add(p)
        }
        if (lc.isNotEmpty() && rc.isNotEmpty()) {
            if (lc.maxOf { l[it]!!.time } >= rc.maxOf { r[it]!!.time }) {
                // アプリの中のほうに、まとまりごとそろえる
                replaceRemote(paths.filter { it in r }.associateWith { r[it]!! })
                lc.addAll(paths.filter { it in l })
                rc.clear()
            } else {
                backup.keep(paths.filter { it in l }.map { SaveBackup.Old(it, l[it]!!.time) { file(it).inputStream() } })
                paths.forEach { if (r[it] != null && it !in cut && (it in lc || l[it] == null)) rc.add(it) }
                rc.forEach { pull(it, r[it]!!) }
                lc.forEach { if (r[it] == null) { file(it).delete(); known.remove(it) } }
                lc.retainAll(cut)
                rc.clear()
            }
        }
        rc.forEach { pull(it, r[it]!!) }
        // 書けないだけなら、遊ぶのは止めない（アプリの中には残っていて、あとでまた写す）
        lc.forEach { try { push(it) } catch (_: Exception) { } }
    }

    /** 保存先のまとまりを残し、アプリの中のものを全部写し直す印を付ける。保存先にだけあるものは、次からも取り込まない */
    private fun replaceRemote(files: Map<String, FileInfo>) {
        backup.keep(files.map { (p, b) ->
            // 途中まで書いたものは、書こうとしたもののほうを残す
            val sent = sending(p).takeIf { it.exists() && was(p, b) == Was.CUT }
            SaveBackup.Old(p, b.time) { sent?.inputStream() ?: remote.open(p) }
        })
        for ((p, b) in files) known[p] = Entry(FileInfo(-1, -1), b, false, crcOf(remote.open(p)))
        save()
        again = true
    }
    private var again = false

    /**
     * アプリの中で変わったものを、保存先に写す。quiet は、最後に変わってからこの時間（ミリ秒）がたったものだけにする
     * （コアが書いている途中のものを写さないように）。写せないものがあれば、残りを写してから例外にする
     */
    fun push(quiet: Long) {
        val now = System.currentTimeMillis()
        var error: Exception? = null
        var n = 0
        do {
            again = false
            for ((p, a) in locals()) {
                val m = known[p]
                if (m != null && !m.pushing && m.l == a) continue
                if (quiet > 0 && now - a.time in 0 until quiet) continue
                try { push(p) } catch (e: Exception) { error = e }
            }
        } while (again && error == null && ++n < 3)   // 同じまとまりの、ほかのファイルも写す
        error?.let { throw it }
    }

    private fun push(p: String) {
        val before = info(p)
        val copy = File(manifest.path + ".copy").also { it.parentFile?.mkdirs() }
        try {
            file(p).copyTo(copy, true)
            if (info(p) != before) return          // 写している間に変わったので、次の機会にする
            val b = remote.find(p)
            // 遊んでいる間に、ほかの端末が書いたセーブがあれば、上書きする前にまとまりごと残す
            var w = b?.let { was(p, it) }
            if (b != null && w == Was.OTHER && !isStartOf(remote.open(p), copy.inputStream())) {
                val unit = spec.unitOf(p)
                replaceRemote(if (unit == p) mapOf(p to b) else remote.list(spec.roots).filterKeys { spec.match.matches(it) && spec.unitOf(it) == unit })
                w = Was.SAME
            }
            // 途中で止まったら、次に始めるときにアプリの中のほうを使う
            known[p] = Entry(before, b ?: FileInfo(0, 0), true, if (b == null) -1 else crcOf(remote.open(p)), w == Was.CUT)
            save()
            val sent = sending(p).also { it.parentFile?.mkdirs() }
            copy.moveTo(sent)
            remote.write(p, sent)
            known[p] = Entry(before, remote.find(p) ?: throw IllegalStateException("not written: $p"), false, crcOf(sent.inputStream()))
            save()
            sent.delete()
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
            known[p] = Entry(info(p), b, false, crcOf(f.inputStream()))
            sending(p).delete()
        } finally { t.delete() }
    }

    companion object {
        /** コアが、この機種のセーブを作る、アプリの中のフォルダ */
        fun localDir(filesDir: File, sys: GameSystem, files: SaveFiles) = File(filesDir, if (files.inSystem) "system" else "saves/${sys.id}")

        /** 機種の i 番目の SaveFiles を、保存先 remote（名前は id）とそろえるもの */
        fun of(filesDir: File, sys: GameSystem, i: Int, remote: SaveDir, id: String) = SaveSync(
            localDir(filesDir, sys, sys.saveFiles[i]), remote, sys.saveFiles[i],
            File(filesDir, "sync/${sys.id}$i"), File(filesDir, "saves-old/${sys.id}"), id,
        )
    }
}
