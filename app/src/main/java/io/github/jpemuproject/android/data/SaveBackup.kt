// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 使わなかったほうのセーブや、上書きする前のセーブを、アプリの中に残しておく（新しい20回分） */
class SaveBackup(private val dir: File) {
    private val stamp by lazy { SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date()) }

    fun keep(path: String, from: InputStream) = from.use { i ->
        var to = File(dir, "$stamp/$path")
        var n = 2
        while (to.exists()) to = File(dir, "$stamp/$path~${n++}")
        to.parentFile?.mkdirs()
        to.outputStream().use { i.copyTo(it, 1 shl 16) }
        dir.listFiles().orEmpty().sortedByDescending { it.name }.drop(20).forEach { it.deleteRecursively() }
    }
}

/** a の中身が、b の先頭と同じか（b を途中まで書いたもの、または b と同じもの） */
internal fun isStartOf(a: InputStream, b: InputStream): Boolean = a.buffered().use { x -> b.buffered().use { y ->
    while (true) {
        val c = x.read()
        if (c < 0) return@use true
        if (c != y.read()) return@use false
    }
    @Suppress("UNREACHABLE_CODE") true
} }
