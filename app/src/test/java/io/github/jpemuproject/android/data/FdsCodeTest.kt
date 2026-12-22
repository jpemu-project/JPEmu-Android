// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** ディスクシステムのゲームを、書き変わる中身（CRC）ではなく、先頭の記号で見分けられること */
class FdsCodeTest {
    private val disk = byteArrayOf(1) + "*NINTENDO-HVC*".toByteArray() + byteArrayOf(1) + "ZEL ".toByteArray() + ByteArray(200)
    private val header = "FDS".toByteArray() + byteArrayOf(0x1A, 2) + ByteArray(11)

    @Test
    fun sameCodeWithAndWithoutHeaderAndAfterSaving() {
        val code = FdsCode.of("ZEL")
        assertNotNull(code)
        assertEquals(code, RomScanner.crc(disk.inputStream()).second)
        assertEquals(code, RomScanner.crc((header + disk).inputStream()).second)
        assertEquals(code, RomScanner.crc(disk.copyOf().also { it[150] = 9 }.inputStream()).second)
    }

    @Test
    fun otherFilesHaveNoCode() {
        assertNull(RomScanner.crc(ByteArray(300) { 1 }.inputStream()).second)
        assertNull(RomScanner.crc(ByteArray(5).inputStream()).second)
    }

    @Test
    fun datGivesNameByCode() {
        val dat = "game (\n\tname \"Zelda no Densetsu (Japan)\"\n\trom ( name \"a.fds\" size 1 crc 0000ABCD md5 0 sha1 0 serial \"ZEL\" )\n)\n"
        val map = HashMap<Long, String>()
        Thumbnails.parseDat(dat, map, true)
        assertEquals("Zelda no Densetsu (Japan)", map[FdsCode.of("ZEL")])
        assertEquals("Zelda no Densetsu (Japan)", map[0xABCDL])
        map.clear()
        Thumbnails.parseDat(dat, map, false)
        assertEquals(1, map.size)
    }
}
