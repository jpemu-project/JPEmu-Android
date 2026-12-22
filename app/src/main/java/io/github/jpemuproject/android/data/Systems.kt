// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import io.github.jpemuproject.android.R

/** 画面上のボタン。id は libretro のボタン番号（RETRO_DEVICE_ID_JOYPAD_*） */
object Pad {
    const val B = 0
    const val Y = 1
    const val SELECT = 2
    const val START = 3
    const val UP = 4
    const val DOWN = 5
    const val LEFT = 6
    const val RIGHT = 7
    const val A = 8
    const val X = 9
    const val L = 10
    const val R = 11
    const val Z = 12          // L2（N64 の Z トリガー）
    // バーチャルボーイの右の十字キー（Beetle VB は L2・L3・R2・R3 を上・下・左・右に使う）
    const val R_UP = 12
    const val R_DOWN = 14
    const val R_LEFT = 13
    const val R_RIGHT = 15
    // N64 の C ボタン。コアには右のスティックとして渡す（bridge.cpp）
    const val C_UP = 16
    const val C_DOWN = 17
    const val C_LEFT = 18
    const val C_RIGHT = 19
}

/** 右側に並べるボタン（label は画面に出す文字） */
data class FaceButton(val id: Int, val label: String)

/** 画面上のボタンの並び */
data class PadLayout(
    val face: List<FaceButton>,          // 右側のボタン（2つ・3つ・4つ・6つ）
    val shoulders: Boolean = false,       // L / R を出すか
    val select: String? = "SELECT",       // 出さないときは null
    val start: String = "START",
    val stick: Boolean = false,           // 左に十字キーの代わりにアナログスティックを出す（N64）
    val cButtons: Boolean = false,        // 右に C ボタン4つを出す（N64）
    val z: Boolean = false,               // Z トリガーを出す（N64）
    val dpad2: Boolean = false,           // 右にも十字キーを出す（バーチャルボーイ）
)

/** 遊ぶのに要る BIOS（コアの system フォルダに置くファイルの名前と、大きさ） */
data class Bios(val file: String, val size: Int)

/**
 * 対応している機種。
 * folders はROMフォルダの中で探すフォルダの名前（大文字・小文字、空白・記号は区別しない）。
 * datKeys は DAT のファイル名に含まれる語、datExclude は含まれていたら外す語。
 */
data class GameSystem(
    val id: String,
    val nameRes: Int,
    val folders: List<String>,
    val datKeys: List<String>,
    val datExclude: List<String>,
    val extensions: Set<String>,
    val core: String,                     // buildbot のコアの名前（<core>_libretro_android.so）
    val coreLabel: String,
    val thumbnailDb: String,              // libretro の機種名（画像集・DAT の名前）
    val pad: PadLayout,
    val options: Map<String, String> = emptyMap(),   // コアの設定のうち、既定値から変えるもの
    val bios: Bios? = null,
    val disk: Boolean = false,            // ディスクの面を入れ替えるか（ディスクシステム）
) {
    fun acceptsExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == "zip" || ext in extensions
    }
}

