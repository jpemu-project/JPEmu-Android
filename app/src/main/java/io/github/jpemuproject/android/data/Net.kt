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

    fun text(url: String): String? = get(url) { s, _ -> s.readBytes().toString(Charsets.UTF_8) }

    /** URL のパスの1区切りとして使えるようにする（空白は %20） */
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/**
 * libretro のコア。buildbot（libretro の公式の配布元）から、利用者の操作でダウンロードする。アプリには入れない。
 */
object CoreManager {
    fun url(core: String) = "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/${core}_libretro_android.so.zip"

    fun file(ctx: Context, core: String) = File(ctx.filesDir, "cores/${core}_libretro_android.so")

    fun isInstalled(ctx: Context, core: String) = file(ctx, core).let { it.exists() && it.length() > 0 }

    fun installed(ctx: Context): List<File> = File(ctx.filesDir, "cores").listFiles()?.filter { it.name.endsWith(".so") }?.sortedBy { it.name } ?: emptyList()

    /** ダウンロードして展開する。progress(受け取った量, 全体の量（分からなければ -1）) */
    fun download(ctx: Context, core: String, progress: (Long, Long) -> Unit): Boolean {
        val dest = file(ctx, core)
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".part")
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
        if (!tmp.renameTo(dest)) return false
        dest.setReadOnly()     // 読み込むコードは書き換えられないようにしておく
        return true
    }

    fun delete(f: File) {
        f.setWritable(true)
        f.delete()
    }
}

/**
 * パッケージ画像。RetroArch と同じ libretro の画像集（libretro-thumbnails）から取ってくる。
 * 画像集のファイル名は No-Intro の英語名なので、ROM の CRC から libretro-database の DAT で英語名を引く。
 * 取ってきた画像は保存し、次からはネットにつながずに表示する。
 */
object Thumbnails {
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val indexes = mutableMapOf<String, Map<Long, String>>()
    private val missing = mutableSetOf<String>()

    private fun root(ctx: Context) = File(ctx.filesDir, "thumbnails")
    private fun safeName(n: String) = n.replace(Regex("[&*/:`<>?\\\\|\"]"), "_")

    fun memoryCached(key: String): Bitmap? = memory.get(key)

    /** 画像を返す（無ければ取ってくる）。見つからなければ null。メインのスレッド以外で呼ぶ */
    fun load(ctx: Context, sys: GameSystem, rom: RomFile, maxPx: Int): Bitmap? {
        val key = "${sys.id}/${rom.crc}"
        memory.get(key)?.let { return it }
        synchronized(missing) { if (key in missing) return null }
        val dir = File(root(ctx), sys.id)
        val file = File(dir, "${rom.crc.toString(16)}.png")
        if (!file.exists()) {
            val name = index(ctx, sys)[rom.crc] ?: rom.crcNoHeader?.let { index(ctx, sys)[it] }
            val bytes = name?.let { fetch(sys, it) }
            if (bytes == null) {
                synchronized(missing) { missing.add(key) }
                return null
            }
            dir.mkdirs()
            file.writeBytes(bytes)
        }
        val bmp = decode(file, maxPx) ?: return null
        memory.put(key, bmp)
        return bmp
    }

    private fun fetch(sys: GameSystem, name: String): ByteArray? {
        val repo = sys.thumbnailDb.replace(' ', '_')
        val n = Http.enc(safeName(name))
        return try {
            Http.get("https://raw.githubusercontent.com/libretro-thumbnails/$repo/master/Named_Boxarts/$n.png") { s, _ -> s.readBytes() }
                ?: Http.get("https://thumbnails.libretro.com/${Http.enc(sys.thumbnailDb)}/Named_Boxarts/$n.png") { s, _ -> s.readBytes() }
        } catch (_: Exception) {
            null
        }
    }

    private fun decode(f: File, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxPx && o.outHeight / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** CRC → No-Intro の英語名（libretro-database の DAT から作り、保存しておく） */
    private fun index(ctx: Context, sys: GameSystem): Map<Long, String> {
        synchronized(indexes) { indexes[sys.id]?.let { return it } }
        val file = File(root(ctx), "${sys.id}/crc-index.tsv")
        val map = HashMap<Long, String>()
        if (file.exists()) {
            file.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 2) p[0].toLongOrNull(16)?.let { map[it] = p[1] }
            }
        } else {
            for (dir in listOf("metadat/no-intro", "dat")) {
                val text = try {
                    Http.text("https://raw.githubusercontent.com/libretro/libretro-database/master/$dir/${Http.enc(sys.thumbnailDb)}.dat")
                } catch (_: Exception) { null } ?: continue
                parseDat(text, map)
                if (map.isNotEmpty()) break
            }
            if (map.isNotEmpty()) {   // 取れなかったときは保存しない（次にもう一度試す）
                file.parentFile?.mkdirs()
                file.bufferedWriter().use { w -> map.forEach { (k, v) -> w.write("${k.toString(16)}\t$v\n") } }
            }
        }
        synchronized(indexes) { indexes[sys.id] = map }
        return map
    }

    private val gameRe = Regex("game\\s*\\(\\s*name\\s+\"([^\"]+)\"(.*?)\\n\\)", RegexOption.DOT_MATCHES_ALL)
    private val crcRe = Regex("\\bcrc\\s+([0-9A-Fa-f]{8})\\b")

    private fun parseDat(text: String, map: MutableMap<Long, String>) {
        for (g in gameRe.findAll(text.replace("\r\n", "\n"))) {
            for (c in crcRe.findAll(g.groupValues[2])) map.putIfAbsent(c.groupValues[1].toLong(16), g.groupValues[1])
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
