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

    /** 確認の窓に出す、クイックセーブの日時 */
    @Test fun クイックセーブの日時は読まれるもののもの() {
        val inApp = store(null)
        assertNull(inApp.time("state"))
        inApp.write("state", "S".toByteArray())
        assertEquals(File(tmp.root, "states/nes/a.state").lastModified(), inApp.time("state"))
        assertEquals("選んだフォルダに無ければ、アプリの中のもの", inApp.time("state"), store().time("state"))
        fake.put("a.state", "REMOTE")
        assertEquals(fake.find("a.state")!!.time, store().time("state"))
        fake.writeFails = true
        assertThrows(IllegalStateException::class.java) { store().write("state", "NEWNEW".toByteArray()) }
        assertEquals("書き終わらなかったもの", File(tmp.root, "pending/nes/a.state").lastModified(), store().time("state"))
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
            assertEquals(mapOf("A.BIN" to "2a pc", "B.BIN" to "1b", "C.BIN" to "2c pc"), kept())   // 組ごと残す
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

    @Test fun 日時だけが変わっても進めた分を使う() {
        fake.put(a, "1 both")
        val s = sync().apply { start() }
        game(a, "2 phone", 3_000_000_000L)
        s.push(0)
        fake.files[a] = "2 phone" to 9_000_000_000_000L    // クラウドが日時だけを遅くした
        game(a, "3 phone", 4_000_000_000L)
        sync().start()                                     // 写す前に落ちた
        assertEquals("3 phone" to "3 phone", here(a) to fake[a])
        assertTrue(kept().isEmpty())
    }

    @Test fun 途中で止まってさらに遊んだとき() {
        fake.put(a, "1 both")
        val s = sync().apply { start() }
        game(a, "2 phone", 3_000_000_000L)
        fake.writeFails = true
        assertThrows(IllegalStateException::class.java) { s.push(0) }
        fake.writeFails = false
        game(a, "3 other phone", 4_000_000_000L)           // 途中のもの（日時は新しい）とは、先頭から違う
        sync().start()
        assertEquals("3 other phone" to "3 other phone", here(a) to fake[a])
        assertTrue(kept().isEmpty())
    }

    @Test fun 遊んでいる間にPCが組の一部を書いたら組ごと残してスマホにそろえる() {
        fake.put(a, "1a"); fake.put(b, "1b")
        val s = sync().apply { start() }
        fake.put(a, "2a PC"); fake.put(b, "2b PC")
        game(a, "3a phone")
        s.push(0)
        assertEquals("3a phone" to "1b", fake[a] to fake[b])
        assertEquals(mapOf("A.BIN" to "2a PC", "B.BIN" to "2b PC"), kept())
        sync().start()
        assertEquals("3a phone" to "1b", here(a) to here(b))
    }

    @Test fun srmの日時だけが変わっても進めた分を使う() {
        fake.put("a.srm", "1 both")
        val s = store()
        s.text()
        fake.offline = true
        assertThrows(IllegalStateException::class.java) { s.write("srm", "2 play".toByteArray()) }
        fake.files["a.srm"] = "1 both" to 9_000_000_000_000L
        assertEquals("2 play", store().text())
        fake.offline = false
        store().flush()
        assertEquals("2 play", fake["a.srm"])
        assertTrue(kept("saves-old").isEmpty())
        assertTrue(File(tmp.root, "pending/nes").listFiles()!!.isEmpty())
    }

    @Test fun 日時を返さない保存先でもPCのセーブに気づく() {
        fake.put(a, "1 both", 0)
        sync().start()
        fake.put(a, "2 pc..", 0)                           // 大きさも同じ
        sync().start()
        assertEquals("2 pc..", here(a))
        game(a, "3 phon")
        fake.put(a, "3 pc..", 0)
        sync().start()
        assertEquals("3 phon" to "3 phon", here(a) to fake[a])   // 日時で比べられないので、スマホのほう
        assertEquals(mapOf("A.BIN" to "3 pc.."), kept())
    }

    @Test fun 途中で切れたファイルは組がPCのほうになっても取り込まない() {
        fake.put(a, "1a"); fake.put(b, "1b")
        val s = sync().apply { start() }
        game(b, "2b phone", 3_000_000_000L)
        fake.writeFails = true
        assertThrows(IllegalStateException::class.java) { s.push(0) }
        fake.writeFails = false
        fake.put(a, "2a pc", System.currentTimeMillis() + 60_000)
        sync().start()
        assertEquals("2a pc" to "2b phone", here(a) to here(b))
        assertEquals("2a pc" to "2b phone", fake[a] to fake[b])
    }

    // ---- 残してあるセーブに戻す

    private val psp = Systems.byId("psp")!!
    private fun pspSync() = SaveSync.of(tmp.root, psp, 0, fake, "tree")
    private fun phone(p: String, s: String, time: Long) = File(tmp.root, "saves/psp/$p").let { it.parentFile!!.mkdirs(); it.writeText(s); it.setLastModified(time) }
    private fun phone(p: String) = File(tmp.root, "saves/psp/$p").takeIf { it.exists() }?.readText()

    @Test fun 組のセーブを戻すと組ごと入れ替わり_もう一度戻せる() {
        fake.put(a, "1a"); fake.put(b, "1b")
        pspSync().start()
        phone(a, "2a phone", 3_000_000_000L)
        fake.put(a, "2a pc", 4_000_000_000L); fake.put(b, "2b pc", 4_000_000_000L)
        pspSync().start()
        assertEquals("2a pc" to "2b pc", phone(a) to phone(b))
        val item = SaveRestore.list(tmp.root).single()
        assertEquals("G1", item.title)
        SaveRestore.restore(tmp.root, item, fake, "tree")
        assertEquals("2a phone" to "1b", phone(a) to phone(b))
        assertEquals("2a phone" to "1b", fake[a] to fake[b])
        pspSync().start()
        assertEquals("2a phone" to "1b", phone(a) to phone(b))
        // いまのセーブだったものも、戻せる
        val back = SaveRestore.list(tmp.root).first { it.files[a]!!.readText() == "2a pc" }
        SaveRestore.restore(tmp.root, back, fake, "tree")
        assertEquals("2a pc" to "2b pc", fake[a] to fake[b])
        assertFalse(File(tmp.root, "restore").exists())
    }

    @Test fun 読めないときは戻さず_書けないときは次に写す() {
        fake.put(a, "1a")
        pspSync().start()
        phone(a, "2a phone", 3_000_000_000L); fake.put(a, "2a pc", 4_000_000_000L)
        pspSync().start()
        val item = SaveRestore.list(tmp.root).single()
        fake.readFails = true
        assertThrows(IllegalStateException::class.java) { SaveRestore.restore(tmp.root, item, fake, "tree") }
        assertEquals("2a pc", phone(a))
        fake.readFails = false
        fake.offline = true
        SaveRestore.restore(tmp.root, item, fake, "tree")
        fake.offline = false
        pspSync().start()
        assertEquals("2a phone" to "2a phone", phone(a) to fake[a])
    }

    @Test fun 書けなければfalse_書ければtrue() {
        val old = File(tmp.root, "saves-old/nes/20260101-000000-000/a.srm").also { it.parentFile!!.mkdirs(); it.writeText("old") }
        fake.put("a.srm", "now")
        fake.offline = true
        assertFalse(SaveRestore.restore(tmp.root, SaveRestore.list(tmp.root).single(), fake, "tree"))
        assertEquals("old" to "now", store().text() to fake["a.srm"])
        fake.offline = false
        store().flush()
        assertEquals("old", fake["a.srm"])
        assertTrue(SaveRestore.restore(tmp.root, SaveRestore.list(tmp.root).first { it.files["a.srm"]!!.readText() == "now" }, fake, "tree"))
        assertEquals("now", fake["a.srm"])
        assertTrue(old.exists())
    }

    @Test fun 同じ中身に戻しても控えは増えない() {
        val d = File(tmp.root, "saves-old/nes/20260101-000000-000").also { it.mkdirs() }
        File(d, "a.srm").writeText("S"); File(d, "a.rtc").writeText("T")
        fake.put("a.srm", "S"); fake.put("a.rtc", "T")
        SaveRestore.restore(tmp.root, SaveRestore.list(tmp.root).single(), fake, "tree")
        assertEquals(1, SaveRestore.list(tmp.root).size)
        // 時計だけが違うときも、組ごと残す
        fake.put("a.rtc", "T2", System.currentTimeMillis() + 60_000)
        SaveRestore.restore(tmp.root, SaveRestore.list(tmp.root).single(), fake, "tree")
        assertEquals(setOf("a.srm", "a.rtc"), SaveRestore.list(tmp.root).first { it.files["a.rtc"]?.readText() == "T2" }.files.keys)

        fake.put(a, "1a"); fake.put(b, "1b")
        pspSync().start()
        val o = File(tmp.root, "saves-old/psp/20260101-000000-000")
        for ((p, s) in listOf(a to "1a", b to "1b")) File(o, p).let { it.parentFile!!.mkdirs(); it.writeText(s) }
        fun psps() = SaveRestore.list(tmp.root).filter { it.sys.id == "psp" }
        SaveRestore.restore(tmp.root, psps().single(), fake, "tree")
        assertEquals(1, psps().size)
        assertEquals("1a" to "1b", phone(a) to fake[b])
    }

    /** 用意が終わったところ、1つ目を移したところ、全部移したところで止まっても、次に始めるときに組がそろう */
    @Test fun 戻す途中で止まっても混ざらない() {
        fun plan(sys: String, spec: Int, unit: String, all: List<String>, left: Map<String, String>) {
            for ((p, s) in left) File(tmp.root, "restore/files/$p").let { it.parentFile!!.mkdirs(); it.writeText(s) }
            File(tmp.root, "restore").mkdirs()
            File(tmp.root, "restore/plan").writeText((listOf(sys, "$spec", unit) + all).joinToString("\u0000"))
        }
        val c = "PSP/SAVEDATA/G1/C.BIN"; val other = "PSP/SAVEDATA/G2/A.BIN"
        for (moved in 0..2) {
            phone(a, if (moved > 0) "old a" else "new a", 3_000_000_000L); phone(b, if (moved > 1) "old b" else "new b", 3_000_000_000L)
            phone(c, "new c", 3_000_000_000L); phone(other, "other", 3_000_000_000L)
            plan("psp", 0, "PSP/SAVEDATA/G1", listOf(a, b), listOf(a to "old a", b to "old b").drop(moved).toMap())
            SaveRestore.resume(tmp.root, true)
            assertEquals(listOf("old a", "old b", null, "other"), listOf(a, b, c, other).map { phone(it) })
            assertFalse(File(tmp.root, "restore").exists())
        }
        for (remote in listOf(true, false)) for (moved in 0..1) {
            val s = SaveStore(tmp.root, if (remote) fake else null, "gb", "g$remote$moved")
            val n = "g$remote$moved"
            fake.put("$n.srm", "new"); fake.put("$n.rtc", "new")
            if (!remote) { s.write("srm", "new".toByteArray()); s.write("rtc", "new".toByteArray()) }
            if (moved > 0) s.stage("srm", s.temp().apply { writeText("old s") })
            plan("gb", -1, n, listOf("$n.srm", "$n.rtc"), listOf("$n.srm" to "old s", "$n.rtc" to "old t").drop(moved).toMap())
            SaveRestore.resume(tmp.root, remote)
            assertEquals("old s" to "old t", String(s.read("srm")!!) to String(s.read("rtc")!!))
            s.flush()
            if (remote) assertEquals("old s" to "old t", fake["$n.srm"] to fake["$n.rtc"])
        }
    }

    @Test fun 用意の途中や終わりかけで止まったものは捨てる() {
        phone(a, "new a", 3_000_000_000L)
        for (d in listOf("restore.part", "restore")) File(tmp.root, "$d/files/$a").let { it.parentFile!!.mkdirs(); it.writeText("old a") }
        SaveRestore.resume(tmp.root, true)
        assertEquals("new a", phone(a))
        assertEquals(emptyList<String>(), tmp.root.list()!!.filter { it.startsWith("restore") })
        SaveRestore.resume(tmp.root, false)                // 何も無ければ、何もしない
    }

    @Test fun いちばん古い控えも戻せる() {
        val old = File(tmp.root, "saves-old/nes")
        for (i in 0 until 20) File(old, "20260101-0000%02d-000/a.srm".format(i)).let { it.parentFile!!.mkdirs(); it.writeText("old $i"); it.setLastModified(1_000_000L * (i + 1)) }
        fake.put("a.srm", "now")
        val list = SaveRestore.list(tmp.root)
        assertEquals(listOf("old 19", "old 0"), listOf(list.first(), list.last()).map { it.files["a.srm"]!!.readText() })
        SaveRestore.restore(tmp.root, list.last(), fake, "tree")
        assertEquals("old 0", fake["a.srm"])
        assertEquals("old 0", store().text())
        assertEquals(20, SaveRestore.list(tmp.root).size)
        assertTrue(SaveRestore.list(tmp.root).any { it.files["a.srm"]!!.readText() == "now" })
    }

    @Test fun srmと時計をアプリの中で戻す_1_00の控えも読む() {
        val d = File(tmp.root, "saves-old/gb/20261222-210000-000").also { it.mkdirs() }
        File(d, "g.srm").writeText("S1"); File(d, "g.rtc").writeText("T1"); File(d, "g.srm~2").writeText("S2")
        val here = File(tmp.root, "saves/gb").also { it.mkdirs() }
        File(here, "g.srm").writeText("S0")
        val list = SaveRestore.list(tmp.root)
        assertEquals(setOf(setOf("g.srm", "g.rtc"), setOf("g.srm")), list.map { it.files.keys }.toSet())
        SaveRestore.restore(tmp.root, list.first { it.files.size == 2 }, null, "null")
        assertEquals("S1" to "T1", File(here, "g.srm").readText() to File(here, "g.rtc").readText())
        SaveRestore.restore(tmp.root, list.first { it.files.size == 1 }, null, "null")
        assertEquals("S2" to "T1", File(here, "g.srm").readText() to File(here, "g.rtc").readText())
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