object Systems {
    private val nintendo2 = PadLayout(listOf(FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")))

    val all: List<GameSystem> = listOf(
        GameSystem(
            "nes", R.string.sys_nes, listOf("nes", "fc", "famicom", "ファミコン", "ファミリーコンピュータ"),
            listOf("Family Computer", "Famicom", "Nintendo Entertainment System"), listOf("Disk"),
            setOf("nes", "unf", "unif"), "fceumm", "FCEUmm", "Nintendo - Nintendo Entertainment System", nintendo2,
        ),
        GameSystem(
            "fds", R.string.sys_fds, listOf("fds", "disksystem", "famicomdisksystem", "ディスクシステム", "ファミコンディスクシステム"),
            listOf("Disk System"), emptyList(),
            setOf("fds"), "fceumm", "FCEUmm", "Nintendo - Family Computer Disk System", nintendo2,
            bios = Bios("disksys.rom", 8192), disk = true,
        ),
        GameSystem(
            "snes", R.string.sys_snes, listOf("snes", "sfc", "superfamicom", "スーパーファミコン"),
            listOf("Super Famicom", "Super Nintendo"), listOf("Turbo"),
            setOf("sfc", "smc"), "snes9x", "Snes9x", "Nintendo - Super Nintendo Entertainment System",
            PadLayout(
                listOf(FaceButton(Pad.Y, "Y"), FaceButton(Pad.X, "X"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")),
                shoulders = true,
            ),
        ),
        GameSystem(
            "gb", R.string.sys_gb, listOf("gb", "gameboy", "ゲームボーイ"),
            listOf("Game Boy"), listOf("Color", "Advance"),
            setOf("gb"), "gambatte", "Gambatte", "Nintendo - Game Boy", nintendo2,
        ),
        GameSystem(
            "gbc", R.string.sys_gbc, listOf("gbc", "gameboycolor", "ゲームボーイカラー"),
            listOf("Game Boy Color"), emptyList(),
            setOf("gbc", "gb"), "gambatte", "Gambatte", "Nintendo - Game Boy Color", nintendo2,
        ),
        GameSystem(
            "gba", R.string.sys_gba, listOf("gba", "gameboyadvance", "ゲームボーイアドバンス"),
            listOf("Game Boy Advance"), emptyList(),
            setOf("gba"), "mgba", "mGBA", "Nintendo - Game Boy Advance", nintendo2.copy(shoulders = true),
        ),
        GameSystem(
            "vb", R.string.sys_vb, listOf("vb", "virtualboy", "バーチャルボーイ"),
            listOf("Virtual Boy"), emptyList(),
            setOf("vb", "vboy"), "mednafen_vb", "Beetle VB", "Nintendo - Virtual Boy",
            nintendo2.copy(shoulders = true, dpad2 = true),
        ),
        GameSystem(
            "md", R.string.sys_md, listOf("md", "gen", "genesis", "megadrive", "メガドライブ"),
            listOf("Mega Drive", "Genesis"), listOf("32X", "CD"),
            setOf("md", "gen", "bin", "smd"), "genesis_plus_gx", "Genesis Plus GX", "Sega - Mega Drive - Genesis",
            // Genesis Plus GX は libretro の Y・B・A を A・B・C に使う
            PadLayout(listOf(FaceButton(Pad.Y, "A"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "C")), select = "MODE"),
        ),
        GameSystem(
            "s32x", R.string.sys_s32x, listOf("32x", "sega32x", "super32x", "スーパー32X"),
            listOf("32X"), emptyList(),
            setOf("32x", "bin"), "picodrive", "PicoDrive", "Sega - 32X",
            // PicoDrive は libretro の Y・B・A を A・B・C に、L・X・R を X・Y・Z に使う
            PadLayout(
                listOf(
                    FaceButton(Pad.Y, "A"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "C"),
                    FaceButton(Pad.L, "X"), FaceButton(Pad.X, "Y"), FaceButton(Pad.R, "Z"),
                ),
                select = "MODE",
            ),
            options = mapOf("picodrive_input1" to "6 button pad"),
        ),
        GameSystem(
            "sms", R.string.sys_sms, listOf("sms", "mastersystem", "mark3", "markiii", "マスターシステム"),
            listOf("Master System", "Mark III"), emptyList(),
            setOf("sms"), "genesis_plus_gx", "Genesis Plus GX", "Sega - Master System - Mark III",
            PadLayout(listOf(FaceButton(Pad.B, "1"), FaceButton(Pad.A, "2")), select = null, start = "PAUSE"),
        ),
        GameSystem(
            "gg", R.string.sys_gg, listOf("gg", "gamegear", "ゲームギア"),
            listOf("Game Gear"), emptyList(),
            setOf("gg"), "genesis_plus_gx", "Genesis Plus GX", "Sega - Game Gear",
            PadLayout(listOf(FaceButton(Pad.B, "1"), FaceButton(Pad.A, "2")), select = null),
        ),
        GameSystem(
            "sg1000", R.string.sys_sg1000, listOf("sg1000", "sg-1000"),
            listOf("SG-1000"), emptyList(),
            setOf("sg"), "genesis_plus_gx", "Genesis Plus GX", "Sega - SG-1000",
            PadLayout(listOf(FaceButton(Pad.B, "1"), FaceButton(Pad.A, "2")), select = null, start = "PAUSE"),
        ),
        GameSystem(
            "pce", R.string.sys_pce, listOf("pce", "pcengine", "tg16", "turbografx16", "pcエンジン"),
            listOf("PC Engine", "TurboGrafx"), listOf("CD", "SuperGrafx"),
            setOf("pce"), "mednafen_pce_fast", "Beetle PCE Fast", "NEC - PC Engine - TurboGrafx 16",
            PadLayout(listOf(FaceButton(Pad.B, "II"), FaceButton(Pad.A, "I")), start = "RUN"),
        ),
        GameSystem(
            "sgx", R.string.sys_sgx, listOf("sgx", "pcesg", "supergrafx", "スーパーグラフィックス", "pcエンジンスーパーグラフィックス"),
            listOf("SuperGrafx"), emptyList(),
            setOf("sgx", "pce"), "mednafen_supergrafx", "Beetle SuperGrafx", "NEC - PC Engine SuperGrafx",
            PadLayout(listOf(FaceButton(Pad.B, "II"), FaceButton(Pad.A, "I")), start = "RUN"),
            options = mapOf("sgx_forcesgx" to "enabled"),   // 拡張子が .pce でも SuperGrafx として動かす
        ),
        GameSystem(
            "ngp", R.string.sys_ngp, listOf("ngp", "neogeopocket", "ネオジオポケット"),
            listOf("Neo Geo Pocket"), listOf("Color"),
            setOf("ngp"), "mednafen_ngp", "Beetle NeoPop", "SNK - Neo Geo Pocket",
            PadLayout(listOf(FaceButton(Pad.B, "A"), FaceButton(Pad.A, "B")), select = null, start = "OPTION"),
        ),
        GameSystem(
            "ngpc", R.string.sys_ngpc, listOf("ngpc", "neogeopocketcolor", "ネオジオポケットカラー"),
            listOf("Neo Geo Pocket Color"), emptyList(),
            setOf("ngc", "ngpc"), "mednafen_ngp", "Beetle NeoPop", "SNK - Neo Geo Pocket Color",
            PadLayout(listOf(FaceButton(Pad.B, "A"), FaceButton(Pad.A, "B")), select = null, start = "OPTION"),
        ),
        GameSystem(
            "ws", R.string.sys_ws, listOf("ws", "wonderswan", "ワンダースワン"),
            listOf("WonderSwan"), listOf("Color"),
            setOf("ws"), "mednafen_wswan", "Beetle WonderSwan", "Bandai - WonderSwan",
            PadLayout(listOf(FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")), select = null),
        ),
        GameSystem(
            "wsc", R.string.sys_wsc, listOf("wsc", "wonderswancolor", "ワンダースワンカラー"),
            listOf("WonderSwan Color"), emptyList(),
            setOf("wsc"), "mednafen_wswan", "Beetle WonderSwan", "Bandai - WonderSwan Color",
            PadLayout(listOf(FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")), select = null),
        ),
        GameSystem(
            "n64", R.string.sys_n64, listOf("n64", "nintendo64", "ニンテンドウ64", "ニンテンドー64"),
            listOf("Nintendo 64"), listOf("DD"),
            setOf("n64", "z64", "v64"), "mupen64plus_next_gles3", "Mupen64Plus-Next", "Nintendo - Nintendo 64",
            // Mupen64Plus-Next は libretro の B を A に、Y を B に、L2 を Z に使う
            PadLayout(listOf(FaceButton(Pad.Y, "B"), FaceButton(Pad.B, "A")), shoulders = true, select = null, stick = true, cButtons = true, z = true),
        ),
    )

    fun byId(id: String): GameSystem? = all.firstOrNull { it.id == id }

    /** フォルダの名前を比べるための形（小文字、空白・記号なし） */
    fun normalize(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }

    /** フォルダの名前から機種を決める */
    fun forFolder(name: String): GameSystem? {
        val n = normalize(name)
        return all.firstOrNull { s -> s.folders.any { normalize(it) == n } }
    }

}
