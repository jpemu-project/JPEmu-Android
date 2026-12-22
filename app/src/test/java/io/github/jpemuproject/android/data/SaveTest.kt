// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import java.io.File
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** セーブの読み書き。読み書きが途中で失敗しても、セーブが無くならないこと */
class SaveTest {
    @get:Rule val tmp = TemporaryFolder()

    /** 選んだ保存先の代わり。readFails・writeFails の間は失敗し、writeFails のときは途中まで書いて止まる */
    private class Fake : SaveDir {
        val files = HashMap<String, Pair<String, Long>>()
        var clock = 1_000_000L
        var readFails = false
        var writeFails = false
        var offline = false                                // 書き始める前に失敗する
        fun put(p: String, s: String, time: Long = ++clock) { files[p] = s to time }
        operator fun get(p: String) = files[p]?.first
        private fun check() { if (readFails) throw IllegalStateException("read") }
        override fun find(path: String): FileInfo? { check(); return files[path]?.let { FileInfo(it.first.length.toLong(), it.second) } }
        override fun list(roots: List<String>): Map<String, FileInfo> {
            check()
            return files.filterKeys { k -> roots.any { k.startsWith("$it/") } }.mapValues { FileInfo(it.value.first.length.toLong(), it.value.second) }
        }
        override fun open(path: String): InputStream { check(); return files[path]!!.first.byteInputStream() }
        override fun write(path: String, from: File) {
            if (offline) throw IllegalStateException("offline")
            val s = from.readText()
            if (writeFails) { put(path, s.take(s.length / 2), System.currentTimeMillis() + 5_000); throw IllegalStateException("write") }
            put(path, s)
        }
    }

    private val fake = Fake()
    private fun store(remote: SaveDir? = fake) = SaveStore(tmp.root, remote, "nes", "a")
    private fun SaveStore.text() = read("srm")?.let { String(it) }

    @Test fun 読めないときは無いことにしない() {
        fake.put("a.srm", "OLD")
        fake.readFails = true
        assertThrows(IllegalStateException::class.java) { store().read("srm") }
        fake.readFails = false
        assertEquals("OLD", store().text())
        assertNull(store().read("rtc"))
    }

    @Test fun 書く途中で止まっても新しいほうが残る() {
        fake.put("a.srm", "OLDOLD")
        fake.writeFails = true
        assertThrows(IllegalStateException::class.java) { store().write("srm", "NEWNEW".toByteArray()) }
        assertEquals("NEW", fake["a.srm"])               // 保存先は途中まで
        assertEquals("NEWNEW", store().text())
        fake.writeFails = false
        store().flush()
        assertEquals("NEWNEW", fake["a.srm"])
        assertFalse(File(tmp.root, "pending/nes/a.srm").exists())
    }

    @Test fun あとから書かれたほうを使う() {
        fake.writeFails = true
        assertThrows(IllegalStateException::class.java) { store().write("srm", "PHONE!".toByteArray()) }
        fake.put("a.srm", "WINDOW", System.currentTimeMillis() + 60_000)
        assertEquals("WINDOW", store().text())
        fake.writeFails = false
        store().flush()
        assertEquals("WINDOW", fake["a.srm"])
    }

    @Test fun フォルダを選んでいないとき() {
        val s = store(null)
        assertNull(s.read("state"))
        s.write("state", s.temp().apply { writeText("STATE") })
        val to = File(tmp.root, "x")
        assertTrue(s.read("state", to))
        assertEquals("STATE", to.readText())
        s.write("srm", "IN APP".toByteArray())
        assertEquals("IN APP", store().text())            // 選んだフォルダに無ければ、アプリの中のものを使う
        assertTrue(File(tmp.root, "pending").listFiles()!!.isEmpty())
    }

    // ---------- コアが自分で作るセーブ ----------

    private val local by lazy { tmp.newFolder("local") }
    private val spec = SaveFiles(listOf("PSP/SAVEDATA"), """.+\.BIN""", "PSP/SAVEDATA/[^/]+")
    private fun sync(id: String = "tree") = SaveSync(local, fake, spec, File(tmp.root, "sync/psp"), File(tmp.root, "old"), id)
    private var clock = 2_000_000_000L
    private fun game(p: String, s: String, time: Long = clock.also { clock += 10_000 }) =
        File(local, p).run { parentFile!!.mkdirs(); writeText(s); setLastModified(time) }
    private fun here(p: String) = File(local, p).takeIf { it.exists() }?.readText()
    private val a = "PSP/SAVEDATA/G1/A.BIN"
    private val b = "PSP/SAVEDATA/G1/B.BIN"

