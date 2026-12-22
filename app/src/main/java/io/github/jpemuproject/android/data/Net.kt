// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import io.github.jpemuproject.android.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/** ネットから取ってくるときの共通の処理 */
object Http {
    private const val AGENT = "JPEmu-Android/" + BuildConfig.VERSION_NAME

    fun <T> get(url: String, block: (InputStream, Long) -> T): T? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", AGENT)
        return try {
            if (c.responseCode != 200) null
            else c.inputStream.use { block(it, c.contentLengthLong) }
        } finally {
            c.disconnect()
        }
    }

    /** 200 と 404 以外の答え（混み合っている・回数の制限など） */
    class StatusException(val code: Int, val retryAfter: Int?) : java.io.IOException("HTTP $code")

    /** 無ければ（404）null。それ以外の失敗は例外にして、「無い」と「取れなかった」を区別できるようにする */
    fun bytesOrNull(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", AGENT)
        return when (val code = c.responseCode) {
            200 -> c.inputStream.use { it.readBytes() }     // 読み終えたら、つないだまま次に使う
            404 -> { c.errorStream?.use { it.readBytes() }; null }
            else -> { val wait = c.getHeaderField("Retry-After")?.toIntOrNull(); c.disconnect(); throw StatusException(code, wait) }
        }
    }

    /** bytesOrNull を、失敗したら少し待って何度かやり直す */
    fun bytesWithRetry(url: String): ByteArray? {
        val waits = intArrayOf(2, 5, 15)
        for (i in 0..waits.size) {
            try {
                return bytesOrNull(url)
            } catch (e: java.io.IOException) {
                if (i == waits.size) throw e
                Thread.sleep(1000L * maxOf(waits[i], minOf((e as? StatusException)?.retryAfter ?: 0, 60)))
            }
        }
        return null
    }

    /** ファイルの更新日時（Last-Modified）だけを尋ねる。分からなければ null */
    fun lastModified(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "HEAD"
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", AGENT)
        return try {
            if (c.responseCode == 200) c.getHeaderField("Last-Modified") else null
        } finally {
            c.disconnect()
        }
    }

    fun text(url: String): String? = get(url) { s, _ -> s.readBytes().toString(Charsets.UTF_8) }

    /** URL のパスの1区切りとして使えるようにする（空白は %20） */
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/**
 * libretro のコア。buildbot（libretro の公式の配布元）から、利用者の操作でダウンロードする。アプリには入れない。
 */
object CoreManager {
    // アプリが動いている CPU の種類に合うものを取る（配る apk は arm64 だけ。x86_64 はパソコンの仮想のスマホで試すとき）
    private val abi = if (System.getProperty("os.arch") == "x86_64") "x86_64" else "arm64-v8a"

    fun url(core: String) = "https://buildbot.libretro.com/nightly/android/latest/$abi/${core}_libretro_android.so.zip"

    fun file(ctx: Context, core: String) = File(ctx.filesDir, "cores/${core}_libretro_android.so")

    fun isInstalled(ctx: Context, core: String) = file(ctx, core).let { it.exists() && it.length() > 0 }

    fun installed(ctx: Context): List<File> = File(ctx.filesDir, "cores").listFiles()?.filter { it.name.endsWith(".so") }?.sortedBy { it.name } ?: emptyList()

