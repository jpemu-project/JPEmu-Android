// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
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
import java.io.File

/** 公式サイトに載せる画面写真。ゲームの画面は build/site-game.png があれば、それを窓の中に出す（無ければ黒） */
class SiteScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja"), theme = "android:Theme.Material.Light.NoActionBar")

    private val counts = linkedMapOf("nes" to 1053, "snes" to 1446, "gb" to 781, "gbc" to 476, "gba" to 793, "md" to 512, "pce" to 340, "gg" to 270)
    private val folders = counts.keys.map { SystemFolder(Systems.byId(it)!!, Uri.parse("content://x/tree/primary%3A$it")) }
    private val games = listOf(
        "10ヤードファイト", "1942", "F1レース", "アイスクライマー", "イー・アル・カンフー", "エキサイトバイク", "エレベーターアクション",
        "ギャラガ", "グラディウス", "スーパーマリオブラザーズ", "ゼビウス", "ドラゴンクエスト", "マッピー", "ロックマン",
    ).mapIndexed { i, n -> Game(DocFile("doc$i", "$n.zip", false, 40960, 0)) }

    @Test
    fun site() {
        for (s in Skins.all) {
            Win.skin = s
            paparazzi.snapshot("home_${s.id}") { JPEmuTheme { HomeContent(null, folders, { counts[it.sys.id] }, {}, {}, {}, {}, {}) } }
        }
        Win.skin = Skins.light
        paparazzi.snapshot("games") { JPEmuTheme { GamesContent(Systems.byId("nes")!!, games, false, false, "", {}, boxart = true, art = null, {}, {}, {}, {}, {}) } }
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja", orientation = ScreenOrientation.LANDSCAPE))
        val ctx = paparazzi.context
        val shot = File("build/site-game.png").takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        for (s in Skins.all) {
            val nes = Systems.byId("nes")!!
            paparazzi.snapshot(
                BezelLayout(ctx, BezelLayout.aspectOf("nes"), "メニュー", s).apply {
                    lit = true
                    screen = ImageView(ctx).apply {
                        setBackgroundColor(0xFF000000.toInt())
                        scaleType = ImageView.ScaleType.FIT_XY
                        shot?.let { setImageBitmap(it) }
                    }
                    controls = TouchControlsView(ctx, nes.pad, s, {}, {})
                },
                "play_${s.id}",
            )
        }
    }
}
