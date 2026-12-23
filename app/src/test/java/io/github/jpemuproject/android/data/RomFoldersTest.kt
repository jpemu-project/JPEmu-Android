package io.github.jpemuproject.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 選んだフォルダの中で、ほかの機種のフォルダを読まないこと */
class RomFoldersTest {
    private fun sys(id: String) = Systems.all.first { it.id == id }
    private fun read(id: String, root: String?, vararg dirs: String) = RomFolders.toRead(sys(id), root, dirs.toList())

    @Test fun parentFolder() {
        assertEquals(setOf("snes"), read("snes", "rom", "gb", "snes"))
        assertEquals(setOf("gb"), read("gb", "rom", "gb", "snes", "msx"))
        assertEquals(setOf("gbc"), read("gbc", "rom", "gb", "gbc"))
        assertEquals(setOf("スーパーファミコン"), read("snes", "ROM", "ゲームボーイ", "スーパーファミコン"))
        assertEquals(setOf("Super Famicom"), read("snes", "", "Game Boy", "Super Famicom"))
    }

    @Test fun ownFolder() {
        // 自分の機種のフォルダを選んだときは、分類のためのサブフォルダも読む
        assertEquals(setOf("アクション", "RPG", "sfc"), read("snes", "snes", "アクション", "RPG", "sfc", "gb"))
        assertEquals(setOf("gb", "A"), read("gbc", "gbc", "gb", "A"))
    }

    @Test fun unknownFolder() {
        assertEquals(setOf("A", "B"), read("snes", "games", "A", "B"))
        assertEquals(setOf("A"), read("snes", "games", "A", "gb", "nes"))
        assertEquals(setOf("disc1"), read("psx", null, "disc1", "ps2"))
    }

    /** PC の ROM フォルダと同じ並びで、どの機種も自分のフォルダだけを読む */
    @Test fun everySystem() {
        val pc = listOf("snes", "nes", "gba", "gb", "gbc", "gen", "nds", "pce", "fds", "n64", "gg", "ws", "wsc", "sms", "ngpc", "sg1000", "vb", "32x", "ngp", "64dd", "pcesg")
        val got = Systems.all.associate { s -> s.id to RomFolders.toRead(s, "3-01_Rom", pc) }
        val one = got.filterValues { it.size == 1 }
        println(got)
        assertEquals(pc.toSet(), one.values.flatten().toSet())
    }
}
