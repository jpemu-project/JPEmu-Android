// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import io.github.jpemuproject.android.play.PadHub
import org.junit.Assert.assertEquals
import org.junit.Test

class PadHubTest {
    private fun PadHub.on(device: Int, key: String, half: Int = 0) = state(device, key, half)!!

    /** 置いてあるだけのコントローラーのスティックがぶれても、番号を取らない */
    @Test fun driftDoesNotTakeANumber() {
        val h = PadHub(2)
        assertEquals(null, h.state(1, "A", used = false))
        assertEquals(null, h.state(3, "C", used = false))
        assertEquals("手元の1台が1人目", 0, h.on(2, "B").port)
        assertEquals(null, h.state(1, "A", used = false))
        assertEquals("使い始めれば2人目", 1, h.on(1, "A").port)
        assertEquals("番号が付いたあとは、小さな動きも渡す", 1, h.state(1, "A", used = false)!!.port)
        assertEquals("Joy-Con も同じ", null, PadHub(2).state(1, "L", 1, used = false))
    }

    private val a = 1 shl Pad.A

    @Test fun firstPressedIsPlayerOne() {
        val h = PadHub(2)
        h.key(h.on(7, "B"), Pad.A, true)
        h.key(h.on(5, "A"), Pad.B, true)
        assertEquals(listOf(a, 1 shl Pad.B), listOf(h.buttons(0), h.buttons(1)))
        assertEquals("3台目には番号が無い", -1, h.on(9, "C").port)
    }

    @Test fun reconnectKeepsTheNumber() {
        val h = PadHub(2)
        h.on(1, "A"); h.on(2, "B")
        h.key(h.on(1, "A"), Pad.A, true)
        h.remove(1)
        assertEquals("押したまま切れても残らない", 0, h.buttons(0))
        assertEquals("残ったほうの番号は変わらない", 1, h.on(2, "B").port)
        assertEquals("つなぎ直すと、端末の番号が変わっても同じ", 0, h.on(8, "A").port)
        h.remove(2)
        assertEquals(1, h.on(9, "B").port)
    }

    /** 1台で遊ぶ人が持ち替えたとき */
    @Test fun replacingThePadKeepsPlayerOne() {
        val h = PadHub(4)
        assertEquals(0, h.on(1, "A").port)
        h.remove(1)
        assertEquals(0, h.on(2, "B").port)
        assertEquals("あとから戻ったほうが2人目", 1, h.on(3, "A").port)
    }

    @Test fun handheldsHaveOnePlayer() {
        val h = PadHub(1)
        h.key(h.on(1, "A"), Pad.A, true); h.key(h.on(2, "B"), Pad.B, true)
        assertEquals(a or (1 shl Pad.B), h.buttons(0))
        assertEquals(listOf(1, 1, 1, 1), listOf("gb", "nds", "ws", "psp").map { Systems.byId(it)!!.players })
    }

    @Test fun remotesAndJoyCons() {
        val h = PadHub(2)
        assertEquals("リモコンの十字キーは1人目", 0, h.on(1, "").port)
        assertEquals("そのあとのコントローラーも1人目", 0, h.on(2, "A").port)
        val j = PadHub(2)
        assertEquals(listOf(0, 0), listOf(j.on(1, "L", 1).port, j.on(2, "R", 2).port))
        assertEquals("もう1組は2人目", listOf(1, 1), listOf(j.on(3, "R2", 2).port, j.on(4, "L2", 1).port))
        j.remove(1)
        assertEquals(0, j.on(5, "L", 1).port)
    }

    @Test fun selectAndStartOpenTheMenu() {
        val h = PadHub(2)
        val s = h.on(1, "A")
        assertEquals(false, h.key(s, Pad.SELECT, true))
        assertEquals(1 shl Pad.SELECT, h.buttons(0))
        assertEquals(false, h.key(s, Pad.START, true))
        assertEquals("同時押しの間は、ゲームに送らない", 0, h.buttons(0))
        assertEquals(false, h.key(s, Pad.START, false))
        assertEquals("全部離したときに開く", true, h.key(s, Pad.SELECT, false))
        // A＋B＋SELECT＋START は、ゲームのリセットに使うことがある
        for (b in listOf(Pad.A, Pad.B, Pad.SELECT, Pad.START)) h.key(s, b, true)
        assertEquals(4, Integer.bitCount(h.buttons(0)))
        h.key(s, Pad.A, false); h.key(s, Pad.B, false)
        h.key(s, Pad.START, true, repeat = true)
        assertEquals(false, h.key(s, Pad.SELECT, false) || h.key(s, Pad.START, false))
    }

    @Test fun clearReleasesEverything() {
        val h = PadHub(2)
        val s = h.on(1, "A"); h.on(2, "B").axes = 1 shl Pad.LEFT
        s.axes = 1 shl Pad.UP; s.lx = 1f; h.key(s, Pad.A, true)
        h.clear()
        assertEquals(listOf(0, 0), listOf(h.buttons(0), h.buttons(1)))
        assertEquals(0f, h.sticks(0)[0], 0f)
        assertEquals("番号はそのまま", 1, h.on(2, "B").port)
    }
}
