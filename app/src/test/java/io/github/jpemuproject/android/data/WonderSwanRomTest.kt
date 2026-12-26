// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class WonderSwanRomTest {
    private fun tall(size: Int, first: Int, flags: Int): Boolean {
        val f = File.createTempFile("wonderswan", ".ws")
        try {
            val b = ByteArray(size)
            if (size >= 16) { b[size - 16] = first.toByte(); b[size - 4] = flags.toByte() }
            f.writeBytes(b)
            return WonderSwanRom.isTall(f)
        } finally { f.delete() }
    }

    @Test fun readsTheMark() {
        assertEquals(true, tall(1024, 0xEA, 0x05))
        assertEquals(false, tall(1024, 0xEA, 0x04))
        assertEquals("ワンダースワンのソフトではない", false, tall(1024, 0x00, 0x05))
        assertEquals("短すぎる", false, tall(8, 0xEA, 0x05))
        assertEquals("ファイルが無い", false, WonderSwanRom.isTall(File("none.ws")))
    }

    @Test fun modes() {
        for (id in listOf("ws", "wsc")) {
            val s = Systems.byId(id)!!
            assertEquals(listOf("landscape", "portrait"), s.screens.map { it.options["wswan_rotate_display"] })
            assertEquals(true, s.turns)
        }
        assertEquals("DS は、機種ごとに覚える", false, Systems.byId("nds")!!.turns)
    }
}
