// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 使わなかったほうのセーブや、上書きする前のセーブを、アプリの中に残しておく（新しい20回分） */
class SaveBackup(private val dir: File) {
    /** 残すファイル。time は、そのセーブの更新日時（分からなければ 0） */
    class Old(val path: String, val time: Long, val open: () -> InputStream)

    /** まとめて残す（いっしょに戻せるように、1つの日時のフォルダに入れる） */
    fun keep(files: List<Old>) {
        if (files.isEmpty()) return
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date())
        var to = File(dir, stamp)
        var n = 2
        while (to.exists()) to = File(dir, "$stamp-${n++}")
        try {
            for (f in files) {
                val t = File(to, f.path)
                t.parentFile?.mkdirs()
                f.open().use { i -> t.outputStream().use { i.copyTo(it, 1 shl 16) } }
                if (f.time > 0) t.setLastModified(f.time)
            }
        } catch (e: Exception) { to.deleteRecursively(); throw e }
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

internal fun crcOf(i: InputStream): Long = i.use {
    val c = java.util.zip.CRC32()
    val buf = ByteArray(1 shl 16)
    while (true) { val n = it.read(buf); if (n <= 0) break; c.update(buf, 0, n) }
    c.value
}
