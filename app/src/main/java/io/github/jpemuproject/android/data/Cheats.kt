// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale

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
 * Beetle PCE Fast は、Android 用の物だけチートを切って作られている（USE_CHEATS が付いていない）。
 * Dolphin はゲームごとの設定ファイルに書いたコードしか使えないので、まだ対応していない。
 */
object CheatSupport {
    class Info(val formats: List<String>, val example: String)

    private const val GG = "Game Genie"
    private const val PAR = "Pro Action Replay"
    private const val GS = "GameShark"

    /** メガドライブと 32X は、同じコアを使うマスターシステムなどとコードの形が違う */
    private fun isMega(sysId: String) = sysId == "md" || sysId == "s32x"

    /** null なら非対応。formats のほかに、アドレスと値（Raw）も使える */
    fun formats(core: String, sysId: String): Info? = when (core) {
        "fceumm" -> Info(listOf(GG, PAR), "SXIOPO / 0075FF09 / 0075:09")
        "snes9x" -> Info(listOf(GG, PAR), "C2AB-6DA4 / 7E0DBE05")
        "gambatte" -> Info(listOf(GG, GS), "00A-17B-C49 / 01FFC2D0")
        "mgba" -> Info(listOf(GS, "Action Replay", "CodeBreaker"), "XXXXXXXX YYYYYYYY / XXXXXXXX YYYY")
        "genesis_plus_gx", "picodrive" -> Info(listOf(GG, PAR), if (isMega(sysId)) "AJBT-AA4L / FFF4A3:0063" else "3A1-0BF-E66 / 00C0-DE05 / C0DE:05")
        "mupen64plus_next_gles3", "parallel_n64" -> Info(listOf(GS), "8009C6E4 03E7")
        "melondsds" -> Info(listOf("Action Replay"), "XXXXXXXX YYYYYYYY")
        "pcsx_rearmed" -> Info(listOf(GS, PAR), "8009C6E4 03E7")
        "ppsspp" -> Info(listOf("CWCheat"), "_L 0x2089F4C8 0x000003E7")
        "yabasanshiro" -> Info(listOf("Action Replay"), "1606B2E2 0063")
        "mednafen_supergrafx" -> Info(emptyList(), "1F0045:09")
        "mednafen_wswan" -> Info(emptyList(), "0A3C0:09")
        else -> null
    }

    /** 入力欄の文字を、1行に1つのコードの並びにする（空行・余分な空白を除き、全角の英数字は半角に直す） */
    fun lines(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }

    /** 1つのチートを読んだ結果。codes はコアが読める形に直したコード、bad は読めなかった行（入力のまま） */
    class Parsed(val codes: List<String>, val bad: List<String>)

    /** コードの形1つと、それをコアが読める形に直す方法 */
    private class Form(pattern: String, val out: (List<String>) -> String) {
        // 後ろに文字が続く物（7E2351FFXX など）は、読み違えないように外す
        val regex = Regex("(?:$pattern)(?![0-9A-Z:=?/-])")
    }

    private val asIs: (List<String>) -> String = { it[0] }
    private fun glue(sep: String): (List<String>) -> String = { it[1] + sep + it[2] }

    private const val H = "[0-9A-F]"
    private const val MD_GG = "[A-HJ-NPR-TV-Z0-9]"

    private val mega = listOf(
        Form("$MD_GG{4}-$MD_GG{4}", asIs),
        Form("($H{6})[: ]?($H{4})", glue(":")),
        // 値が2桁だとコアが読み違える。メモリーの番地だけ、4桁に直す
        Form("(FF$H{4})[: ]?($H{2})", glue(":00")),
    )
    private val master = listOf(
        Form("$H{3}-$H{3}(?:-$H{3})?", asIs),
        Form("$H{4}-$H{4}", asIs),
        Form("($H{4})[: ]($H{2})", glue(":")),
        Form("$H{6}:$H{2}", asIs),
        Form("(00$H{2})($H{2}) ?($H{2})") { it[1] + "-" + it[2] + it[3] },
    )
    private val gameShark = listOf(Form("($H{8})[: ]?($H{4})", glue(" ")))

