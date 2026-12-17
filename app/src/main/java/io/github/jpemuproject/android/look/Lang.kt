// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.look

import android.content.Context
import android.content.res.Configuration
import io.github.jpemuproject.android.data.Prefs
import java.util.Locale

/**
 * 表示する言語（Windows 版と同じ16言語）。
 * 選んでいなければ端末の言語に合わせ、対応していない言語のときは英語（res/values）で出る。
 */
object Lang {
    /** 言語の印と、その言語での名前。並び順は Windows 版と同じ */
    val all = listOf(
        "ja" to "日本語", "en" to "English", "zh-Hans" to "简体中文", "zh-Hant" to "繁體中文", "ko" to "한국어",
        "fr" to "Français", "it" to "Italiano", "es" to "Español", "pt" to "Português", "ru" to "Русский",
        "de" to "Deutsch", "pl" to "Polski", "tr" to "Türkçe", "id" to "Bahasa Indonesia", "vi" to "Tiếng Việt", "th" to "ไทย",
    )

    fun nameOf(tag: String?): String? = all.firstOrNull { it.first == tag }?.second

    /** 選んだ言語の文言が出るようにする（Activity の attachBaseContext で使う） */
    fun wrap(base: Context): Context {
        val tag = Prefs(base).language ?: return base
        return base.createConfigurationContext(Configuration().apply { setLocale(Locale.forLanguageTag(tag)) })
    }
}
