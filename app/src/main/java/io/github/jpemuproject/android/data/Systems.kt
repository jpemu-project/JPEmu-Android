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
    const val L2 = 12
    const val R2 = 13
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
    val shoulders: List<FaceButton> = emptyList(),   // 上のボタン（左・右、あれば左2・右2 の順）
    val select: String? = "SELECT",       // 出さないときは null
    val start: String = "START",
    val stick: Boolean = false,           // 左にアナログスティックを出す（both でなければ、十字キーの代わり）
    val cButtons: Boolean = false,        // 右に C ボタン4つを出し、ボタンを本物と同じ色にする（N64）
    val z: Boolean = false,               // Z トリガーを出す（N64）
    val dpad2: Boolean = false,           // 右にも十字キーを出す（バーチャルボーイ）
    val both: Boolean = false,            // 左に、十字キーとスティックの両方を出す（プレイステーションなど）
)

/** 2画面の並べ方（コアの設定と、そのときの縦横の比） */
data class ScreenMode(val options: Map<String, String>, val aspect: Float)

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
    val gles: Int = 0x30000,              // コアの描画に要る OpenGL ES の版
    val disk: Boolean = false,            // ディスクの面を入れ替えるか（ディスクシステム）
    val byCode: Boolean = false,          // パッケージ画像を、CRC ではなくゲームの記号で探すか（大きなゲーム）
    val disc: Boolean = false,            // CD などのゲームか（目次のファイルと組になっていることがある。ディスクの入れ替えもできる）
    val padDevice: Int = 1,               // つなぐコントローラーの種類（RETRO_DEVICE_*）
    val touch: Boolean = false,           // ゲームの画面にさわって遊ぶ機種か
    val screens: List<ScreenMode> = emptyList(),   // 2画面の並べ方（最初のものが初めの並び）
    val savesInFiles: Boolean = false,    // コアが自分でセーブのファイルを作るか
    val aspect: Float = 4f / 3f,          // 画面の縦横の比（だいたい）
) {
    fun acceptsExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == "zip" || ext in extensions
    }
}