    /** ダウンロードして展開する。progress(受け取った量, 全体の量（分からなければ -1）) */
    fun download(ctx: Context, core: String, progress: (Long, Long) -> Unit): Boolean {
        val dest = file(ctx, core)
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".part")
        // 配布元の更新日時。覚えておいて、まとめて更新するときに新しい版があるかを比べる
        val date = try { Http.lastModified(url(core)) } catch (_: Exception) { null }
        val ok = Http.get(url(core)) { input, total ->
            var read = 0L
            val counting = object : InputStream() {
                override fun read(): Int = input.read().also { if (it >= 0) { read++; progress(read, total) } }
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    input.read(b, off, len).also { if (it > 0) { read += it; progress(read, total) } }
            }
            val zip = ZipInputStream(counting.buffered(1 shl 16))
            while (true) {
                val e = zip.nextEntry ?: return@get false
                if (e.name.endsWith(".so")) {
                    tmp.outputStream().use { zip.copyTo(it, 1 shl 16) }
                    return@get true
                }
            }
            @Suppress("UNREACHABLE_CODE")
            false
        } ?: false
        if (!ok || tmp.length() == 0L) {
            tmp.delete()
            return false
        }
        if (dest.exists()) {
            dest.setWritable(true)
            dest.delete()
        }
        if (!downloadParts(ctx, core)) return false
        if (!tmp.renameTo(dest)) return false
        dest.setReadOnly()     // 読み込むコードは書き換えられないようにしておく
        stamp(ctx, core).let { if (date != null) it.writeText(date) else it.delete() }
        return true
    }

    /** コアのほかに要る部品（フォントなど）。配布元の assets/system にある ZIP の名前 */
    private val parts = mapOf("ppsspp" to "PPSSPP", "dolphin" to "Dolphin", "pcsx2" to "LRPS2")

    /** 部品を取ってきて、コアが読む場所（system フォルダ）に展開する。もうあれば何もしない */
    private fun downloadParts(ctx: Context, core: String): Boolean {
        val zipName = parts[core] ?: return true
        val system = File(ctx.filesDir, "system")
        val done = File(system, "$zipName.done")
        if (done.exists()) return true
        val ok = Http.get("https://buildbot.libretro.com/assets/system/$zipName.zip") { input, _ ->
            val root = system.canonicalPath + File.separator
            ZipInputStream(input.buffered(1 shl 16)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val f = File(system, e.name)
                    if (e.isDirectory || !f.canonicalPath.startsWith(root)) continue
                    f.parentFile?.mkdirs()
                    f.outputStream().use { zip.copyTo(it, 1 shl 16) }
                }
            }
            true
        } ?: false
        if (ok) done.writeText("")
        return ok
    }

    private fun stamp(ctx: Context, core: String) = File(ctx.filesDir, "cores/$core.stamp")

    fun nameOf(f: File) = f.name.removeSuffix("_libretro_android.so")

    enum class Updated { NEW, SAME, FAILED }

    /** 配布元に新しい版があれば取り直す */
    fun update(ctx: Context, core: String): Updated {
        val remote = try { Http.lastModified(url(core)) } catch (_: Exception) { null } ?: return Updated.FAILED
        val saved = stamp(ctx, core).let { if (it.exists()) it.readText() else null }
        if (remote == saved && isInstalled(ctx, core)) return Updated.SAME
        return if (try { download(ctx, core) { _, _ -> } } catch (_: Exception) { false }) Updated.NEW else Updated.FAILED
    }

    fun delete(f: File) {
        f.setWritable(true)
        f.delete()
        File(f.parentFile, nameOf(f) + ".stamp").delete()
    }
}

/**
 * パッケージ画像。RetroArch と同じ libretro の画像集（libretro-thumbnails）から取ってくる。
 * 画像集のファイル名は No-Intro の英語名なので、ROM の CRC から libretro-database の DAT で英語名を引く。
 * 画像は「まとめてダウンロード」のときだけ取ってきて保存し、一覧ではネットにつながずに表示する。
 */
object Thumbnails {
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val indexes = mutableMapOf<String, Map<Long, String>>()

    private fun root(ctx: Context) = File(ctx.filesDir, "thumbnails")
    private fun safeName(n: String) = n.replace(Regex("[&*/:`<>?\\\\|\"]"), "_")

    fun memoryCached(key: String): Bitmap? = memory.get(key)

    private fun file(ctx: Context, sys: GameSystem, rom: RomFile) = File(File(root(ctx), sys.id), "${rom.crc.toString(16)}.png")

    /** 保存してある画像を返す。無ければ null（一覧の表示では、ネットにはつながない）。メインのスレッド以外で呼ぶ */
    fun load(ctx: Context, sys: GameSystem, rom: RomFile, maxPx: Int): Bitmap? {
        val key = "${sys.id}/${rom.crc}"
        memory.get(key)?.let { return it }
        val file = file(ctx, sys, rom)
        if (!file.exists()) return null
        val bmp = decode(file, maxPx) ?: return null
        memory.put(key, bmp)
        return bmp
    }

    /** もう保存してあるか */
    fun has(ctx: Context, sys: GameSystem, rom: RomFile) = file(ctx, sys, rom).exists()

    /** NO_NAME は、ROM が名前の一覧に無い。NO_IMAGE は、名前は分かったが、画像集に画像が無い */
    enum class Got { SAVED, NO_NAME, NO_IMAGE, ERROR }

