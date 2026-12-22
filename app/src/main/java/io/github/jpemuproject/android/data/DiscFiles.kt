// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** CD などのゲームの「目次」のファイル（.cue・.gdi・.ccd・.m3u）を読む */
object DiscFiles {
    private val CUE = Regex("""^(\s*FILE\s+)(?:"([^"]+)"|(\S+))(\s+\S+\s*)$""", RegexOption.IGNORE_CASE)
    private val GDI = Regex("""^(\s*\d+\s+\d+\s+\d+\s+\d+\s+)(?:"([^"]+)"|(\S+))(\s+-?\d+\s*)$""")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    /** ほかのファイルと組になっているか */
    fun isSheet(name: String) = ext(name) in setOf("cue", "gdi", "ccd")

    /** 日本で作られたものは Shift_JIS のことがある */
    fun decode(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
    } catch (_: Exception) {
        String(b, RomScanner.ZIP_NAMES)
    }.removePrefix("\uFEFF")

    private fun pattern(sheet: String) = if (ext(sheet) == "gdi") GDI else CUE
    private fun nameOf(m: MatchResult) = m.groupValues[2].ifEmpty { m.groupValues[3] }

    /** 目次に書いてあるファイルの名前（フォルダの部分は除く） */
    fun namesIn(sheet: String, text: String): List<String> =
        if (ext(sheet) == "ccd") sheet.substringBeforeLast('.').let { listOf("$it.img", "$it.sub") }
        else text.lines().mapNotNull { pattern(sheet).find(it)?.let(::nameOf) }.map { it.substringAfterLast('/').substringAfterLast('\\') }.distinct()

    /** 目次の中のファイルの名前を書き換える（日本語の名前を読めないコアのため） */
    fun rename(sheet: String, text: String, to: (String) -> String): String = if (ext(sheet) == "ccd") text else text.lines().joinToString("\n") { line ->
        val m = pattern(sheet).find(line) ?: return@joinToString line
        "${m.groupValues[1]}\"${to(nameOf(m).substringAfterLast('/').substringAfterLast('\\'))}\"${m.groupValues[4]}"
    }

    /** 目次に書いてあるファイルの、写すときの名前（番号だけの名前） */
    fun shortNames(sheet: String, text: String): (String) -> String {
        val names = namesIn(sheet, text)
        return { n -> if (ext(sheet) == "ccd") "game.${ext(n)}" else "track%02d.%s".format(java.util.Locale.ROOT, names.indexOfFirst { it.equals(n, ignoreCase = true) } + 1, ext(n)) }
    }

    /** ディスクの一覧（.m3u）に書いてある名前 */
    fun m3u(text: String): List<String> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.substringAfterLast('/').substringAfterLast('\\') }

    private val NUMBER = Regex("""(disc|disk|cd|ディスク)([\s_-]*)([0-9０-９]+|[A-D](?![A-Za-z]))""", RegexOption.IGNORE_CASE)

    /** 「(Disc 1)」「ディスク2」などの番号を除いた名前。番号がなければ null */
    fun withoutNumber(name: String): String? = if (NUMBER.containsMatchIn(name)) NUMBER.replaceFirst(name, "$1#").lowercase() else null

    /** 何枚組かのゲームの、同じ組のディスクを順に並べる（番号以外が同じ名前のもの）。1枚だけなら空 */
    fun sameSet(name: String, all: List<String>): List<String> {
        val key = withoutNumber(name) ?: return emptyList()
        return all.filter { withoutNumber(it) == key }.sortedBy { it.lowercase() }.let { if (it.size >= 2) it else emptyList() }
    }
}
