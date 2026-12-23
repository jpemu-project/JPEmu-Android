// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.io.File

/** 残してあるセーブ（SaveBackup）を探して、いまのセーブと入れ替える */
object SaveRestore {
    /** 戻せるもの1つ。files は、戻す先の path と、残してあるファイル。spec は sys.saveFiles の番号（.srm・.rtc なら -1） */
    class Item(val sys: GameSystem, val unit: String, val spec: Int, val files: Map<String, File>) {
        /** 一覧に出す名前。コアが自分で作るセーブは、ファイルかフォルダの名前（ゲームの番号など） */
        val title = if (spec < 0) unit else unit.removeSuffix("/data").substringAfterLast('/')
        val time = files.values.maxOf { it.lastModified() }
        val key = files.values.first().path
    }

    /** 新しい順 */
    fun list(filesDir: File): List<Item> = File(filesDir, "saves-old").listFiles().orEmpty().flatMap { d ->
        val sys = Systems.byId(d.name) ?: return@flatMap emptyList()
        d.listFiles().orEmpty().filter { it.isDirectory }.flatMap { stamp -> items(sys, stamp) }
    }.sortedByDescending { it.time }

    private fun items(sys: GameSystem, stamp: File): List<Item> {
        val out = HashMap<Triple<Int, String, String>, HashMap<String, File>>()
        for (f in stamp.walkTopDown().filter { it.isFile }) {
            // 1.00 は、同じ名前のものを「名前~2」として残していた
            val again = Regex("~\\d+$").find(f.name)?.value?.takeIf { File(f.path.removeSuffix(it)).exists() } ?: ""
            val path = f.relativeTo(stamp).invariantSeparatorsPath.removeSuffix(again)
            val i = sys.saveFiles.indexOfFirst { s -> s.match.matches(path) && s.roots.any { it.isEmpty() || path.startsWith("$it/") } }
            val unit = when {
                i >= 0 -> sys.saveFiles[i].unitOf(path)
                '/' !in path && path.substringAfterLast('.') in SaveStore.SMALL -> path.substringBeforeLast('.')
                else -> continue
            }
            out.getOrPut(Triple(i, unit, again)) { HashMap() }[path] = f
        }
        return out.map { (k, files) -> Item(sys, k.second, k.first, files) }
    }

    /**
     * 戻す。いまのセーブは、入れ替える前に残す。remote は選んだ保存先（アプリの中だけなら null）、id はその名前。
     * 保存先を読めなければ例外（何も変えない）。書けないだけなら false（次にゲームを始めたときに写す）。
     *
     * 1つのセーブがいくつかのファイルのとき、途中で止まると新旧が混ざる。そこで、戻すものを全部 restore に用意してから入れ替え、
     * 途中で止まったら、次にゲームを始める前に resume() で続きをする
     */
    fun restore(filesDir: File, item: Item, remote: SaveDir?, id: String): Boolean {
        resume(filesDir, remote != null)
        // いまのセーブを残すと、いちばん古い控えは消える。それが戻すものでもよいように、先に写しておく
        val part = File(filesDir, "restore.part")
        part.deleteRecursively()
        try {
            val files = item.files.mapValues { (path, f) -> f.copyTo(File(part, "files/$path")) }
            File(part, PLAN).writeText((listOf(item.sys.id, item.spec.toString(), item.unit) + files.keys).joinToString("\u0000"))
            if (item.spec < 0) {
                val store = SaveStore(filesDir, remote, item.sys.id, item.unit)
                store.keepNow(files.mapKeys { it.key.substringAfterLast('.') })
                part.moveTo(File(filesDir, "restore"))
                apply(filesDir, store)
                return store.send(files.keys.map { it.substringAfterLast('.') })
            }
            val sync = remote?.let { SaveSync.of(filesDir, item.sys, item.spec, it, id) }
            sync?.start()                     // 保存先のほうが新しければ、それを「いまのセーブ」にする
            val now = current(filesDir, item.sys, item.spec, item.unit)
            val same = now.keys == files.keys && now.all { (p, f) -> crcOf(f.inputStream()) == crcOf(files[p]!!.inputStream()) }
            if (!same) SaveBackup(File(filesDir, "saves-old/${item.sys.id}")).keep(now.map { (p, f) -> SaveBackup.Old(p, f.lastModified()) { f.inputStream() } })
            part.moveTo(File(filesDir, "restore"))
            apply(filesDir, null)
            return try { sync?.push(0); true } catch (_: Exception) { false }
        } finally { part.deleteRecursively() }
    }

    /** 前に戻している途中で止まっていたら、続きをする。セーブを読む前に呼ぶ。remote は、保存先を選んでいるか */
    fun resume(filesDir: File, remote: Boolean) {
        File(filesDir, "restore.part").deleteRecursively()          // 用意の途中で止まったもの。まだ何も変えていない
        if (File(filesDir, "restore").exists()) apply(filesDir, null, remote)
    }

    /** いまの（アプリの中の）、このまとまりのファイル */
    private fun current(filesDir: File, sys: GameSystem, i: Int, unit: String): Map<String, File> {
        val spec = sys.saveFiles[i]
        val local = SaveSync.localDir(filesDir, sys, spec)
        return spec.roots.flatMap { r -> (if (r.isEmpty()) local else File(local, r)).walkTopDown().filter { it.isFile }.toList() }
            .associateBy { it.relativeTo(local).invariantSeparatorsPath }
            .filterKeys { spec.match.matches(it) && spec.unitOf(it) == unit }
    }

    /** restore に用意したものと入れ替える。何度やっても同じ結果になる（移し終わったファイルは、もう restore に無い） */
    private fun apply(filesDir: File, store: SaveStore?, remote: Boolean = false) {
        val dir = File(filesDir, "restore")
        val plan = File(dir, PLAN)
        val p = if (plan.exists()) plan.readText().split('\u0000') else emptyList()
        val sys = p.firstOrNull()?.let { Systems.byId(it) }
        if (sys != null && p.size > 3) {
            val i = p[1].toInt()
            val paths = p.drop(3)
            val left = paths.associateWith { File(dir, "files/$it") }.filterValues { it.exists() }
            if (i < 0) {
                val s = store ?: SaveStore(filesDir, if (remote) NoDir else null, sys.id, p[2])
                for ((path, f) in left) { f.setLastModified(System.currentTimeMillis()); s.stage(path.substringAfterLast('.'), f) }
            } else {
                val local = SaveSync.localDir(filesDir, sys, sys.saveFiles[i])
                for ((path, f) in left) File(local, path).let { it.parentFile?.mkdirs(); f.moveTo(it) }
                (current(filesDir, sys, i, p[2]) - paths.toSet()).values.forEach { it.delete() }
            }
        }
        plan.delete()                         // これが無ければ、もう終わったもの
        dir.deleteRecursively()
    }

    private const val PLAN = "plan"

    /** 保存先を選んでいるが、まだ読み書きしないとき */
    private object NoDir : SaveDir {
        override fun find(path: String) = throw IllegalStateException()
        override fun list(roots: List<String>) = throw IllegalStateException()
        override fun open(path: String) = throw IllegalStateException()
        override fun write(path: String, from: File) = throw IllegalStateException()
    }
}
