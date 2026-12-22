// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** ディスクシステムのゲームや CD のゲームを、CRC ではなく記号で見分けられること */
class GameCodeTest {
    private val disk = byteArrayOf(1) + "*NINTENDO-HVC*".toByteArray() + byteArrayOf(1) + "ZEL ".toByteArray() + ByteArray(200)
    private val header = "FDS".toByteArray() + byteArrayOf(0x1A, 2) + ByteArray(11)

    @Test
    fun sameCodeWithAndWithoutHeaderAndAfterSaving() {
        val code = GameCode.of("ZEL")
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
        Thumbnails.parseDat(dat, map, Systems.byId("fds")!!)
        assertEquals("Zelda no Densetsu (Japan)", map[GameCode.of("ZEL")])
        assertEquals("Zelda no Densetsu (Japan)", map[0xABCDL])
        map.clear()
        Thumbnails.parseDat(dat, map, Systems.byId("nes")!!)
        assertEquals(1, map.size)
    }

    @Test
    fun codesOfDiscs() {
        fun at(size: Int, vararg p: Pair<Int, String>) = ByteArray(size).also { b -> p.forEach { (o, s) -> s.toByteArray().copyInto(b, o) } }
        assertEquals(GameCode.of("SLPS-01234"), GameCode.find("psx", at(9000, 5000 to "BOOT = cdrom:\\SLPS_012.34;1")))
        assertEquals(GameCode.of("SLPM-65002"), GameCode.find("ps2", at(9000, 5000 to "BOOT2 = cdrom0:\\SLPM_650.02;1")))
        assertEquals(GameCode.of("ULJM-05500"), GameCode.find("psp", at(9000, 5000 to "ULJM-05500|0123456789ABCDEF|0001")))
        assertEquals(GameCode.of("T-18003G"), GameCode.find("sat", at(9000, 16 to "SEGA SEGASATURN SEGA TP T-180   T-18003G  V1.000")))
        assertEquals(GameCode.of("HDR-0080"), GameCode.find("dc", at(9000, 16 to "SEGA SEGAKATANA ", 0x50 to "HDR-0080  V1.001")))
        assertEquals(GameCode.fromDat("gc", "DL-DOL-GW7D-NOE"), listOf(GameCode.find("gc", at(100, 0 to "GW7D69"))))
        assertEquals(GameCode.fromDat("psx", "SLPM-65003-1"), listOf(GameCode.of("SLPM-65003")))
        assertNull(GameCode.find("psx", ByteArray(100)))
    }

    @Test
    fun sheets() {
        val cue = "FILE \"ゲーム (Track 1).bin\" BINARY\n  TRACK 01 MODE2/2352\n    INDEX 01 00:00:00\nFILE \"ゲーム (Track 2).bin\" BINARY"
        assertEquals(listOf("ゲーム (Track 1).bin", "ゲーム (Track 2).bin"), DiscFiles.namesIn("a.cue", cue))
        assertEquals("FILE \"x.bin\" BINARY", DiscFiles.rename("a.cue", cue) { "x.bin" }.lines()[0])
        assertEquals(listOf("track01.bin", "track 02.raw"), DiscFiles.namesIn("a.gdi", "2\n1 0 4 2352 track01.bin 0\n2 756 0 2352 \"track 02.raw\" 0"))
        assertEquals(cue, DiscFiles.decode(cue.toByteArray(RomScanner.ZIP_NAMES)))
    }

    @Test
    fun discSets() {
        val all = listOf("FF7 (Disc 2).chd", "FF7 (Disc 1).chd", "FF8 (Disc 1).chd", "Discworld.chd")
        assertEquals(listOf("FF7 (Disc 1).chd", "FF7 (Disc 2).chd"), DiscFiles.sameSet("FF7 (Disc 2).chd", all))
        assertEquals(emptyList<String>(), DiscFiles.sameSet("FF8 (Disc 1).chd", all))
        assertEquals(emptyList<String>(), DiscFiles.sameSet("Discworld.chd", all))
    }
}