    /** 1本分の画像を取ってきて保存する（「まとめてダウンロード」から呼ぶ）。メインのスレッド以外で呼ぶ */
    fun download(ctx: Context, sys: GameSystem, rom: RomFile): Got {
        val file = file(ctx, sys, rom)
        if (file.exists()) {
            // 前の版が、画像ではないもの（リンクの文字）を保存していることがある。そのときは取り直す
            if (file.length() >= 512 || isPng(file.readBytes())) return Got.SAVED
            file.delete()
        }
        val idx = try { index(ctx, sys) } catch (_: Exception) { return Got.ERROR }
        if (idx.isEmpty()) return Got.ERROR
        val name = idx[rom.crc] ?: rom.crcNoHeader?.let { idx[it] } ?: return Got.NO_NAME
        val bytes = try { fetch(sys, name) } catch (_: Exception) { return Got.ERROR } ?: return Got.NO_IMAGE
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".part")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) { tmp.delete(); return Got.ERROR }
        return Got.SAVED
    }

    /**
     * 機種の名前の一覧（DAT）を先に用意する。保存してある一覧が古かったり欠けていたりすると、いつまでも「見つからない」ままになるので、
     * ボタンを押すたびに取り直す。取れなければ保存してあるものを使い、それも無ければ false
     */
    fun prepare(ctx: Context, sys: GameSystem): Boolean {
        try { if (index(ctx, sys, fresh = true).isNotEmpty()) return true } catch (_: Exception) { }
        return try { index(ctx, sys).isNotEmpty() } catch (_: Exception) { false }
    }

    private fun isPng(b: ByteArray) = b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

    private fun fetch(sys: GameSystem, name: String): ByteArray? {
        val repo = sys.thumbnailDb.replace(' ', '_')
        fun raw(file: String) = Http.bytesWithRetry("https://raw.githubusercontent.com/libretro-thumbnails/$repo/master/Named_Boxarts/${Http.enc(file)}")
        var bytes = raw(safeName(name) + ".png")
        // 画像集では、同じ絵の別名は「本物のファイル名を書いただけの小さなファイル」（リンク）になっている。そのときは本物を取りに行く
        if (bytes != null && !isPng(bytes) && bytes.size < 512) {
            val target = bytes.toString(Charsets.UTF_8).trim().substringAfterLast('/')
            bytes = if (target.endsWith(".png")) raw(target) else null
        }
        return bytes?.takeIf { isPng(it) }
    }

    private fun decode(f: File, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxPx && o.outHeight / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** CRC → No-Intro の英語名（libretro-database の DAT から作り、保存しておく） */
    private fun index(ctx: Context, sys: GameSystem, fresh: Boolean = false): Map<Long, String> {
        if (!fresh) synchronized(indexes) { indexes[sys.id]?.let { return it } }
        val file = File(root(ctx), "${sys.id}/crc-index3.tsv")
        val map = HashMap<Long, String>()
        if (!fresh && file.exists()) {
            file.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 2) p[0].toLongOrNull(16)?.let { map[it] = p[1] }
            }
        } else {
            for (dir in listOf("metadat/no-intro", "metadat/redump", "dat")) {
                // 通信の失敗のときは例外で終わる（次の DAT に進むと、中身の少ない一覧を保存してしまうため）
                val text = Http.bytesWithRetry("https://raw.githubusercontent.com/libretro/libretro-database/master/$dir/${Http.enc(sys.thumbnailDb)}.dat")
                    ?.toString(Charsets.UTF_8) ?: continue
                if (!isWhole(text)) throw java.io.IOException("incomplete DAT")
                parseDat(text, map, sys)
                if (map.isNotEmpty()) break
            }
            if (map.isNotEmpty()) {   // 取れなかったときは保存しない（次にもう一度試す）
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".part")
                tmp.bufferedWriter().use { w -> map.forEach { (k, v) -> w.write("${k.toString(16)}\t$v\n") } }
                tmp.renameTo(file)
            }
        }
        if (map.isNotEmpty()) synchronized(indexes) { indexes[sys.id] = map }   // 取れなかったときは、次にもう一度試す
        return map
    }

    /** DAT が最後まであるか（かっこで終わる） */
    internal fun isWhole(dat: String) = dat.trimEnd().endsWith(')')

    /**
     * DAT（clrmamepro 形式）から「CRC → ゲームの名前」を作る。行ごとに見るだけの軽い読み方にしている
     * CRC で見分けにくい機種では「ゲームの記号 → 名前」も作る（GameCode）。
     * （正規表現で全体を一度に調べると、スマホでは数MBの DAT に何分もかかったため）
     */
    internal fun parseDat(text: String, map: MutableMap<Long, String>, sys: GameSystem) {
        var name: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("game (") || line == "game(" -> name = null
                name == null && line.startsWith("name \"") -> name = line.substring(6, line.lastIndexOf('"').coerceAtLeast(6))
                name != null && line.startsWith("rom (") -> {
                    val i = line.indexOf(" crc ")
                    if (i >= 0 && i + 13 <= line.length) line.substring(i + 5, i + 13).toLongOrNull(16)?.let { map.putIfAbsent(it, name!!) }
                    if (sys.disk || sys.byCode) {
                        GameCode.fromDat(sys.id, line.substringAfter(" serial \"", "").substringBefore('"')).forEach { map.putIfAbsent(it, name!!) }
                    }
                    if (sys.byCode) map.putIfAbsent(GameCode.ofName(name!!), name!!)
                }
            }
        }
    }
}

/** 新しい版があるかを、公式サイトに置いた小さなファイル（android/latest.json）で調べる */
object UpdateChecker {
    const val SITE = "https://jpemu-project.github.io/"
    /** 公式サイトの、Android 版のページのダウンロードの所 */
    const val DOWNLOAD = SITE + "android/#download"

    /** 最新の版の番号。調べられなければ null */
    fun latest(): String? = try {
        Http.text(SITE + "android/latest.json")?.let { JSONObject(it).optString("version").ifEmpty { null } }
    } catch (_: Exception) {
        null
    }

    /** a が b より新しいか（1.2.10 > 1.2.9 のように数で比べる） */
    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrElse(i) { 0 }) - (y.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }
}