object Systems {
    private val lr = listOf(FaceButton(Pad.L, "L"), FaceButton(Pad.R, "R"))
    private val sony = PadLayout(
        listOf(FaceButton(Pad.Y, "□"), FaceButton(Pad.X, "△"), FaceButton(Pad.B, "×"), FaceButton(Pad.A, "○")),
        shoulders = listOf(FaceButton(Pad.L, "L1"), FaceButton(Pad.R, "R1"), FaceButton(Pad.L2, "L2"), FaceButton(Pad.R2, "R2")),
        both = true,
    )
    private val nintendo2 = PadLayout(listOf(FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")))

    val all: List<GameSystem> = listOf(
        // 任天堂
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
                shoulders = lr,
            ),
        ),
        GameSystem(
            "n64", R.string.sys_n64, listOf("n64", "nintendo64", "ニンテンドウ64", "ニンテンドー64"),
            listOf("Nintendo 64"), listOf("DD"),
            setOf("n64", "z64", "v64"), "mupen64plus_next_gles3", "Mupen64Plus-Next", "Nintendo - Nintendo 64",
            // Mupen64Plus-Next は libretro の B を A に、Y を B に、L2 を Z に使う
            PadLayout(listOf(FaceButton(Pad.Y, "B"), FaceButton(Pad.B, "A")), shoulders = lr, select = null, stick = true, both = true, cButtons = true, z = true),
        ),
        GameSystem(
            "n64dd", R.string.sys_n64dd, listOf("64dd", "n64dd", "nintendo64dd", "ニンテンドウ64DD"),
            listOf("64DD"), emptyList(),
            setOf("ndd"), "parallel_n64", "ParaLLEl N64", "Nintendo - Nintendo 64DD",
            PadLayout(listOf(FaceButton(Pad.Y, "B"), FaceButton(Pad.B, "A")), shoulders = lr, select = null, stick = true, both = true, cButtons = true, z = true),
            options = mapOf("parallel-n64-gfxplugin" to "glide64", "parallel-n64-rspplugin" to "cxd4"),
            bios = Bios("64DD_IPL.bin", 4 shl 20),
        ),
        GameSystem(
            "gc", R.string.sys_gc, listOf("gc", "ngc", "gamecube", "ゲームキューブ"),
            listOf("GameCube"), emptyList(),
            linkedSetOf("iso", "gcm", "rvz", "gcz", "ciso", "wia", "dol"), "dolphin", "Dolphin", "Nintendo - GameCube",
            PadLayout(
                listOf(FaceButton(Pad.Y, "Y"), FaceButton(Pad.X, "X"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")),
                shoulders = listOf(FaceButton(Pad.L, ""), FaceButton(Pad.R, "Z"), FaceButton(Pad.L2, "L"), FaceButton(Pad.R2, "R")), select = null, both = true,
            ),
            byCode = true, savesInFiles = true,
        ),
        GameSystem(
            "wii", R.string.sys_wii, listOf("wii", "nintendowii"),
            listOf("Nintendo - Wii"), listOf("Wii U", "Digital"),
            linkedSetOf("rvz", "wbfs", "iso", "gcz", "ciso", "wia", "wad", "dol"), "dolphin", "Dolphin", "Nintendo - Wii",
            PadLayout(
                listOf(FaceButton(Pad.Y, "Z"), FaceButton(Pad.X, "C"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")),
                shoulders = listOf(FaceButton(Pad.L, "－"), FaceButton(Pad.R, "＋"), FaceButton(Pad.L2, ""), FaceButton(Pad.R2, "SHAKE")),
                select = "2", start = "1", both = true,
            ),
            // リモコンとヌンチャク。画面にさわった所を、リモコンで指した所にする
            options = mapOf("dolphin_wiimote_default_device" to "nunchuk", "dolphin_ir_mode" to "2"),
            byCode = true, touch = true, savesInFiles = true,
        ),
        GameSystem(
            "gb", R.string.sys_gb, listOf("gb", "gameboy", "ゲームボーイ"),
            listOf("Game Boy"), listOf("Color", "Advance"),
            setOf("gb"), "gambatte", "Gambatte", "Nintendo - Game Boy", nintendo2,
            aspect = 10f / 9f,
        ),
        GameSystem(
            "gbc", R.string.sys_gbc, listOf("gbc", "gameboycolor", "ゲームボーイカラー"),
            listOf("Game Boy Color"), emptyList(),
            setOf("gbc", "gb"), "gambatte", "Gambatte", "Nintendo - Game Boy Color", nintendo2,
            aspect = 10f / 9f,
        ),
        GameSystem(
            "gba", R.string.sys_gba, listOf("gba", "gameboyadvance", "ゲームボーイアドバンス"),
            listOf("Game Boy Advance"), emptyList(),
            setOf("gba"), "mgba", "mGBA", "Nintendo - Game Boy Advance", nintendo2.copy(shoulders = lr),
            aspect = 3f / 2f,
        ),
        GameSystem(
            "vb", R.string.sys_vb, listOf("vb", "virtualboy", "バーチャルボーイ"),
            listOf("Virtual Boy"), emptyList(),
            setOf("vb", "vboy"), "mednafen_vb", "Beetle VB", "Nintendo - Virtual Boy",
            nintendo2.copy(shoulders = lr, dpad2 = true),
            aspect = 384f / 224f,
        ),
        GameSystem(
            "nds", R.string.sys_nds, listOf("nds", "ds", "nintendods", "ニンテンドーDS"),
            listOf("Nintendo DS"), listOf("DSi"),
            setOf("nds"), "melondsds", "melonDS DS", "Nintendo - Nintendo DS",
            PadLayout(
                listOf(FaceButton(Pad.Y, "Y"), FaceButton(Pad.X, "X"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")),
                shoulders = lr,
            ),
            // 通信はしない。本体の中のソフト（BIOS）は、コアに入っている代わりのものを使う
            options = mapOf(
                "melonds_number_of_screen_layouts" to "1", "melonds_touch_mode" to "touch", "melonds_console_mode" to "ds",
                "melonds_sysfile_mode" to "builtin", "melonds_network_mode" to "disabled", "melonds_mic_input" to "silence",
                "melonds_homebrew_sdcard" to "disabled", "melonds_dsi_sdcard" to "disabled", "melonds_show_current_layout" to "disabled",
                "melonds_show_mic_state" to "disabled", "melonds_show_camera_state" to "disabled", "melonds_show_lid_state" to "disabled",
            ),
            byCode = true, touch = true, aspect = 512f / 192f,
            // 左右に並べる → 上の画面を大きく → 下の画面を大きく
            screens = listOf(
                ScreenMode(mapOf("melonds_screen_layout1" to "left-right"), 512f / 192f),
                ScreenMode(mapOf("melonds_screen_layout1" to "largescreen-top"), 768f / 384f),
                ScreenMode(mapOf("melonds_screen_layout1" to "largescreen-bottom"), 768f / 384f),
            ),
        ),
        GameSystem(
            "3ds", R.string.sys_3ds, listOf("3ds", "nintendo3ds", "ニンテンドー3DS"),
            listOf("Nintendo 3DS"), emptyList(),
            linkedSetOf("3ds", "cci", "cxi", "3dsx"), "citra", "Citra", "Nintendo - Nintendo 3DS",
            PadLayout(
                listOf(FaceButton(Pad.Y, "Y"), FaceButton(Pad.X, "X"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")),
                shoulders = lr, both = true,
            ),
            byCode = true, touch = true, savesInFiles = true, aspect = 400f / 480f, gles = 0x30002,
        ),
        // セガ
        GameSystem(
            "sg1000", R.string.sys_sg1000, listOf("sg1000", "sg-1000"),
            listOf("SG-1000"), emptyList(),
            setOf("sg"), "genesis_plus_gx", "Genesis Plus GX", "Sega - SG-1000",
            PadLayout(listOf(FaceButton(Pad.B, "1"), FaceButton(Pad.A, "2")), select = null, start = "PAUSE"),
        ),
        GameSystem(
            "sms", R.string.sys_sms, listOf("sms", "mastersystem", "mark3", "markiii", "マスターシステム"),
            listOf("Master System", "Mark III"), emptyList(),
            setOf("sms"), "genesis_plus_gx", "Genesis Plus GX", "Sega - Master System - Mark III",
            PadLayout(listOf(FaceButton(Pad.B, "1"), FaceButton(Pad.A, "2")), select = null, start = "PAUSE"),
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
            "sat", R.string.sys_sat, listOf("saturn", "segasaturn", "ss", "セガサターン", "サターン"),
            listOf("Saturn"), emptyList(),
            linkedSetOf("cue", "ccd", "chd", "iso", "m3u"), "yabasanshiro", "YabaSanshiro", "Sega - Saturn",
            PadLayout(
                listOf(
                    FaceButton(Pad.B, "A"), FaceButton(Pad.A, "B"), FaceButton(Pad.R, "C"),
                    FaceButton(Pad.Y, "X"), FaceButton(Pad.X, "Y"), FaceButton(Pad.L, "Z"),
                ),
                shoulders = listOf(FaceButton(Pad.L2, "L"), FaceButton(Pad.R2, "R")), select = null,
            ),
            bios = Bios("saturn_bios.bin", 512 shl 10), byCode = true, disc = true,
        ),
        GameSystem(
            "dc", R.string.sys_dc, listOf("dc", "dreamcast", "ドリームキャスト"),
            listOf("Dreamcast"), emptyList(),
            linkedSetOf("gdi", "cue", "chd", "cdi", "m3u", "elf"), "flycast", "Flycast", "Sega - Dreamcast",
            PadLayout(
                listOf(FaceButton(Pad.Y, "X"), FaceButton(Pad.X, "Y"), FaceButton(Pad.B, "A"), FaceButton(Pad.A, "B")),
                shoulders = listOf(FaceButton(Pad.L2, "L"), FaceButton(Pad.R2, "R")), select = null, both = true,
            ),
            byCode = true, disc = true, savesInFiles = true,
        ),
        GameSystem(
            "gg", R.string.sys_gg, listOf("gg", "gamegear", "ゲームギア"),
            listOf("Game Gear"), emptyList(),
            setOf("gg"), "genesis_plus_gx", "Genesis Plus GX", "Sega - Game Gear",
            PadLayout(listOf(FaceButton(Pad.B, "1"), FaceButton(Pad.A, "2")), select = null),
            aspect = 10f / 9f,
        ),
        // NEC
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
        // SNK
        GameSystem(
            "ngp", R.string.sys_ngp, listOf("ngp", "neogeopocket", "ネオジオポケット"),
            listOf("Neo Geo Pocket"), listOf("Color"),
            setOf("ngp"), "mednafen_ngp", "Beetle NeoPop", "SNK - Neo Geo Pocket",
            PadLayout(listOf(FaceButton(Pad.B, "A"), FaceButton(Pad.A, "B")), select = null, start = "OPTION"),
            aspect = 20f / 19f,
        ),
        GameSystem(
            "ngpc", R.string.sys_ngpc, listOf("ngpc", "neogeopocketcolor", "ネオジオポケットカラー"),
            listOf("Neo Geo Pocket Color"), emptyList(),
            setOf("ngc", "ngpc"), "mednafen_ngp", "Beetle NeoPop", "SNK - Neo Geo Pocket Color",
            PadLayout(listOf(FaceButton(Pad.B, "A"), FaceButton(Pad.A, "B")), select = null, start = "OPTION"),
            aspect = 20f / 19f,
        ),
        // バンダイ
        GameSystem(
            "ws", R.string.sys_ws, listOf("ws", "wonderswan", "ワンダースワン"),
            listOf("WonderSwan"), listOf("Color"),
            setOf("ws"), "mednafen_wswan", "Beetle WonderSwan", "Bandai - WonderSwan",
            PadLayout(listOf(FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")), select = null),
            aspect = 14f / 9f,
        ),
        GameSystem(
            "wsc", R.string.sys_wsc, listOf("wsc", "wonderswancolor", "ワンダースワンカラー"),
            listOf("WonderSwan Color"), emptyList(),
            setOf("wsc"), "mednafen_wswan", "Beetle WonderSwan", "Bandai - WonderSwan Color",
            PadLayout(listOf(FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")), select = null),
            aspect = 14f / 9f,
        ),
        // ソニー
        GameSystem(
            "psx", R.string.sys_psx, listOf("psx", "ps1", "ps", "playstation", "プレイステーション"),
            listOf("PlayStation"), listOf("PlayStation 2", "PlayStation 3", "Portable", "Vita"),
            linkedSetOf("cue", "ccd", "chd", "pbp", "iso", "exe", "m3u"), "pcsx_rearmed", "PCSX ReARMed", "Sony - PlayStation", sony,
            byCode = true, disc = true,
            padDevice = 517,             // デュアルショック（アナログに対応したゲームだけが、スティックを使う）
        ),
        GameSystem(
            "ps2", R.string.sys_ps2, listOf("ps2", "playstation2", "プレイステーション2"),
            listOf("PlayStation 2"), emptyList(),
            linkedSetOf("iso", "chd", "cso", "elf"), "play", "Play!", "Sony - PlayStation 2", sony,
            byCode = true, savesInFiles = true,
        ),
        GameSystem(
            "psp", R.string.sys_psp, listOf("psp", "playstationportable"),
            listOf("PlayStation Portable"), emptyList(),
            linkedSetOf("iso", "cso", "chd", "pbp"), "ppsspp", "PPSSPP", "Sony - PlayStation Portable",
            sony.copy(shoulders = lr), byCode = true, savesInFiles = true, aspect = 480f / 272f,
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
