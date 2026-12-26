// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import java.io.File
import java.text.Collator
import java.util.Locale

/** 設定（機種ごとのフォルダなど） */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("jpemu", Context.MODE_PRIVATE)

    /** 機種ごとに選んだ ROM のフォルダ */
    fun folderOf(sysId: String): Uri? = sp.getString("folder.$sysId", null)?.let(Uri::parse)

    fun setFolder(sysId: String, tree: Uri?) = sp.edit {
        if (tree == null) remove("folder.$sysId") else putString("folder.$sysId", tree.toString())
    }

    /** 追加した機種（表の順：ファミコン → スーパーファミコン → …） */
    fun folders(): List<SystemFolder> =
        Systems.all.mapNotNull { s -> folderOf(s.id)?.let { SystemFolder(s, it) } }

    /** セーブ（.srm・.state）を置くフォルダ。null ならアプリの中 */
    var saveTree: Uri?
        get() = sp.getString("saveTree", null)?.let(Uri::parse)
        set(v) = sp.edit { putString("saveTree", v?.toString()) }

    /** パッケージ画像を取ってきて表示するか（画像はアプリに入れず、利用者が選んだときだけ取ってくる） */
    /** アプリの中の音量（0〜100）。全部のゲームで共通で、スマホの音量に掛け合わせる */
    var volume: Int
        get() = sp.getInt("volume", 100).coerceIn(0, 100)
        set(v) = sp.edit { putInt("volume", v) }

    var showBoxart: Boolean
        get() = sp.getBoolean("showBoxart", false)
        set(v) = sp.edit { putBoolean("showBoxart", v) }

    /** スキン（テーマ）の名前 */
    var skin: String?
        get() = sp.getString("skin", null)
        set(v) = sp.edit { putString("skin", v) }

    /** 2画面の並べ方（GameSystem.screens の何番目か） */
    fun screenMode(sysId: String): Int = sp.getInt("screen.$sysId", 0)
    fun setScreenMode(sysId: String, i: Int) = sp.edit { putInt("screen.$sysId", i) }

    /** 画面の向き（GameSystem.screens の何番目か）。ゲームごとに覚える。まだ変えていなければ null */
    fun turn(sysId: String, game: String): Int? = sp.getInt("turn.$sysId.$game", -1).takeIf { it >= 0 }
    fun setTurn(sysId: String, game: String, i: Int) = sp.edit { putInt("turn.$sysId.$game", i) }

    /** 表示する言語。null なら端末の言語に合わせる */
    var language: String?
        get() = sp.getString("language", null)
        set(v) = sp.edit { putString("language", v) }

    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0)
        set(v) = sp.edit { putLong("lastUpdateCheck", v) }

    var latestVersion: String?
        get() = sp.getString("latestVersion", null)
        set(v) = sp.edit { putString("latestVersion", v) }
}

/** 機種と、その ROM のフォルダ */
data class SystemFolder(val sys: GameSystem, val tree: Uri) {
    val docId: String get() = RomScanner.rootDocId(tree)
    /** フォルダの場所を、人が読める形にする（primary:3_00_Emulator/3-01_Rom/nes → 3_00_Emulator/3-01_Rom/nes） */
    val label: String get() = labelOf(tree)

    companion object {
        fun labelOf(tree: Uri): String = RomScanner.rootDocId(tree).substringAfter(':').ifEmpty { "/" }
    }
}

/**
 * 一覧の1行。名前は、ファイルの名前から拡張子を除いたもの
 * （名前をそろえるのは Windows 版の JPEmu Renamer の役目。Android 版はファイルの名前をそのまま出す）。
 */
data class Game(val file: DocFile) {
    val title: String get() = file.name.substringBeforeLast('.')
}

/** 機種ごとのゲームの一覧 */
object Library {
    private val gameCache = mutableMapOf<String, List<Game>>()
    private val crcCache = mutableMapOf<String, MutableMap<String, RomFile>>()
    private val collator = Collator.getInstance(Locale.JAPANESE)

    fun cached(sysId: String): List<Game>? = synchronized(gameCache) { gameCache[sysId] }

    fun invalidate(sysId: String? = null) = synchronized(gameCache) {
        if (sysId == null) gameCache.clear() else gameCache.remove(sysId)
    }

    /** フォルダの中のゲームを、名前の順に並べる。メインのスレッド以外で呼ぶ */
    fun load(ctx: Context, folder: SystemFolder): List<Game> {
        val games = RomScanner.listRoms(ctx, folder.tree, folder.docId, folder.sys)
            .map(::Game)
            .sortedWith { a, b -> collator.compare(a.title, b.title) }
        synchronized(gameCache) { gameCache[folder.sys.id] = games }
        return games
    }

    /**
     * パッケージ画像を探すための CRC。初めてのときだけ ROM を読んで計算し、保存しておく。
     * fresh なら、保存してあるものを使わずに計算し直す。メインのスレッド以外で呼ぶ。
     */
    fun crcOf(ctx: Context, folder: SystemFolder, f: DocFile, fresh: Boolean = false): RomFile? {
        val sys = folder.sys
        val file = File(ctx.filesDir, "scan/${sys.id}.tsv")
        val map = synchronized(crcCache) { crcCache.getOrPut(sys.id) { readCache(file).toMutableMap() } }
        if (!fresh) synchronized(map) { map[f.docId] }?.let { if (it.size == f.size && it.lastModified == f.lastModified) return it }
        val rom = try { RomScanner.compute(ctx, folder.tree, f, sys) } catch (_: Exception) { null } ?: return null
        synchronized(map) {
            map[f.docId] = rom
            writeCache(file, map.values)
        }
        return rom
    }

    private fun readCache(f: File): Map<String, RomFile> {
        if (!f.exists()) return emptyMap()
        val map = HashMap<String, RomFile>()
        try {
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size >= 7) {
                    map[p[0]] = RomFile(
                        docId = p[0], name = p[1], size = p[2].toLong(), lastModified = p[3].toLong(),
                        crc = p[4].toLong(16), crcNoHeader = p[5].ifEmpty { null }?.toLong(16), innerName = p[6].ifEmpty { null },
                    )
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun writeCache(f: File, roms: Collection<RomFile>) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.bufferedWriter().use { w ->
            for (r in roms) {
                if (r.docId.contains('\t') || r.name.contains('\t') || (r.innerName?.contains('\t') == true)) continue
                w.write("${r.docId}\t${r.name}\t${r.size}\t${r.lastModified}\t${r.crc.toString(16)}\t${r.crcNoHeader?.toString(16) ?: ""}\t${r.innerName ?: ""}\n")
            }
        }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }
}
