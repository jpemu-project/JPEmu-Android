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

/**
 * 右側に並べるボタン（label は画面に出す文字）。
 * x・y は、ボタンの並びの真ん中からの位置（ボタン1つの大きさが 1）。null なら、数に合わせた決まった並びにする。
 * color は本物のボタンの色（0 なら色を付けない）、pill は横長のボタン。
 */
data class FaceButton(
    val id: Int, val label: String, val x: Float? = null, val y: Float = 0f, val size: Float = 1f,
    val color: Int = 0, val pill: Boolean = false,
)

/** 本物のコントローラーのボタンの色（地が透けるくらいにうすくする） */
object PadColor {
    const val GREEN = 0xA02FA968.toInt()
    const val BLUE = 0xA03F7FE0.toInt()
    const val YELLOW = 0xB0F2C230.toInt()
    const val RED = 0xA0E5534B.toInt()
}

/** 画面上のボタンの並び */
data class PadLayout(
    val face: List<FaceButton>,          // 右側のボタン（2つ・3つ・4つ・6つ）
    val shoulders: List<FaceButton> = emptyList(),   // 上のボタン（左・右、あれば左2・右2 の順）
    val select: String? = "SELECT",       // 出さないときは null
    val start: String? = "START",         // 出さないときは null
    val stick: Boolean = false,           // 左にアナログスティックを出す（both でなければ、十字キーの代わり）
    val cButtons: Boolean = false,        // 右に C ボタン4つを出し、ボタンを本物と同じ色にする（N64）
    val z: Boolean = false,               // Z トリガーを出す（N64）
    val dpad2: List<Int>? = null,         // 2つ目の十字キーのボタン番号（上・下・左・右）。右に出す（バーチャルボーイ）
    val dpadNames: Pair<String, String> = "" to "",   // 左右の十字キーに出す字（ワンダースワンの縦画面の Y・X）
    val dpad2Left: Boolean = false,       // 2つ目の十字キーを、左の上に出す（ワンダースワンの Y1〜Y4）
    val stickTop: Boolean = false,        // both のとき、スティックを十字キーの上に置く（ドリームキャストなど）
    val stick2: Boolean = false,          // 右にもスティックを出す（プレイステーション・ゲームキューブの C スティック）
    val stick2Color: Int = 0,
    val l3r3: Boolean = false,            // スティックを押し込むボタン（L3・R3）を出す
    val both: Boolean = false,            // 左に、十字キーとスティックの両方を出す（プレイステーションなど）
)

/** 2画面の並べ方や、画面の向き（コアの設定と、そのときの縦横の比。ボタンの並びも変わるときは pad） */
data class ScreenMode(val options: Map<String, String>, val aspect: Float, val pad: PadLayout? = null)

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
    val turns: Boolean = false,           // screens が画面の向き（横・縦）か。ゲームごとに違うので、ゲームごとに覚える（ワンダースワン）
    val saveFiles: List<SaveFiles> = emptyList(),     // コアが自分で作るセーブのファイル
    val aspect: Float = 4f / 3f,          // 画面の縦横の比（だいたい）
) {
    /** 何人まで、コントローラーを別々に使えるか。携帯機は1人 */
    val players: Int get() = when (id) {
        "n64", "n64dd", "gc", "wii", "dc" -> 4
        "nes", "fds", "snes", "sg1000", "sms", "md", "s32x", "sat", "pce", "sgx", "psx", "ps2" -> 2
        else -> 1
    }

    fun acceptsExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == "zip" || ext in extensions
    }
}

/** ワンダースワンのソフトの終わりには、縦に持って遊ぶゲームかどうかの印がある */
object WonderSwanRom {
    fun isTall(rom: java.io.File): Boolean = try {
        java.io.RandomAccessFile(rom, "r").use { f ->
            val b = ByteArray(16)
            f.seek(f.length() - b.size)
            f.readFully(b)
            b[0] == 0xEA.toByte() && b[12].toInt() and 1 != 0      // 最初の1バイトは、どのソフトも同じ（起動の命令）
        }
    } catch (_: java.io.IOException) { false }
}

