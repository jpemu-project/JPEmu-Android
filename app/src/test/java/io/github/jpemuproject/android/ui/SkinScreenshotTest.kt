// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.ui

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
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** スキンごとの画面写真（機種の一覧・ゲームの一覧・設定・遊ぶ画面） */
@RunWith(Parameterized::class)
class SkinScreenshotTest(private val id: String) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun skins() = Skins.all.map { it.id }
    }

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja"), theme = "android:Theme.Material.Light.NoActionBar")

    private val folders = listOf("nes", "snes", "gb", "gba", "md", "pce", "gg").map { SystemFolder(Systems.byId(it)!!, Uri.parse("content://x/tree/primary%3A$it")) }
    private val games = listOf("10ヤードファイト", "1942", "グラディウス", "ゼビウス", "スーパーマリオブラザーズ", "ドラゴンクエスト", "ロックマン")
        .mapIndexed { i, n -> Game(DocFile("doc$i", "$n.zip", false, 40960, 0)) }

    @Test
    fun screens() {
        Win.skin = Skins.byId(id)
        paparazzi.snapshot("home") { JPEmuTheme { HomeContent(null, folders, { 100 }, {}, {}, {}, {}, {}) } }
        paparazzi.snapshot("games") { JPEmuTheme { GamesContent(Systems.byId("nes")!!, games, false, true, "", {}, boxart = false, art = { BoxArtFrame(null) }, {}, {}, {}, {}, {}) } }
        paparazzi.snapshot("settings") {
            JPEmuTheme {
                SettingsContent(
                    skin = Win.skin, onSkin = {}, language = null, onLanguage = {}, saveFolder = null, onPickSave = {}, onUseAppFolder = {},
                    boxart = true, onBoxart = {}, cores = listOf("fceumm"), onDeleteCore = {},
                    errorLog = null, onCopyLog = {}, onClearLog = {}, checkResult = null, onCheckUpdate = {}, onOpenSite = {}, onBack = {},
                )
            }
        }
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = "ja", orientation = ScreenOrientation.LANDSCAPE))
        val ctx = paparazzi.context
        paparazzi.snapshot(
            BezelLayout(ctx, BezelLayout.aspectOf("snes"), "メニュー", Win.skin).apply {
                screen = View(ctx).apply { setBackgroundColor(0xFF000000.toInt()) }
                controls = TouchControlsView(ctx, Systems.byId("snes")!!.pad, Win.skin, {}, {})
            },
            "play",
        )
    }
}