    @Test fun 両方にそろう() {
        fake.put(a, "FROM PC")
        fake.put("PSP/SAVEDATA/G1/x.log", "skip")
        fake.put("a.srm", "skip")
        val s = sync().apply { start() }
        assertEquals("FROM PC", here(a))
        assertNull(here("PSP/SAVEDATA/G1/x.log"))
        game(b, "PHONE"); game("PSP/SYSTEM/CACHE/c.BIN", "skip"); game(a, "FROM PC2")
        s.push(0)
        assertEquals("PHONE", fake[b])
        assertEquals("FROM PC2", fake[a])
        assertNull(fake["PSP/SYSTEM/CACHE/c.BIN"])
        fake.put(b, "PC AGAIN")
        sync().start()
        assertEquals("PC AGAIN", here(b))
        assertFalse(File(tmp.root, "old").exists())
    }

    @Test fun 書いている最中のものは写さない() {
        val s = sync().apply { start() }
        game(a, "WRITING", System.currentTimeMillis())
        s.push(3_000)
        assertNull(fake[a])
        s.push(0)
        assertEquals("WRITING", fake[a])
    }

    @Test fun 保存先が読めなければ始めない() {
        fake.put(a, "PC"); fake.readFails = true
        assertThrows(IllegalStateException::class.java) { sync().start() }
        assertNull(here(a))
    }

    @Test fun 写す途中で止まったらアプリの中を使う() {
        fake.put(a, "OLD SAVE")
        val s = sync().apply { start() }
        game(a, "NEW SAVE")
        fake.writeFails = true
        assertThrows(IllegalStateException::class.java) { s.push(0) }
        assertEquals("NEW ", fake[a])                      // 途中までで、日時は新しい
        fake.writeFails = false
        sync().start()
        assertEquals("NEW SAVE", here(a))
        assertEquals("NEW SAVE", fake[a])
    }

    @Test fun 両方が変わったら新しいほうを使いもう片方を残す() {
        fake.put(a, "1a"); fake.put(b, "1b")
        sync().start()
        game(a, "2a phone", 3_000_000_000L); game(b, "2b phone", 3_000_000_000L)
        fake.put(a, "2a pc", 4_000_000_000L)
        sync().start()
        assertEquals("2a pc", here(a))
        // B は PC では変わっていないが、組なので PC のほうにそろえる
        assertEquals("1b", here(b))
        assertEquals("1b", fake[b])
        assertEquals(mapOf("A.BIN" to "2a phone", "B.BIN" to "2b phone"), kept())
        sync().start()
        assertEquals("2a pc" to "1b", here(a) to here(b))
    }

    private fun kept(dir: String = "old") = File(tmp.root, dir).walk().filter { it.isFile }.associate { it.name to it.readText() }

    @Test fun 書けないあいだにPCで進めたセーブを消さない() {
        fake.put(a, "1 both")
        val s = sync().apply { start() }
        game(a, "2 phone", 3_000_000_000L)
        fake.offline = true
        assertThrows(IllegalStateException::class.java) { s.push(0) }
        fake.offline = false
        fake.put(a, "3 PC", 4_000_000_000L)                // 短くても、途中まで書いたものとは区別する
        sync().start()
        assertEquals("3 PC", here(a))
        assertEquals("3 PC", fake[a])
        assertEquals(mapOf("A.BIN" to "2 phone"), kept())
    }

    @Test fun 写す途中で止まったあとにPCで進めたとき() {
        fake.put(a, "1 both")
        val s = sync().apply { start() }
        game(a, "2 phone", 3_000_000_000L)
        fake.writeFails = true
        assertThrows(IllegalStateException::class.java) { s.push(0) }
        fake.writeFails = false
        fake.put(a, "3 PC", System.currentTimeMillis() + 60_000)
        sync().start()
        assertEquals("3 PC", here(a))
        assertEquals(mapOf("A.BIN" to "2 phone"), kept())
    }

