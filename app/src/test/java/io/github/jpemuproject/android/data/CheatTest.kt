// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** チートコードを、コアが読める形に直すところの試験 */
class CheatTest {
    private fun ok(core: String, sys: String, input: String, vararg want: String) {
        val p = CheatSupport.parse(core, sys, input)
        assertEquals("$core: $input", want.toList(), p.codes)
        assertEquals("$core: $input", emptyList<String>(), p.bad)
    }

    private fun ng(core: String, sys: String, vararg input: String) = input.forEach {
        val p = CheatSupport.parse(core, sys, it)
        assertEquals("$core: $it", emptyList<String>(), p.codes)
        assertEquals("$core: $it", listOf(it), p.bad)
    }

    @Test fun snes_spaceIsJoined() {
        ok("snes9x", "snes", "7E3EA2 9F", "7E3EA29F")
        ok("snes9x", "snes", "7E3EA2:9F", "7E3EA29F")
        ok("snes9x", "snes", "7e3ea29f", "7E3EA29F")
        for (s in listOf("7E3EA2 : 9F", "7E3EA2: 9F", "7E3EA2 :9F", "７Ｅ３ＥＡ２　：　９Ｆ")) ok("snes9x", "snes", s, "7E3EA29F")
        ok("fceumm", "nes", "0075 : 09", "0075:09")
        ok("genesis_plus_gx", "md", "FFF4A3 : 0063", "FFF4A3:0063")
        ok("mednafen_wswan", "ws", "0A3C0 : 09", "0A3C0:09")
        ok("snes9x", "snes", "７Ｅ３ＥＡ２　９Ｆ", "7E3EA29F")
        ok("snes9x", "snes", "C2AB-6DA4", "C2AB-6DA4")
        ok("snes9x", "snes", "7E3EA2=9F?01", "7E3EA2=9F?01")
    }

    @Test fun snes_notesAreDropped() {
        ok("snes9x", "snes", "7E3EA29F ※XOR26", "7E3EA29F")
        ok("snes9x", "snes", "7E3EA2 9F 所持金", "7E3EA29F")
        ok("snes9x", "snes", "7E3EA2 9F（最大）", "7E3EA29F")
    }

    @Test fun snes_unreadable() = ng("snes9x", "snes", "7E2351 XX(FF)", "7E2351", "7E2351 F", "7E3EA2 9F9F", "所持金", "7E3EA29FXX", "C2AB 6DA4")

    @Test fun severalCodesInOneLine() {
        ok("snes9x", "snes", "7E3EA2 9F 7E3EA3 86", "7E3EA29F", "7E3EA386")
        ok("snes9x", "snes", "C2AB-6DA4+7E0DBE05, 7E0DBF05", "C2AB-6DA4", "7E0DBE05", "7E0DBF05")
        ok("pcsx_rearmed", "psx", "8009C6E4 03E7 8009C6E6 03E7", "8009C6E4 03E7", "8009C6E6 03E7")
        // 途中から読めない行は、半分だけ効かせない
        ng("snes9x", "snes", "7E3EA29F 7E2351 XX")
    }

    @Test fun badLineDoesNotStopTheRest() {
        val p = CheatSupport.parse("snes9x", "snes", "7E3EA2 9F\n7E2351 XX(FF)\n\n7E3EA3 86")
        assertEquals(listOf("7E3EA29F", "7E3EA386"), p.codes)
        assertEquals(listOf("7E2351 XX(FF)"), p.bad)
    }

    @Test fun nes() {
        ok("fceumm", "nes", "SXIOPO", "SXIOPO")
        ok("fceumm", "nes", "0075FF09", "0075FF09")
        ok("fceumm", "nes", "0075 09", "0075:09")
        ok("fceumm", "nes", "0075:09", "0075:09")
        ok("fceumm", "nes", "00075A 09", "00075A09")
        ok("fceumm", "nes", "8075?01:09", "8075?01:09")
        ng("fceumm", "nes", "0075", "SXIOP", "0075 XX")
    }

    @Test fun gameBoy() {
        ok("gambatte", "gb", "00A-17B-C49", "00A-17B-C49")
        ok("gambatte", "gb", "00A-17B", "00A-17B")
        ok("gambatte", "gb", "01FFC2D0", "01FFC2D0")
        ok("gambatte", "gb", "01 FF C2 D0", "01FFC2D0")
        ok("gambatte", "gb", "01FF C2D0", "01FFC2D0")
        ok("gambatte", "gb", "D0C2:FF", "01FFC2D0")
        ng("gambatte", "gb", "91FFC2D0", "01FFC2")
    }

    @Test fun gba_spaceIsKept() {
        ok("mgba", "gba", "82003884 03E7", "82003884 03E7")
        ok("mgba", "gba", "8200388403E7", "82003884 03E7")
        ok("mgba", "gba", "0123456789ABCDEF", "01234567 89ABCDEF")
        ok("mgba", "gba", "02000000:03E7", "02000000:03E7")
        ng("mgba", "gba", "82003884", "82003884 03", "XXXXXXXX YYYY")
    }

