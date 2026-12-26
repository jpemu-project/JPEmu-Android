// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.content.res.Configuration
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * セーブ（バッテリーバックアップ .srm、カートリッジの時計 .rtc、クイックセーブ .state）の置き場所。
 * Windows 版と同じく「セーブフォルダ\機種の名前（日本語）\ゲームの名前.srm」に置くので、
 * 同じフォルダ（Proton Drive など）を選べば Windows 版とセーブを分け合える。
 * フォルダを選んでいないとき（remote が null）は、アプリの中（ほかのアプリからは見えない場所）に置く。
 *
 * 選んだフォルダには直接上書きするしかなく、途中で止まると前の中身も新しい中身も無くなる。
 * そこで、先にアプリの中（pending）に書いておき、フォルダに書き終わったら消す。残っていれば、次に読むときにそれを使う。
 */
class SaveStore(private val filesDir: File, private val remote: SaveDir?, private val sysId: String, private val base: String) {

    private fun keep(files: List<SaveBackup.Old>) = SaveBackup(File(filesDir, "saves-old/$sysId")).keep(files)
    /** 最後に読むか書くかした、選んだフォルダのセーブの中身。これと違うものがあれば、ほかの端末（PC など）が書いたもの */
    private val seen = HashMap<String, ByteArray>()

    private fun local(ext: String) = File(filesDir, "${if (ext == "state") "states" else "saves"}/$sysId/$base.$ext")
    private fun pending(ext: String) = File(filesDir, "pending/$sysId/$base.$ext")
    /** pending を書く前に、選んだフォルダにあったものの CRC。日時だけが変わったときに、ほかの端末が書いたものと間違えないため */
    private fun was(ext: String) = File(filesDir, "pending/$sysId/$base.$ext.was")
    private fun isOld(ext: String, crc: Long) = was(ext).let { it.exists() && it.readText() == crc.toString() }

    /** セーブを to に写す。無ければ false。読めなければ例外 */
    fun read(ext: String, to: File): Boolean {
        val from = source(ext) ?: return false
        from.open().use { i -> to.outputStream().use { i.copyTo(it, 1 shl 16) } }
        return true
    }

    /** 小さいセーブを読む。無ければ null。読めなければ例外 */
    fun read(ext: String): ByteArray? {
        val data = source(ext)?.open?.invoke()?.use { it.readBytes() }
        // 書き終わらなかったものを読んだときは、フォルダの中身とは違う
        if (data != null && remote != null && !pending(ext).exists()) seen[ext] = data
        return data
    }

    /** read で読まれるセーブの日時。無ければ null、日時が分からなければ 0。読めなければ例外 */
    fun time(ext: String): Long? = source(ext)?.time

    private class Source(val time: Long, val open: () -> java.io.InputStream)

    private fun source(ext: String): Source? {
        if (remote != null) {
            val name = "$base.$ext"
            val doc = remote.find(name)
            val p = pending(ext)
            if (p.exists()) {
                // 前に書き終わらなかったもの。そのあとで（Windows 版などが）最後まで書いたものがあれば、そちらを使う
                if (doc == null || doc.size < p.length() || doc.time < p.lastModified() ||
                    ext in SMALL && was(ext).exists() && isOld(ext, crcOf(remote.open(name)))) return Source(p.lastModified()) { p.inputStream() }
                keepPending(ext, p)
                p.delete()
                was(ext).delete()
            }
            if (doc != null) return Source(doc.time) { remote.open(name) }
            // 選んだフォルダにまだ無ければ、前にアプリの中に保存したものを使う（次に保存するときに、選んだフォルダへ書く）
        }
        return local(ext).takeIf { it.exists() }?.let { f -> Source(f.lastModified()) { f.inputStream() } }
    }

    /** 使わなかった、スマホのほうのセーブを残す（クイックセーブは大きいので残さない） */
    private fun keepPending(ext: String, p: File) {
        val name = "$base.$ext"
        // 保存先を先に開く（開けないときに、p を開いたままにしない）
        if (ext in SMALL && !remote!!.open(name).use { isStartOf(p.inputStream(), it) }) keep(listOf(SaveBackup.Old(name, p.lastModified()) { p.inputStream() }))
    }

