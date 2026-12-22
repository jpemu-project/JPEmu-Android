// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream

/** 名前を変えて置き換える（同じ名前があれば上書き。途中で止まっても、どちらかは残る）。だめなら例外 */
internal fun File.moveTo(to: File) {
    java.nio.file.Files.move(toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
}

/** ファイルの大きさと更新日時（分からなければ 0） */
data class FileInfo(val size: Long, val time: Long)

/**
 * 選んだ保存先の中の、1つの機種のフォルダ。path は「PSP/SAVEDATA/…」のように / で区切る。
 * 「読めなかった」ときは必ず例外にする。「無い」（null）と取り違えると、空のセーブで上書きしてしまうため。
 */
interface SaveDir {
    /** ファイルの情報。無ければ null */
    fun find(path: String): FileInfo?
    /** roots のフォルダ（"" なら機種のフォルダ）の中（サブフォルダも）にある、全部のファイル */
    fun list(roots: List<String>): Map<String, FileInfo>
    fun open(path: String): InputStream
    /** 書く（あれば上書き）。途中で失敗すると、前の中身は残らない */
    fun write(path: String, from: File)
}

/** Storage Access Framework で選んでもらったフォルダ */
class SafDir(private val ctx: Context, private val tree: Uri, private val name: String) : SaveDir {
    private val dirs = HashMap<String, String>()       // フォルダの path → docId

    private fun kids(docId: String) = RomScanner.childrenOrThrow(ctx, tree, docId)

    private fun <T> safely(block: () -> T): T = try { block() } catch (e: Exception) { dirs.clear(); throw e }

    /** 機種のフォルダの中の、サブフォルダ（"" なら機種のフォルダ） */
    private fun dir(path: String, create: Boolean): String? {
        dirs[path]?.let { return it }
        val parent = if (path.isEmpty()) RomScanner.rootDocId(tree) else dir(path.substringBeforeLast('/', ""), create) ?: return null
        val n = if (path.isEmpty()) name else path.substringAfterLast('/')
        val id = kids(parent).firstOrNull { it.isDir && it.name == n }?.docId
            ?: if (create) make(parent, DocumentsContract.Document.MIME_TYPE_DIR, n) else return null
        dirs[path] = id
        return id
    }

    private fun make(parent: String, mime: String, n: String): String =
        DocumentsContract.createDocument(ctx.contentResolver, RomScanner.docUri(tree, parent), mime, n)
            ?.let { DocumentsContract.getDocumentId(it) } ?: throw IllegalStateException("cannot create $n")

    private fun file(path: String): DocFile? {
        val d = dir(path.substringBeforeLast('/', ""), false) ?: return null
        val n = path.substringAfterLast('/')
        return kids(d).firstOrNull { !it.isDir && it.name == n }
    }

    override fun find(path: String): FileInfo? = safely { file(path)?.let { FileInfo(it.size, it.lastModified) } }

    override fun list(roots: List<String>): Map<String, FileInfo> = safely {
        val out = HashMap<String, FileInfo>()
        fun walk(id: String, path: String, depth: Int) {
            for (f in kids(id)) {
                val p = if (path.isEmpty()) f.name else "$path/${f.name}"
                if (!f.isDir) out[p] = FileInfo(f.size, f.lastModified)
                else if (depth < 12) { dirs[p] = f.docId; walk(f.docId, p, depth + 1) }
            }
        }
        for (r in roots) dir(r, false)?.let { walk(it, r, 0) }
        out
    }

    override fun open(path: String): InputStream = safely {
        val f = file(path) ?: throw IllegalStateException("not found: $path")
        ctx.contentResolver.openInputStream(RomScanner.docUri(tree, f.docId)) ?: throw IllegalStateException("cannot open $path")
    }

    override fun write(path: String, from: File): Unit = safely {
        // 種類を「その他のファイル」にして、拡張子を付け足されないようにする
        val id = file(path)?.docId ?: make(dir(path.substringBeforeLast('/', ""), true)!!, "application/octet-stream", path.substringAfterLast('/'))
        // "wt"：前の中身を消してから書く
        val out = ctx.contentResolver.openOutputStream(RomScanner.docUri(tree, id), "wt") ?: throw IllegalStateException("cannot write $path")
        out.use { o -> from.inputStream().use { it.copyTo(o, 1 shl 16) } }
    }
}