    /** コアのソースの retro_cheat_set が受け付ける形。空白で区切った書き方も、ここで直す */
    private fun forms(core: String, sysId: String): List<Form> = when (core) {
        "fceumm" -> listOf(
            Form("[APZLGITYEOXUKSVN]{8}|[APZLGITYEOXUKSVN]{6}", asIs),
            Form("$H{4}\\?$H{2}:$H{2}", asIs),
            Form("($H{4})[: ]($H{2})", glue(":")),
            Form("($H{6}) ?($H{2})", glue("")),
        )
        "snes9x" -> listOf(
            Form("$H{4}-$H{4}", asIs),
            Form("($H{6})[: ]?($H{2})", glue("")),
            Form("$H{1,6}=$H{1,2}\\?$H{1,2}|$H{1,6}/$H{1,2}/$H{1,2}|$H{1,6}[:=/]$H{1,2}", asIs),
        )
        "gambatte" -> listOf(
            Form("$H{3}-$H{3}(?:-$H{3})?", asIs),
            // コアは種類 01 だけを使う
            Form("01 ?($H{2}) ?($H{2}) ?($H{2})") { "01" + it[1] + it[2] + it[3] },
            Form("($H{2})($H{2})[: ]($H{2})") { "01" + it[3] + it[2] + it[1] },
        )
        "mgba" -> listOf(Form("($H{8}) ?($H{8}|$H{4})", glue(" ")), Form("$H{8}:(?:$H{8}|$H{4})", asIs))
        "genesis_plus_gx", "picodrive" -> if (isMega(sysId)) mega else master
        "mupen64plus_next_gles3", "parallel_n64" -> gameShark
        "melondsds" -> listOf(Form("($H{8}) ?($H{8})", glue(" ")))
        "pcsx_rearmed" -> listOf(Form("($H{8})[: ]?($H{8}|$H{4})", glue(" ")))
        "ppsspp" -> listOf(Form("(?:_L ?)?(?:0X)?($H{8}) (?:0X)?($H{1,8})") { "_L 0x" + it[1] + " 0x" + it[2] })
        // コアは、種類が 1・3・D のコードだけを使う
        "yabasanshiro" -> listOf(Form("([13D]$H{7})[: ]?($H{4})", glue(" ")))
        "mednafen_supergrafx" -> listOf(Form("($H{6})[: ]?($H{2})", glue(":")))
        "mednafen_wswan" -> listOf(Form("($H{1,5})[: ]($H{2})", glue(":")))
        else -> emptyList()
    }

    private val separators = Regex("^[\\s+,;]+")
    private val looksLikeCode = Regex("^$H{4}")
    private val colon = Regex(" ?: ?")          // 「7E3EA2 : 9F」のように、両側に空白がある書き方
    private val cwTitle = Regex("^_[SGC]")
    private val dashes = Regex("[\u2010-\u2015\u2212]")

    /** 1つのチートを読む。コードの後ろの注釈（※ など）は落とす */
    fun parse(core: String, sysId: String, code: String): Parsed {
        val forms = forms(core, sysId)
        val codes = mutableListOf<String>()
        val bad = mutableListOf<String>()
        for (line in lines(code)) {
            var rest = line.replace(dashes, "-").replace(colon, ":").uppercase(Locale.ROOT)
            // CWCheat の題名の行は、コードではないので読み飛ばす
            if (core == "ppsspp" && cwTitle.containsMatchIn(rest)) continue
            val found = mutableListOf<String>()
            while (rest.isNotEmpty()) {
                val hit = forms.firstNotNullOfOrNull { f -> f.regex.matchAt(rest, 0)?.let { it to f.out(it.groupValues) } } ?: break
                found += hit.second
                rest = rest.substring(hit.first.value.length).replace(separators, "")
            }
            // 1行に並べたコードの途中から読めないときも、半分だけ効かせない
            if (found.isEmpty() || looksLikeCode.containsMatchIn(rest)) bad += line else codes += found
        }
        return Parsed(codes, bad)
    }

    /**
     * コアに渡す形。前の行が次の行の条件になる形式は、"+" でつないで1つにする（libretro の決まり）。
     * ほかは1つずつ渡す（256文字までしか入らないコアがあり、長いとあふれる。読めない物が混ざると残りを捨てるコアもある）。
     */
    fun forCore(core: String, sysId: String, code: String): List<String> {
        val codes = parse(core, sysId, code).codes
        return when (core) {
            // 1つに128行までしか入らない
            "mupen64plus_next_gles3", "parallel_n64" -> codes.chunked(120).map { it.joinToString("+") }
            "mgba", "melondsds", "pcsx_rearmed", "ppsspp" -> if (codes.isEmpty()) emptyList() else listOf(codes.joinToString("+"))
            else -> codes
        }
    }

    /** ON のチート全部をコアに渡す形。applied は効くチートの数、bad は読めなかった行の数、over は入りきらなかったコードの数 */
    class All(val codes: List<String>, val applied: Int, val bad: Int, val over: Int)

    /** Genesis Plus GX は、合わせて150個までしか入らず、超えると落ちる */
    private fun limit(core: String) = if (core == "genesis_plus_gx") 149 else Int.MAX_VALUE

    fun allForCore(core: String, sysId: String, cheats: List<String>): All {
        val out = mutableListOf<String>()
        var applied = 0
        var bad = 0
        var over = 0
        for (c in cheats) {
            bad += parse(core, sysId, c).bad.size
            val codes = forCore(core, sysId, c)
            if (codes.isEmpty()) continue
            // 1つのチートの途中で切らず、まるごと外す
            if (out.size + codes.size > limit(core)) { over += codes.size; continue }
            out += codes
            applied++
        }
        return All(out, applied, bad, over)
    }
}