    @Test fun sega() {
        for ((core, sys) in listOf("genesis_plus_gx" to "md", "picodrive" to "s32x")) {
            ok(core, sys, "AJBT-AA4L", "AJBT-AA4L")
            ok(core, sys, "ajbt-aa4l", "AJBT-AA4L")
            ok(core, sys, "FFF4A3:0063", "FFF4A3:0063")
            ok(core, sys, "FFF4A3 0063", "FFF4A3:0063")
            ok(core, sys, "FFF4A3 63", "FFF4A3:0063")
            ng(core, sys, "FFF4A3", "00F4A3 63", "C0DE:05")
        }
        for (sys in listOf("sms", "gg", "sg1000")) {
            ok("genesis_plus_gx", sys, "3A1-0BF-E66", "3A1-0BF-E66")
            ok("genesis_plus_gx", sys, "00C0-DE05", "00C0-DE05")
            ok("genesis_plus_gx", sys, "00C0DE 05", "00C0-DE05")
            ok("genesis_plus_gx", sys, "00C0DE05", "00C0-DE05")
            ok("genesis_plus_gx", sys, "C0DE 05", "C0DE:05")
            ok("genesis_plus_gx", sys, "3A1234:05", "3A1234:05")
        }
    }

    @Test fun formatsThatNeedTheSpace() {
        for (core in listOf("mupen64plus_next_gles3", "parallel_n64", "pcsx_rearmed")) {
            ok(core, "x", "8009C6E4 03E7", "8009C6E4 03E7")
            ok(core, "x", "8009C6E403E7", "8009C6E4 03E7")
            ok(core, "x", "D009C6E4 0001 ※Lボタン", "D009C6E4 0001")
            ng(core, "x", "8009C6E4 03??", "8009C6E4")
        }
        ok("pcsx_rearmed", "psx", "9009C6E4 000003E7", "9009C6E4 000003E7")
        ok("melondsds", "nds", "02000000 000003E7", "02000000 000003E7")
        ng("melondsds", "nds", "02000000", "02000000 03E7")
        ok("yabasanshiro", "saturn", "1606B2E2 0063", "1606B2E2 0063")
        ng("yabasanshiro", "saturn", "0606B2E2 0063")
        ok("ppsspp", "psp", "_L 0x2089F4C8 0x000003E7", "_L 0x2089F4C8 0x000003E7")
        ok("ppsspp", "psp", "0x2089F4C8 0x000003E7", "_L 0x2089F4C8 0x000003E7")
        ok("ppsspp", "psp", "_S ULJM-05800\n_G ゲーム\n_C0 99 lives\n_L 0x2089F4C8 0x000003E7", "_L 0x2089F4C8 0x000003E7")
        ng("ppsspp", "psp", "_M 0x2089F4C8 0x000003E7", "_L 0x2089F4C8")
    }

    @Test fun pceAndWonderSwan() {
        assertEquals(null, CheatSupport.formats("mednafen_pce_fast", "pce"))
        ok("mednafen_supergrafx", "sgx", "1F0045:09", "1F0045:09")
        ok("mednafen_supergrafx", "sgx", "1F0045 09", "1F0045:09")
        ok("mednafen_wswan", "ws", "0A3C0 09", "0A3C0:09")
        ng("mednafen_wswan", "ws", "0A3C0")
    }

    @Test fun forCore_joinsOnlyWhereNeeded() {
        // 256文字までのコアには、1つずつ渡す
        val many = (0 until 60).joinToString("\n") { "7E30%02X 09".format(it) }
        assertEquals(60, CheatSupport.forCore("snes9x", "snes", many).size)
        assertEquals(listOf("D009C6E4 0001+8009C6E6 03E7"), CheatSupport.forCore("pcsx_rearmed", "psx", "D009C6E4 0001\n8009C6E6 03E7"))
        assertEquals(listOf("82003884 03E7+82003886 03E7"), CheatSupport.forCore("mgba", "gba", "82003884 03E7\n82003886 03E7"))
        val n64 = CheatSupport.forCore("mupen64plus_next_gles3", "n64", (0 until 200).joinToString("\n") { "8009C%03X 03E7".format(it) })
        assertEquals(listOf(120, 80), n64.map { it.split("+").size })
        assertTrue(CheatSupport.forCore("pcsx_rearmed", "psx", "所持金").isEmpty())
    }

    /** Genesis Plus GX は、合計が150個を超えると落ちる */
    @Test fun allForCore_staysWithinTheLimit() {
        fun codes(from: Int, n: Int) = (from until from + n).joinToString("\n") { "FF%04X 0063".format(it * 2) }
        val a = CheatSupport.allForCore("genesis_plus_gx", "md", listOf(codes(0, 100), codes(100, 60), codes(200, 49), "FFF4A3 XX"))
        assertEquals(149, a.codes.size)
        assertEquals(listOf(2, 1, 60), listOf(a.applied, a.bad, a.over))
        assertEquals(0, CheatSupport.allForCore("genesis_plus_gx", "sms", listOf((0 until 200).joinToString("\n") { "C%03X:05".format(it) })).codes.size)
        // ほかのコアには上限が無い
        val b = CheatSupport.allForCore("picodrive", "s32x", listOf(codes(0, 300)))
        assertEquals(listOf(300, 1, 0), listOf(b.codes.size, b.applied, b.over))
    }

    /** 画面に出している書き方の例は、そのまま読める */
    @Test fun examplesAreReadable() {
        for (sys in Systems.all) {
            val info = CheatSupport.formats(sys.core, sys.id) ?: continue
            if ("XXXX" in info.example) continue
            for (e in info.example.split(" / ")) assertTrue("${sys.id}: $e", CheatSupport.parse(sys.core, sys.id, e).let { it.codes.size == 1 && it.bad.isEmpty() })
        }
    }
}
