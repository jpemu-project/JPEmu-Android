// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.net.Uri
import java.io.File

/** 利用者が選んだ BIOS を、コアが読む場所（アプリの中の system フォルダ）に写して持っておく。BIOS はアプリには入っていない */
object BiosStore {
    private fun file(ctx: Context, b: Bios) = File(ctx.filesDir, "system/${b.file}")

    fun has(ctx: Context, b: Bios): Boolean = file(ctx, b).length() == b.size.toLong()

    /** 選んだファイルを写す。大きさが違えば（別のファイルなので）写さずに false */
    fun import(ctx: Context, uri: Uri, b: Bios): Boolean {
        return try {
            // 大きなファイルを選んでも、要る分より1バイト多いところまでしか読まない
            val buf = ByteArray(b.size + 1)
            var n = 0
            val s = ctx.contentResolver.openInputStream(uri) ?: return false
            s.use {
                while (n < buf.size) {
                    val r = it.read(buf, n, buf.size - n)
                    if (r <= 0) break
                    n += r
                }
            }
            if (n != b.size) return false
            file(ctx, b).apply { parentFile?.mkdirs() }.writeBytes(buf.copyOf(n))
            true
        } catch (_: Exception) {
            false
        }
    }
}
