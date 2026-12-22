// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer

/** チートコード1つ。code は1行に1つのコード（何行でもよい） */
data class Cheat(val enabled: Boolean, val name: String, val code: String)

/** ゲームごとのチートコード（アプリの中に保存する。コード集は入っていない） */
class CheatStore(ctx: Context, sysId: String, base: String) {
    private val file = File(ctx.filesDir, "cheats/$sysId/$base.json")

    var list: List<Cheat> = read()
        private set

    private fun read(): List<Cheat> = try {
        if (!file.exists()) emptyList()
        else JSONArray(file.readText()).let { a ->
            List(a.length()) { i -> a.getJSONObject(i).let { Cheat(it.optBoolean("enabled"), it.optString("name"), it.optString("code")) } }
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** 保存する。書き込めなくても、今回遊んでいる間は使える */
    fun save(cheats: List<Cheat>) {
        list = cheats
        try {
            if (cheats.isEmpty()) {
                file.delete()
            } else {
                file.parentFile?.mkdirs()
                val a = JSONArray()
                cheats.forEach { a.put(JSONObject().put("enabled", it.enabled).put("name", it.name).put("code", it.code)) }
                file.writeText(a.toString())
            }
        } catch (_: Exception) {
        }
    }
}

/**
 * チートコードに対応しているコアと、使える形式・書き方の例（Windows 版の CheatSupport と同じ内容）。
 * 載せていないコアのうち、Beetle NeoPop・Beetle VB・Flycast・Play!・Citra は、チートの仕組みが空（何もしない）。
 * Dolphin はゲームごとの設定ファイルに書いたコードしか使えないので、まだ対応していない。
 */
object CheatSupport {
    class Info(val formats: List<String>, val example: String)

    private const val GG = "Game Genie"
    private const val PAR = "Pro Action Replay"
    private const val GS = "GameShark"

    /** null なら非対応。formats のほかに、アドレスと値（Raw）も使える */
    fun formats(core: String): Info? = when (core) {
        "fceumm" -> Info(listOf(GG, PAR), "SXIOPO / 0075FF09 / 0075:09")
        "snes9x" -> Info(listOf(GG, PAR, "GoldFinger"), "C2AB-6DA4 / 7E0DBE05")
        "gambatte" -> Info(listOf(GG, GS), "00A-17B-C49 / 01FFC2D0")
        "mgba" -> Info(listOf(GS, "Action Replay", "CodeBreaker"), "XXXXXXXX YYYYYYYY / XXXXXXXX YYYY")
        "genesis_plus_gx", "picodrive" -> Info(listOf(GG, PAR), "AJBT-AA4L / FFF4A3:0063")
        "mupen64plus_next_gles3", "parallel_n64" -> Info(listOf(GS), "8009C6E4 03E7")
        "melondsds" -> Info(listOf("Action Replay"), "XXXXXXXX YYYYYYYY")
        "pcsx_rearmed" -> Info(listOf(GS, PAR), "8009C6E4 03E7")
        "ppsspp" -> Info(listOf("CWCheat"), "_L 0x2089F4C8 0x000003E7")
        "yabasanshiro" -> Info(listOf("Action Replay"), "1606B2E2 0063")
        "mednafen_pce_fast", "mednafen_supergrafx" -> Info(emptyList(), "1F0045:09")
        "mednafen_wswan" -> Info(emptyList(), "0A3C0:09")
        else -> null
    }

    /** 入力欄の文字を、1行に1つのコードの並びにする（空行・余分な空白を除き、全角の英数字は半角に直す） */
    fun lines(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }

    /** コアに渡す形。1つのチートの行を "+" でつなぐ（libretro の決まり）。読めないコアには1行ずつ渡す */
    fun forCore(core: String, code: String): List<String> =
        if (core == "yabasanshiro") lines(code) else listOf(lines(code).joinToString("+"))
}