    @Test fun スマホのほうが新しければ組ごとスマホにそろえる() {
        fake.put(a, "1a"); fake.put(b, "1b")
        sync().start()
        game(b, "2b phone", 5_000_000_000L)
        fake.put(a, "2a pc", 4_000_000_000L)               // 別のファイルでも、同じ組なら混ぜない
        fake.put("PSP/SAVEDATA/G1/C.BIN", "2c pc", 4_000_000_000L)
        fake.put("PSP/SAVEDATA/G2/A.BIN", "other game", 4_000_000_000L)
        sync().start()
        repeat(2) {
            assertEquals("1a" to "2b phone", here(a) to here(b))
            assertEquals("1a" to "2b phone", fake[a] to fake[b])
            assertNull(here("PSP/SAVEDATA/G1/C.BIN"))
            assertEquals("other game", here("PSP/SAVEDATA/G2/A.BIN"))
            assertEquals(mapOf("A.BIN" to "2a pc", "C.BIN" to "2c pc"), kept())
            sync().start()
        }
    }

    @Test fun 遊んでいる間にPCが書いたセーブを残す() {
        fake.put(a, "1 both")
        val s = sync().apply { start() }
        fake.put(a, "2 PC")
        game(a, "3 phone")
        s.push(0)
        assertEquals("3 phone", fake[a])
        assertEquals(mapOf("A.BIN" to "2 PC"), kept())
        fake.files[a] = "3 phone" to 77L                   // クラウドが日時だけを変えた
        game(a, "4 phone")
        s.push(0)
        assertEquals(mapOf("A.BIN" to "2 PC"), kept())
    }

    @Test fun srmもPCが書いたものと使わなかったものを残す() {
        fake.put("a.srm", "1 both")
        val s = store()
        assertEquals("1 both", s.text())
        s.write("srm", "2 phone".toByteArray())
        assertTrue(kept("saves-old").isEmpty())
        fake.put("a.srm", "3 PC")
        s.write("srm", "4 phone".toByteArray())
        assertEquals("4 phone", fake["a.srm"])
        assertEquals(setOf("3 PC"), kept("saves-old").values.toSet())
        fake.offline = true
        assertThrows(IllegalStateException::class.java) { s.write("srm", "5 phone".toByteArray()) }
        fake.offline = false
        fake.put("a.srm", "6 PC long", System.currentTimeMillis() + 60_000)
        assertEquals("6 PC long", store().text())
        assertTrue("5 phone" in File(tmp.root, "saves-old").walk().filter { it.isFile }.map { it.readText() })
    }

    @Test fun 機種ごとのセーブのまとまり() {
        fun unit(id: String, p: String) = Systems.byId(id)!!.saveFiles.first { it.match.matches(p) }.unitOf(p)
        assertEquals("User/Wii/title/00010000/52534245/data", unit("wii", "User/Wii/title/00010000/52534245/data/x/save.bin"))
        assertEquals("Citra/sdmc/Nintendo 3DS/0/1/title/00040000/0011/data", unit("3ds", "Citra/sdmc/Nintendo 3DS/0/1/title/00040000/0011/data/00000001/d/save"))
        assertEquals("PSP/SAVEDATA/ULJM1", unit("psp", "PSP/SAVEDATA/ULJM1/DATA.BIN"))
        assertEquals("Play Data Files/vfs/mc0/BISLPS", unit("ps2", "Play Data Files/vfs/mc0/BISLPS/icon.sys"))
        assertEquals("User/GC/JAP/Card A/1.gci", unit("gc", "User/GC/JAP/Card A/1.gci"))
        assertEquals("dc/vmu_save_A1.bin", unit("dc", "dc/vmu_save_A1.bin"))
    }

    @Test fun 消したセーブを勝手に戻さない_もう片方からも消さない() {
        fake.put(a, "1a")
        sync().start()
        File(local, a).delete()
        sync().apply { start(); push(0) }
        assertNull(here(a))
        assertEquals("1a", fake[a])
        sync("another tree").start()                       // 保存先を変えたら、はじめからそろえ直す
        assertEquals("1a", here(a))
    }

    @Test fun 目次の中の名前() {
        val cue = "FILE \"ゲーム (Track 1).bin\" BINARY\n  TRACK 01 MODE1/2352\nFILE \"sub\\ゲーム (Track 2).bin\" BINARY"
        val short = DiscFiles.shortNames("g.cue", cue)
        assertEquals("track02.bin", short("ゲーム (track 2).BIN").lowercase())
        assertEquals("FILE \"track01.bin\" BINARY\n  TRACK 01 MODE1/2352\nFILE \"track02.bin\" BINARY", DiscFiles.rename("g.cue", cue, short))
        assertEquals("game.img", DiscFiles.shortNames("g.ccd", "")("g.img"))
    }
}
