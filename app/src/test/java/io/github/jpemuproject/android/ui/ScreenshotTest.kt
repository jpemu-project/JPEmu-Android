// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.view.View
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.ScreenOrientation
import io.github.jpemuproject.android.data.DocFile
import io.github.jpemuproject.android.data.Game
import io.github.jpemuproject.android.data.SystemFolder
import io.github.jpemuproject.android.data.Systems
import io.github.jpemuproject.android.look.Skins
import io.github.jpemuproject.android.play.BezelLayout
import io.github.jpemuproject.android.play.TouchControlsView
import org.junit.Rule
import org.junit.Test

/**
 * 画面写真を撮る（gradle :app:recordPaparazziDebug）。写真は src/test/snapshots/images にできる。
 * ゲームの名前などは見本のデータ。
 */
class ScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja"), theme = "android:Theme.Material.Light.NoActionBar")

    @org.junit.Before fun useLight() { Win.skin = Skins.light }

    private val nes = Systems.byId("nes")!!
    private val folders = listOf("nes", "snes", "gb", "gbc", "gba", "md", "pce", "gg").map { id ->
        SystemFolder(Systems.byId(id)!!, Uri.parse("content://com.android.externalstorage.documents/tree/primary%3A3_00_Emulator%2F3-01_Rom%2F$id"))
    }
    private val counts = mapOf("nes" to 1053, "snes" to 1446, "gb" to 781, "gbc" to 476, "gba" to 793, "md" to 512, "pce" to 340, "gg" to 270)

    // Windows 版で名前をそろえたファイル（拡張子を除いた名前がそのまま出る）
    private val games = listOf(
        "10ヤードファイト.zip", "1942.zip", "グラディウス.zip", "ゼビウス.zip", "スーパーマリオブラザーズ.zip",
        "ドラゴンクエスト.zip", "ロックマン.zip", "ファイナルファンタジー.zip", "my_hack.nes",
    ).mapIndexed { i, n -> Game(DocFile("doc$i", n, false, 40960, 0)) }

    @Test
    fun home_first_run() = paparazzi.snapshot {
        JPEmuTheme { HomeContent(null, emptyList(), { null }, {}, {}, {}, {}, {}) }
    }

    @Test
    fun home() = paparazzi.snapshot {
        JPEmuTheme { HomeContent("0.2.0", folders, { counts[it.sys.id] }, {}, {}, {}, {}, {}) }
    }

    @Test
    fun add_system() = paparazzi.snapshot {
        JPEmuTheme {
            HomeContent(null, folders.take(3), { counts[it.sys.id] }, {}, {}, {}, {}, {})
            SystemChooser(Systems.all.drop(3), {}, {})
        }
    }

    @Test
    fun games() = paparazzi.snapshot {
        JPEmuTheme { GamesContent(nes, games, false, false, "", {}, boxart = false, art = { BoxArtFrame(null) }, {}, {}, {}, {}, {}) }
    }

    @Test
    fun games_boxart_search() = paparazzi.snapshot {
        JPEmuTheme { GamesContent(nes, games, false, true, "", {}, boxart = true, art = { BoxArtFrame(null) }, {}, {}, {}, {}, {}) }
    }

    @Test
    fun restore() = paparazzi.snapshot {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo"))
        fun item(sys: String, unit: String, spec: Int, time: Long) = io.github.jpemuproject.android.data.SaveRestore.Item(
            Systems.byId(sys)!!, unit, spec, mapOf(unit to java.io.File.createTempFile("save", ".srm").also { it.deleteOnExit(); it.setLastModified(time) }))
        JPEmuTheme {
            RestoreContent(listOf(
                item("snes", "ドラゴンクエストV", -1, 1_797_900_000_000), item("psp", "PSP/SAVEDATA/ULJM05500", 0, 1_797_800_000_000), item("gb", "ポケットモンスター 赤", -1, 1_797_000_000_000),
            ), {}, {})
        }
    }

    @Test
    fun settings() = paparazzi.snapshot {
        JPEmuTheme {
            SettingsContent(
                skin = Win.skin, onSkin = {}, language = null, onLanguage = {},
                saveFolder = "Emulator/Save", onPickSave = {}, onUseAppFolder = {},
                boxart = true, onBoxart = {}, cores = listOf("fceumm", "snes9x"), onDeleteCore = {},
                checkResult = null, onCheckUpdate = {}, onOpenSite = {}, onBack = {},
            )
        }
    }

    /** 遊ぶ画面（横）。窓の中の色の帯はゲームの画面の代わり */
    private fun playScreen(ctx: Context, sysId: String, title: String, mode: Int = 0): View {
        val sys = Systems.byId(sysId)!!
        val m = sys.screens.getOrNull(mode)
        return BezelLayout(ctx, m?.aspect ?: sys.aspect, "メニュー", Win.skin).apply {
            lit = true
            screen = object : View(ctx) {
                val p = Paint()
                override fun onDraw(c: Canvas) {
                    c.drawColor(Color.BLACK)
                    val colors = intArrayOf(Color.rgb(0xE3, 0xF0, 0xFF), Color.rgb(0xFF, 0x1A, 0x3C), Color.rgb(0x00, 0xF0, 0xB0), Color.rgb(0x28, 0x6C, 0xFF))
                    val bh = height / 4f
                    colors.forEachIndexed { i, col ->
                        p.shader = android.graphics.LinearGradient(width * 0.08f, 0f, width * 0.6f, 0f, Color.BLACK, col, android.graphics.Shader.TileMode.CLAMP)
                        c.drawRect(width * 0.08f, i * bh + bh * 0.05f, width.toFloat(), (i + 1) * bh - bh * 0.05f, p)
                    }
                }
            }
            controls = TouchControlsView(ctx, m?.pad ?: sys.pad, Win.skin, {}, {})
        }
    }

    @Test
    fun play_nes() {
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja", orientation = ScreenOrientation.LANDSCAPE))
        paparazzi.snapshot(playScreen(paparazzi.context, "nes", "スーパーマリオブラザーズ"))
    }

    @Test
    fun play_snes() {
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja", orientation = ScreenOrientation.LANDSCAPE))
        paparazzi.snapshot(playScreen(paparazzi.context, "snes", "スーパーマリオワールド"))
    }

    /** 全機種のボタンの並び（本物のコントローラーと見比べるため） */
    @Test
    fun pads() {
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja", orientation = ScreenOrientation.LANDSCAPE))
        for (s in Systems.all) paparazzi.snapshot(playScreen(paparazzi.context, s.id, ""), name = s.id)
        paparazzi.snapshot(playScreen(paparazzi.context, "ws", "", 1), name = "ws_tall")
    }

    /** 全機種で、どのボタンの真ん中を押しても、そのボタンだけが押されること（重なりや割り当ての間違いがないこと） */
    @Test
    fun pads_press() {
        val ctx = paparazzi.context
        val turned = Systems.all.flatMap { s -> s.screens.mapNotNull { m -> m.pad?.let { s.copy(id = s.id + " 縦", pad = it, aspect = m.aspect) } } }
        org.junit.Assert.assertEquals(2, turned.size)
        for (sys in Systems.all + turned) {
            for ((w, h) in listOf(2340 to 1080, 2220 to 1080, 1920 to 1080)) {
                var mask = 0
                val moved = arrayOf(0f to 0f, 0f to 0f)
                val v = TouchControlsView(ctx, sys.pad, Win.skin, { mask = it }, {}, { x, y -> moved[0] = x to y }, { x, y -> moved[1] = x to y })
                // 画面の枠は、端末の画面の真ん中に、比に合わせて置く
                val bh = h * 0.93f
                val bw = minOf(bh * 0.86f * sys.aspect + h * 0.08f, w * 0.62f)
                val out = android.graphics.RectF((w - bw) / 2, 0f, (w + bw) / 2, bh)
                v.setBezel(out, android.graphics.RectF(w / 2f, bh - 60, w / 2f + 100, bh), out)
                v.layout(0, 0, w, h)
                fun touch(action: Int, x: Float, y: Float) = android.view.MotionEvent.obtain(0, 0, action, x, y, 0).let { v.onTouchEvent(it); it.recycle() }
                val targets = v.targets()
                org.junit.Assert.assertEquals("${sys.id} 同じ番号のボタンが2つある", targets.size, targets.map { it.first }.toSet().size)
                for ((id, x, y) in targets) {
                    touch(android.view.MotionEvent.ACTION_DOWN, x, y)
                    org.junit.Assert.assertEquals("${sys.id} ${w}x$h のボタン $id", 1 shl id, mask)
                    touch(android.view.MotionEvent.ACTION_UP, x, y)
                    org.junit.Assert.assertEquals(0, mask)
                }
                v.stickPlaces().forEachIndexed { i, (x, y, r) ->
                    touch(android.view.MotionEvent.ACTION_DOWN, x + r * 0.9f, y)
                    org.junit.Assert.assertEquals("${sys.id} のスティック $i 横", 1f, moved[i].first, 0.01f)
                    org.junit.Assert.assertEquals("${sys.id} のスティック $i 縦", 0f, moved[i].second, 0.01f)
                    org.junit.Assert.assertEquals(0f to 0f, moved[1 - i])
                    touch(android.view.MotionEvent.ACTION_UP, x, y)
                    org.junit.Assert.assertEquals(0f to 0f, moved[i])
                }
            }
        }
    }

    /** ホーム画面のアイコン（丸・角丸の枠に入れたときの見え方） */
    @Test
    fun launcher_icon() {
        val ctx = paparazzi.context
        val row = android.widget.LinearLayout(ctx).apply {
            setBackgroundColor(Color.rgb(60, 64, 72))
            setPadding(40, 40, 40, 40)
        }
        for (shape in listOf("circle", "squircle")) {
            // 画面写真の道具はアダプティブアイコンをそのまま描けないので、白い台と前景（mipmap-anydpi-v26/ic_launcher.xml と同じ組み合わせ）を重ねて描く
            val icon = ctx.getDrawable(io.github.jpemuproject.android.R.drawable.ic_launcher_foreground)
            row.addView(object : View(ctx) {
                override fun onDraw(c: Canvas) {
                    val path = android.graphics.Path()
                    if (shape == "circle") path.addCircle(width / 2f, height / 2f, width / 2f, android.graphics.Path.Direction.CW)
                    else path.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), width * 0.3f, width * 0.3f, android.graphics.Path.Direction.CW)
                    c.clipPath(path)
                    c.drawColor(Color.WHITE)
                    // アダプティブアイコンは 108dp のうち 72dp が見えるので、少し大きく描いて真ん中を見せる
                    val extra = (width * 0.25f).toInt()
                    icon?.setBounds(-extra, -extra, width + extra, height + extra)
                    icon?.draw(c)
                }
            }, android.widget.LinearLayout.LayoutParams(300, 300).apply { setMargins(30, 0, 30, 0) })
        }
        paparazzi.snapshot(row)
    }

    @Test
    fun play_md() {
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja", orientation = ScreenOrientation.LANDSCAPE))
        paparazzi.snapshot(playScreen(paparazzi.context, "md", "ソニック・ザ・ヘッジホッグ"))
    }

    @Test
    fun play_gba() {
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja", orientation = ScreenOrientation.LANDSCAPE))
        paparazzi.snapshot(playScreen(paparazzi.context, "gba", "ポケットモンスター ルビー"))
    }
}