object Systems {
    private val lr = listOf(FaceButton(Pad.L, "L"), FaceButton(Pad.R, "R"))
    private val sony = PadLayout(
        listOf(FaceButton(Pad.Y, "□"), FaceButton(Pad.X, "△"), FaceButton(Pad.B, "×"), FaceButton(Pad.A, "○")),
        shoulders = listOf(FaceButton(Pad.L, "L1"), FaceButton(Pad.R, "R1"), FaceButton(Pad.L2, "L2"), FaceButton(Pad.R2, "R2")),
        both = true,
    )
    private val dualShock = sony.copy(stick2 = true, l3r3 = true)
    // メガドライブの6ボタンのパッド。Genesis Plus GX・PicoDrive は libretro の Y・B・A を A・B・C に、L・X・R を X・Y・Z に使う
    private val sega6 = PadLayout(
        listOf(
            FaceButton(Pad.Y, "A"), FaceButton(Pad.B, "B"), FaceButton(Pad.A, "C"),
            FaceButton(Pad.L, "X"), FaceButton(Pad.X, "Y"), FaceButton(Pad.R, "Z"),
        ),
        shoulders = listOf(FaceButton(Pad.L, ""), FaceButton(Pad.SELECT, "MODE")), select = null,
    )
    private val wonderSwan = PadLayout(
        listOf(FaceButton(Pad.B, "B"), FaceButton(Pad.A, "A")), select = null,
        dpad2 = listOf(Pad.R2, Pad.L2, Pad.L, Pad.R), dpad2Left = true,
    )
    // 本体を縦に持つと、左下に Y1〜Y4、右下に X1〜X4 が来る。コアは縦のとき、十字キーを Y に、X・B・Y・A を X に、L・R を A・B に使う
    private val wonderSwanTall = PadLayout(
        listOf(FaceButton(Pad.R, "B"), FaceButton(Pad.L, "A")), select = null,
        dpad2 = listOf(Pad.X, Pad.B, Pad.Y, Pad.A), dpadNames = "Y" to "X",
    )
    private val wonderSwanTurns = listOf(
        ScreenMode(mapOf("wswan_rotate_display" to "landscape", "wswan_rotate_keymap" to "auto"), 14f / 9f),
        ScreenMode(mapOf("wswan_rotate_display" to "portrait", "wswan_rotate_keymap" to "auto"), 9f / 14f, wonderSwanTall),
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
                listOf(
                    FaceButton(Pad.Y, "Y", color = PadColor.GREEN), FaceButton(Pad.X, "X", color = PadColor.BLUE),
                    FaceButton(Pad.B, "B", color = PadColor.YELLOW), FaceButton(Pad.A, "A", color = PadColor.RED),
                ),
                shoulders = lr,
            ),
        ),
        GameSystem(
            "n64", R.string.sys_n64, listOf("n64", "nintendo64", "ニンテンドウ64", "ニンテンドー64"),
            listOf("Nintendo 64"), listOf("DD"),
            setOf("n64", "z64", "v64"), "mupen64plus_next_gles3", "Mupen64Plus-Next", "Nintendo - Nintendo 64",
            // Mupen64Plus-Next は libretro の B を A に、Y を B に、L2 を Z に使う
            PadLayout(listOf(FaceButton(Pad.Y, "B", color = PadColor.GREEN), FaceButton(Pad.B, "A", color = PadColor.BLUE)), shoulders = lr, select = null, stick = true, both = true, cButtons = true, z = true),
        ),
        GameSystem(
            "n64dd", R.string.sys_n64dd, listOf("64dd", "n64dd", "nintendo64dd", "ニンテンドウ64DD"),
            listOf("64DD"), emptyList(),
            setOf("ndd"), "parallel_n64", "ParaLLEl N64", "Nintendo - Nintendo 64DD",
            PadLayout(listOf(FaceButton(Pad.Y, "B", color = PadColor.GREEN), FaceButton(Pad.B, "A", color = PadColor.BLUE)), shoulders = lr, select = null, stick = true, both = true, cButtons = true, z = true),
            options = mapOf("parallel-n64-gfxplugin" to "glide64", "parallel-n64-rspplugin" to "cxd4"),
            bios = Bios("64DD_IPL.bin", 4 shl 20),
        ),
        GameSystem(
            "gc", R.string.sys_gc, listOf("gc", "ngc", "gamecube", "ゲームキューブ"),
            listOf("GameCube"), emptyList(),
            linkedSetOf("iso", "gcm", "rvz", "gcz", "ciso", "wia", "dol"), "dolphin", "Dolphin", "Nintendo - GameCube",
            PadLayout(
                // 大きな A のまわりに、左下に B、右に X、上に Y
                listOf(
                    FaceButton(Pad.A, "A", -0.08f, 0.1f, 1.2f, PadColor.GREEN), FaceButton(Pad.B, "B", -1.12f, 0.72f, 0.8f, PadColor.RED),
                    FaceButton(Pad.X, "X", 1.08f, -0.05f, 0.85f), FaceButton(Pad.Y, "Y", -0.25f, -1.08f, 0.85f),
                ),
                shoulders = listOf(FaceButton(Pad.L, ""), FaceButton(Pad.R, "Z"), FaceButton(Pad.L2, "L"), FaceButton(Pad.R2, "R")), select = null,
                both = true, stickTop = true, stick2 = true, stick2Color = PadColor.YELLOW,
            ),
            byCode = true, saveFiles = listOf(SaveFiles(listOf("User/GC"), """.+\.(gci|raw|sav)""")),
        ),
        GameSystem(
            "wii", R.string.sys_wii, listOf("wii", "nintendowii"),
            listOf("Nintendo - Wii"), listOf("Wii U", "Digital"),
            linkedSetOf("rvz", "wbfs", "iso", "gcz", "ciso", "wia", "wad", "dol"), "dolphin", "Dolphin", "Nintendo - Wii",
            PadLayout(
                // Dolphin のヌンチャクの割り当て：－・＋ は L・R、1・2 は START・SELECT、HOME は R3
                listOf(
                    FaceButton(Pad.L, "－", -1f, -1.95f, pill = true), FaceButton(15, "HOME", 0f, -1.95f, pill = true), FaceButton(Pad.R, "＋", 1f, -1.95f, pill = true),
                    FaceButton(Pad.A, "A", 0f, -0.55f, 1.3f), FaceButton(Pad.START, "1", -0.65f, 0.85f, 0.85f), FaceButton(Pad.SELECT, "2", 0.65f, 0.85f, 0.85f),
                ),
                // ヌンチャクの C・Z と、リモコンの裏の B
                shoulders = listOf(FaceButton(Pad.X, "C"), FaceButton(Pad.B, "B"), FaceButton(Pad.Y, "Z"), FaceButton(Pad.R2, "SHAKE")),
                select = null, start = null, both = true, stickTop = true,
            ),
            // リモコンとヌンチャク。画面にさわった所を、リモコンで指した所にする
            options = mapOf("dolphin_wiimote_default_device" to "nunchuk", "dolphin_ir_mode" to "2"),
            byCode = true, touch = true, saveFiles = listOf(SaveFiles(listOf("User/Wii/title"), """.+/title/(?!00000001/).+/data/.+""", "User/Wii/title/[^/]+/[^/]+/data")),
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
            nintendo2.copy(shoulders = lr, dpad2 = listOf(Pad.R_UP, Pad.R_DOWN, Pad.R_LEFT, Pad.R_RIGHT)),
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
                shoulders = lr, both = true, stickTop = true,
            ),
            byCode = true, touch = true, saveFiles = listOf(SaveFiles(listOf("Citra/sdmc/Nintendo 3DS"), """.+/(title/[^/]+/[^/]+/data|extdata)/.+""", ".+?/(?:title/[^/]+/[^/]+/data|extdata/[^/]+/[^/]+)")), aspect = 400f / 480f, gles = 0x30002,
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
            sega6,
        ),
        GameSystem(
            "s32x", R.string.sys_s32x, listOf("32x", "sega32x", "super32x", "スーパー32X"),
            listOf("32X"), emptyList(),
            setOf("32x", "bin"), "picodrive", "PicoDrive", "Sega - 32X",
            sega6,
            options = mapOf("picodrive_input1" to "6 button pad", "picodrive_input2" to "6 button pad"),
        ),
        GameSystem(
            "sat", R.string.sys_sat, listOf("saturn", "segasaturn", "ss", "セガサターン", "サターン"),
            listOf("Saturn"), emptyList(),
            linkedSetOf("cue", "ccd", "chd", "iso", "m3u"), "yabasanshiro", "YabaSanshiro", "Sega - Saturn",
            PadLayout(
                listOf(
                    // YabaSanshiro は libretro の L を C に、R を Z に使う
                    FaceButton(Pad.B, "A"), FaceButton(Pad.A, "B"), FaceButton(Pad.L, "C"),
                    FaceButton(Pad.Y, "X"), FaceButton(Pad.X, "Y"), FaceButton(Pad.R, "Z"),
                ),
                shoulders = listOf(FaceButton(Pad.L2, "L"), FaceButton(Pad.R2, "R")), select = null,
            ),
            bios = Bios("saturn_bios.bin", 512 shl 10), byCode = true, disc = true, saveFiles = listOf(SaveFiles(listOf("yabasanshiro"), """yabasanshiro/backup\.bin""")),
        ),
        GameSystem(
            "dc", R.string.sys_dc, listOf("dc", "dreamcast", "ドリームキャスト"),
            listOf("Dreamcast"), emptyList(),
            linkedSetOf("gdi", "cue", "chd", "cdi", "m3u", "elf"), "flycast", "Flycast", "Sega - Dreamcast",
            PadLayout(
                listOf(
                    FaceButton(Pad.Y, "X", color = PadColor.YELLOW), FaceButton(Pad.X, "Y", color = PadColor.GREEN),
                    FaceButton(Pad.B, "A", color = PadColor.RED), FaceButton(Pad.A, "B", color = PadColor.BLUE),
                ),
                shoulders = listOf(FaceButton(Pad.L2, "L"), FaceButton(Pad.R2, "R")), select = null, both = true, stickTop = true,
            ),
            byCode = true, disc = true, 
            // Flycast のメモリーカード（VMU）。ふつうは system の中、ゲームごとに分ける設定ならセーブの場所
            saveFiles = listOf(SaveFiles(listOf("dc"), """dc/vmu_save_[^/]+\.bin""", inSystem = true), SaveFiles(listOf(""), """[^/]+\.bin""")),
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
            wonderSwan,
            aspect = 14f / 9f,
            screens = wonderSwanTurns, turns = true,
        ),
        GameSystem(
            "wsc", R.string.sys_wsc, listOf("wsc", "wonderswancolor", "ワンダースワンカラー"),
            listOf("WonderSwan Color"), emptyList(),
            setOf("wsc"), "mednafen_wswan", "Beetle WonderSwan", "Bandai - WonderSwan Color",
            wonderSwan,
            aspect = 14f / 9f,
            screens = wonderSwanTurns, turns = true,
        ),
        // ソニー
        GameSystem(
            "psx", R.string.sys_psx, listOf("psx", "ps1", "ps", "playstation", "プレイステーション"),
            listOf("PlayStation"), listOf("PlayStation 2", "PlayStation 3", "Portable", "Vita"),
            linkedSetOf("cue", "ccd", "chd", "pbp", "iso", "exe", "m3u"), "pcsx_rearmed", "PCSX ReARMed", "Sony - PlayStation", dualShock,
            byCode = true, disc = true,
            padDevice = 517,             // デュアルショック（アナログに対応したゲームだけが、スティックを使う）
        ),
        GameSystem(
            "ps2", R.string.sys_ps2, listOf("ps2", "playstation2", "プレイステーション2"),
            listOf("PlayStation 2"), emptyList(),
            linkedSetOf("iso", "chd", "cso", "elf"), "play", "Play!", "Sony - PlayStation 2", dualShock,
            byCode = true, saveFiles = listOf(SaveFiles(listOf("Play Data Files/vfs/mc0", "Play Data Files/vfs/mc1"), unit = "Play Data Files/vfs/mc[01]/[^/]+")),
        ),
        GameSystem(
            "psp", R.string.sys_psp, listOf("psp", "playstationportable"),
            listOf("PlayStation Portable"), emptyList(),
            linkedSetOf("iso", "cso", "chd", "pbp"), "ppsspp", "PPSSPP", "Sony - PlayStation Portable",
            // チートを ON にしたとき（途中からでも）効くように、仕組みは初めから入れておく
            sony.copy(shoulders = lr), options = mapOf("ppsspp_cheats" to "enabled"), byCode = true, saveFiles = listOf(SaveFiles(listOf("PSP/SAVEDATA"), unit = "PSP/SAVEDATA/[^/]+")), aspect = 480f / 272f,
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
