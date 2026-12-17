// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.os.Build
import io.github.jpemuproject.android.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * アプリが落ちたときや起動できなかったときの記録。設定の画面で見て、写して送ってもらえるようにする。
 * 個人の情報は書かない（端末の機種・Android の版・アプリの版・エラーの中身だけ）。
 */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last-error.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val sw = StringWriter()
            e.printStackTrace(PrintWriter(sw))
            write(app, "crash in ${t.name}\n$sw")
            previous?.uncaughtException(t, e)
        }
    }

    fun write(ctx: Context, text: String) {
        try {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            file(ctx).writeText("$time\nJPEmu ${BuildConfig.VERSION_NAME} / Android ${Build.VERSION.RELEASE} / ${Build.MANUFACTURER} ${Build.MODEL}\n$text\n")
        } catch (_: Exception) {
        }
    }

    // 遊んでいる途中でコア（C/C++）が落ちると上の仕組みでは記録できないので、
    // 遊び始めに印を置き、正しく終わったら消す。次の起動で印が残っていたら、アプリの記録（logcat）を残す
    private fun marker(ctx: Context) = File(ctx.filesDir, "playing.txt")

    fun markPlaying(ctx: Context, info: String) {
        try { marker(ctx).writeText(info) } catch (_: Exception) {}
    }

    fun clearPlaying(ctx: Context) {
        marker(ctx).delete()
    }

    fun checkUnexpectedEnd(ctx: Context) {
        val m = marker(ctx)
        if (!m.exists()) return
        val info = m.readText()
        m.delete()
        val log = try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-v", "time"))
            p.inputStream.bufferedReader().readLines()
                .filter { it.contains("JPEmu") || it.contains("AndroidRuntime") || it.contains("libc") || it.contains("DEBUG") }
                .takeLast(120).joinToString("\n")
        } catch (e: Exception) {
            e.toString()
        }
        write(ctx, "stopped while playing ($info)\n$log")
    }

    fun read(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()

    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
