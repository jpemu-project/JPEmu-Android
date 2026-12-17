// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.util.Locale

/**
 * セーブ（バッテリーバックアップ .srm とクイックセーブ .state）の置き場所。
 * Windows 版と同じく「セーブフォルダ\機種の名前（日本語）\ゲームの名前.srm」に置くので、
 * 同じフォルダ（Proton Drive など）を選べば Windows 版とセーブを分け合える。
 * フォルダを選んでいないときは、アプリの中（ほかのアプリからは見えない場所）に置く。
 */
class SaveStore(private val ctx: Context, private val tree: Uri?, private val sys: GameSystem, private val base: String) {

    /** 機種のフォルダの名前（Windows 版の既定の名前と同じ、日本語の機種名） */
    private val systemDirName: String by lazy {
        val conf = Configuration(ctx.resources.configuration).apply { setLocale(Locale.JAPANESE) }
        RomScanner.safe(ctx.createConfigurationContext(conf).getString(sys.nameRes))
    }

    private fun local(ext: String): File {
        val dir = if (ext == "srm") "saves" else "states"
        return File(ctx.filesDir, "$dir/${sys.id}/$base.$ext")
    }

    fun read(ext: String): ByteArray? {
        if (tree != null) {
            val doc = find(ext)
            if (doc != null) return ctx.contentResolver.openInputStream(doc)?.use { it.readBytes() }
            // 選んだフォルダにまだ無ければ、前にアプリの中に保存したものを使う（次に保存するときに、選んだフォルダへ書く）
        }
        return local(ext).takeIf { it.exists() }?.readBytes()
    }

    fun exists(ext: String): Boolean = (tree != null && find(ext) != null) || local(ext).exists()

    fun write(ext: String, data: ByteArray) {
        if (tree != null) {
            val doc = find(ext) ?: create(ext) ?: throw IllegalStateException("cannot create $base.$ext")
            // "wt"：前の中身を消してから書く
            ctx.contentResolver.openOutputStream(doc, "wt")?.use { it.write(data) } ?: throw IllegalStateException("cannot write")
            return
        }
        val f = local(ext)
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    // ---------- 選んだフォルダ（Storage Access Framework） ----------

    private var dirDoc: String? = null

    private fun systemDir(create: Boolean): String? {
        dirDoc?.let { return it }
        val t = tree ?: return null
        val root = RomScanner.rootDocId(t)
        val found = RomScanner.children(ctx, t, root).firstOrNull { it.isDir && it.name == systemDirName }?.docId
        val id = found ?: if (create) {
            DocumentsContract.createDocument(ctx.contentResolver, RomScanner.docUri(t, root), DocumentsContract.Document.MIME_TYPE_DIR, systemDirName)
                ?.let { DocumentsContract.getDocumentId(it) }
        } else null
        dirDoc = id
        return id
    }

    private fun find(ext: String): Uri? {
        val t = tree ?: return null
        val dir = systemDir(false) ?: return null
        val name = "$base.$ext"
        return RomScanner.children(ctx, t, dir).firstOrNull { !it.isDir && it.name == name }?.let { RomScanner.docUri(t, it.docId) }
    }

    private fun create(ext: String): Uri? {
        val t = tree ?: return null
        val dir = systemDir(true) ?: return null
        // 種類を「その他のファイル」にして、拡張子を付け足されないようにする
        return DocumentsContract.createDocument(ctx.contentResolver, RomScanner.docUri(t, dir), "application/octet-stream", "$base.$ext")
    }
}
