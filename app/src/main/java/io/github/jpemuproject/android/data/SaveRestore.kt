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
     * 保存先を読めなければ例外（何も変えない）。書けないだけなら、次にゲームを始めたときに写す
     */
    fun restore(filesDir: File, item: Item, remote: SaveDir?, id: String) {
        // いまのセーブを残すと、いちばん古い控えは消える。それが戻すものでもよいように、先に写しておく
        val tmp = File(filesDir, "restore")
        tmp.deleteRecursively()
        try {
            val files = item.files.mapValues { (path, f) -> f.copyTo(File(tmp, path)) }
            if (item.spec < 0) {
                SaveStore(filesDir, remote, item.sys.id, item.unit).restore(files.mapKeys { it.key.substringAfterLast('.') })
            } else {
                val spec = item.sys.saveFiles[item.spec]
                val local = SaveSync.localDir(filesDir, item.sys, spec)
                val sync = remote?.let { SaveSync.of(filesDir, item.sys, item.spec, it, id) }
                sync?.start()                     // 保存先のほうが新しければ、それを「いまのセーブ」にする
                val now = spec.roots.flatMap { r -> (if (r.isEmpty()) local else File(local, r)).walkTopDown().filter { it.isFile }.toList() }
                    .associateBy { it.relativeTo(local).invariantSeparatorsPath }
                    .filterKeys { spec.match.matches(it) && spec.unitOf(it) == item.unit }
                SaveBackup(File(filesDir, "saves-old/${item.sys.id}")).keep(now.map { (p, f) -> SaveBackup.Old(p, f.lastModified()) { f.inputStream() } })
                for ((path, f) in files) File(local, path).let { it.parentFile?.mkdirs(); f.moveTo(it) }
                (now - files.keys).values.forEach { it.delete() }
                try { sync?.push(0) } catch (_: Exception) { }
            }
        } finally { tmp.deleteRecursively() }
    }
}
