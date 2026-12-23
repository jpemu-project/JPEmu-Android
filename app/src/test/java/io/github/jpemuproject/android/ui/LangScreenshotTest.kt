// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.ui

import android.net.Uri
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import io.github.jpemuproject.android.data.Game
import io.github.jpemuproject.android.data.DocFile
import io.github.jpemuproject.android.data.SystemFolder
import io.github.jpemuproject.android.data.Systems
import io.github.jpemuproject.android.look.Skins
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** 言語ごとの画面写真（文字がはみ出さないかを見る） */
@RunWith(Parameterized::class)
class LangScreenshotTest(private val tag: String) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun langs() = listOf("en", "b+zh+Hans", "b+zh+Hant", "ko", "fr", "it", "es", "pt", "ru", "de", "pl", "tr", "in", "vi", "th")
    }

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5.copy(locale = tag), theme = "android:Theme.Material.Light.NoActionBar")

    @Test
    fun screens() {
        Win.skin = Skins.light
        val folders = listOf("nes", "snes", "md", "pce").map { SystemFolder(Systems.byId(it)!!, Uri.parse("content://x/tree/primary%3A$it")) }
        paparazzi.snapshot("home") { JPEmuTheme { HomeContent("0.3.0", folders, { 1053 }, {}, {}, {}, {}, {}) } }
        paparazzi.snapshot("first") { JPEmuTheme { HomeContent(null, emptyList(), { null }, {}, {}, {}, {}, {}) } }
        val games = listOf("Super Mario Bros.zip", "Gradius.zip").mapIndexed { i, n -> Game(DocFile("doc$i", n, false, 40960, 0)) }
        for (art in listOf(false, true)) paparazzi.snapshot("games_$art") {
            JPEmuTheme { GamesContent(Systems.byId("snes")!!, games, false, false, "", {}, boxart = art, art = null, {}, {}, {}, {}, {}) }
        }
        paparazzi.snapshot("settings") {
            JPEmuTheme {
                SettingsContent(
                    skin = Win.skin, onSkin = {}, language = null, onLanguage = {}, saveFolder = "Saves", onPickSave = {}, onUseAppFolder = {},
                    boxart = true, onBoxart = {}, cores = emptyList(), onDeleteCore = {},
                    checkResult = null, onCheckUpdate = {}, onOpenSite = {}, onBack = {},
                )
            }
        }
    }
}