    /** 選んだフォルダに書く。知らないうちにほかの端末が書いたセーブがあれば、上書きする前に残す */
    private fun commit(ext: String, from: File) {
        val name = "$base.$ext"
        val doc = if (ext in SMALL) remote!!.find(name) else null
        if (doc != null) {
            val old = remote!!.open(name).use { it.readBytes() }
            val crc = crcOf(old.inputStream())
            if (seen[ext]?.contentEquals(old) != true && !isOld(ext, crc) && !isStartOf(old.inputStream(), from.inputStream())) keep(listOf(SaveBackup.Old(name, doc.time) { old.inputStream() }))
            was(ext).writeText(crc.toString())
        }
        remote!!.write(name, from)
        if (ext in SMALL) seen[ext] = from.readBytes()
        from.delete()
        was(ext).delete()
    }

    /** 書き途中のファイルを置く場所（write に渡す） */
    fun temp(): File = File(filesDir, "pending").let { it.mkdirs(); File.createTempFile("save", ".part", it) }

    fun write(ext: String, data: ByteArray) {
        val t = temp()
        try {
            FileOutputStream(t).use { it.write(data); it.fd.sync() }
            write(ext, t)
        } finally { t.delete() }
    }

    /** temp() に書いたものを保存する（t は無くなる） */
    fun write(ext: String, t: File) {
        stage(ext, t)
        if (remote != null) commit(ext, pending(ext))
    }

    /** アプリの中にだけ書く。選んだフォルダがあれば、あとで commit するもの（pending）になる（t は無くなる） */
    internal fun stage(ext: String, t: File) {
        val to = if (remote == null) local(ext) else pending(ext)
        to.parentFile?.mkdirs()
        if (remote != null && !to.exists()) {
            was(ext).delete()
            seen[ext]?.let { was(ext).writeText(crcOf(it.inputStream()).toString()) }
        }
        t.moveTo(to)
    }

    /** files（拡張子とファイル）に入れ替える前に、いまのセーブを組ごと残す。全部同じ中身なら残さない。選んだフォルダを読めなければ例外 */
    internal fun keepNow(files: Map<String, File>) {
        val now = files.keys.mapNotNull { ext -> read(ext)?.let { data -> ext to data } }
        if (now.all { (ext, data) -> data.contentEquals(files[ext]!!.readBytes()) }) return
        keep(now.map { (ext, data) ->
            val time = pending(ext).takeIf { remote != null && it.exists() }?.lastModified() ?: remote?.find("$base.$ext")?.time ?: local(ext).lastModified()
            SaveBackup.Old("$base.$ext", time) { data.inputStream() }
        })
    }

    /** stage したものを、選んだフォルダに書く。書けなければ false（pending に残り、次に始めたときに使う） */
    internal fun send(exts: Collection<String>): Boolean {
        if (remote == null) return true
        var ok = true
        for (ext in exts) try { commit(ext, pending(ext)) } catch (_: Exception) { ok = false }
        return ok
    }

    /** 前に書き終わらなかったものがあれば、選んだフォルダに書く。だめでも、次の機会まで残る */
    fun flush() {
        if (remote == null) return
        for (ext in listOf("srm", "rtc", "state")) {
            val p = pending(ext)
            if (!p.exists()) continue
            source(ext)                            // 要らなくなったものなら、ここで消える
            if (p.exists()) commit(ext, p)
        }
    }

    companion object {
        /** クイックセーブ（大きい）ではない、ゲームのセーブの拡張子 */
        val SMALL = setOf("srm", "rtc")

        /** 機種のフォルダの名前（Windows 版の既定の名前と同じ、日本語の機種名） */
        fun dirName(ctx: Context, sys: GameSystem): String {
            val conf = Configuration(ctx.resources.configuration).apply { setLocale(Locale.JAPANESE) }
            return RomScanner.safe(ctx.createConfigurationContext(conf).getString(sys.nameRes))
        }

        /** 書き途中で止まった、使えないファイルを消す（ゲームを始めるときに呼ぶ） */
        fun clean(filesDir: File) {
            File(filesDir, "pending").listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
        }
    }
}
