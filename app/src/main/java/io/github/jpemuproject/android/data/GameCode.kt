// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.util.zip.CRC32

/**
 * ゲームの記号（製品番号など）。CRC で見分けにくい機種の、パッケージ画像を探すのに使う。
 * ・ディスクシステム：遊ぶと中身が書き変わるので、CRC が合わない
 * ・DS や CD など：大きいので、全部を読んで CRC を計算すると時間がかかる
 * CRC（32ビット）と同じ表に入れられるように、上に印のビットを立てた数にする。
 */
object GameCode {
    private const val CODE = 1L shl 32
    private const val NAME = 2L shl 32

    private fun crc(s: String) = CRC32().apply { update(s.toByteArray()) }.value

    fun of(code: String): Long = CODE or crc(code)

    /** ゲームの名前から作る数（大文字・小文字、空白・記号は区別しない） */
    fun ofName(name: String): Long = NAME or crc(Systems.normalize(name))

    private val FDS = "*NINTENDO-HVC*"
    private val SONY = Regex("""cdrom0?:\\{0,2}(?:[\w.]+\\)?([A-Z]{4})[_-](\d{3})\.?(\d{2})""", RegexOption.IGNORE_CASE)
    private val PSP = Regex("""(U[LC][A-Z]{2}|NP[A-Z]{2})-?(\d{5})""")
    private val SONY_DAT = Regex("""([A-Z]{4})-?(\d{5})""")
    private val NINTENDO_DAT = Regex("""(?:DOL|RVL)-([A-Z0-9]{4})""")

    /** ファイルの先頭から、その機種のゲームの記号を探す。見つからなければ null */
    fun find(sysId: String, head: ByteArray): Long? {
        // 1バイトを1文字として扱う
        fun text(from: Int, len: Int) = if (from < 0 || head.size < from + len) null else String(head, from, len, Charsets.ISO_8859_1)
        fun indexOf(mark: String, limit: Int): Int = String(head, 0, minOf(limit, head.size), Charsets.ISO_8859_1).indexOf(mark)
        val code: String? = when (sysId) {
            // ヘッダー（16バイト）はあってもなくてもよい
            "fds" -> listOf(0, 16).firstOrNull { text(it + 1, FDS.length) == FDS }?.let { text(it + 16, 3) }
            "nds" -> text(0x0C, 4)?.takeIf { c -> c.all { it in 'A'..'Z' || it in '0'..'9' } }
            "psx", "ps2" -> SONY.find(String(head, Charsets.ISO_8859_1))?.let { "${it.groupValues[1].uppercase()}-${it.groupValues[2]}${it.groupValues[3]}" }
            "psp" -> PSP.find(String(head, Charsets.ISO_8859_1))?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }
            "sat" -> indexOf("SEGA SEGASATURN ", 4096).takeIf { it >= 0 }?.let { text(it + 0x20, 10)?.trim() }
            "dc" -> indexOf("SEGA SEGAKATANA ", head.size).takeIf { it >= 0 }?.let { text(it + 0x40, 10)?.trim() }
            // RVZ・WIA は、先頭の 0x58 からディスクのヘッダーが入っている
            "gc", "wii" -> (if (text(0, 3) == "RVZ" || text(0, 3) == "WIA") text(0x58, 4) else text(0, 4))
                ?.takeIf { c -> c.all { it in 'A'..'Z' || it in '0'..'9' } }
            "3ds" -> text(0x4150, 10)?.takeIf { it.startsWith("CTR-") }
            else -> null
        }
        return code?.ifBlank { null }?.let(::of)
    }

    /** DAT に書かれた製品番号（serial）から作る。1つのゲームにいくつか書かれていることがある */
    fun fromDat(sysId: String, serial: String): List<Long> = when (sysId) {
        "psx", "ps2", "psp" -> SONY_DAT.findAll(serial).map { of("${it.groupValues[1]}-${it.groupValues[2]}") }.toList()
        "gc", "wii" -> NINTENDO_DAT.findAll(serial).map { of(it.groupValues[1]) }.toList()
        else -> serial.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map(::of)
    }
}
