// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

/** フォルダの中の1つのファイル（Storage Access Framework の文書） */
data class DocFile(
    val docId: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val lastModified: Long,
)

/** ROM のファイル。ZIP のときは innerName に中のファイル名が入る */
data class RomFile(
    val docId: String,
    val name: String,
    val size: Long,
    val lastModified: Long,
    val crc: Long,
    val crcNoHeader: Long?,          // ヘッダーを除いた CRC。CRC で見分けない機種では、代わりにゲームの記号（GameCode）
    val innerName: String?,
)

/**
 * 選んでもらったフォルダ（ツリー）の中を見て、ROM の CRC32 を計算する。
 * 前回から変わっていないファイルは、保存しておいた CRC を使う。
 */
object RomScanner {
    /** ZIP の中のファイル名の文字コード（UTF-8 の印が無い ZIP は、日本で作られたものが多いので Shift_JIS として読む） */
    val ZIP_NAMES: java.nio.charset.Charset = java.nio.charset.Charset.forName("windows-31j")

    /** フォルダの中。読めなければ空（読めないことと空を分けたいときは childrenOrThrow） */
    fun children(ctx: Context, tree: Uri, docId: String): List<DocFile> =
        try { childrenOrThrow(ctx, tree, docId) } catch (_: Exception) { emptyList() }

    /** フォルダの中。読めなければ例外 */
    fun childrenOrThrow(ctx: Context, tree: Uri, docId: String): List<DocFile> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        // クラウドのフォルダは、一覧を取り寄せている途中だと、一部だけを返すことがある。そろうまで待つ
        repeat(20) {
            val out = mutableListOf<DocFile>()
            val more = (ctx.contentResolver.query(uri, cols, null, null, null) ?: throw IllegalStateException("cannot list")).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        DocFile(
                            docId = c.getString(0),
                            name = c.getString(1) ?: "",
                            isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                            size = if (c.isNull(3)) 0 else c.getLong(3),
                            lastModified = if (c.isNull(4)) 0 else c.getLong(4),
                        )
                    )
                }
                c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING, false) == true
            }
            if (!more) return out
            Thread.sleep(500)
        }
        throw IllegalStateException("still loading")
    }

    fun rootDocId(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree)

    fun docUri(tree: Uri, docId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)

    /** フォルダの中（サブフォルダも3段まで）の、この機種の拡張子のファイル。ほかの機種のフォルダは読まない（RomFolders） */
    fun listRoms(ctx: Context, tree: Uri, folderDocId: String, sys: GameSystem): List<DocFile> {
        val out = mutableListOf<DocFile>()
        fun walk(id: String, depth: Int) {
            val list = children(ctx, tree, id)
            val dirs = if (depth < 3) list.filter { it.isDir } else emptyList()
            val read = RomFolders.toRead(sys, if (depth == 0) id.substringAfter(':').substringAfterLast('/') else null, dirs.map { it.name })
            for (f in list) {
                if (f.isDir) { if (depth < 3 && f.name in read) walk(f.docId, depth + 1) }
                else if (sys.acceptsExtension(f.name)) out.add(f)
            }
        }
        walk(folderDocId, 0)
        return out
    }

    /** ROM の CRC（機種によっては、ゲームの記号）を調べる。ZIP なら中のこの機種の ROM（いくつもあれば一番大きいもの） */
    fun compute(ctx: Context, tree: Uri, f: DocFile, sys: GameSystem): RomFile? {
        if (sys.byCode) return computeCode(ctx, tree, f, sys)
        val input = ctx.contentResolver.openInputStream(docUri(tree, f.docId)) ?: return null
        input.use { s ->
            if (!f.name.endsWith(".zip", ignoreCase = true)) {
                val (crc, noHeader, _) = crc(s)
                return RomFile(f.docId, f.name, f.size, f.lastModified, crc, noHeader, null)
            }
            val zip = ZipInputStream(s.buffered(1 shl 16), ZIP_NAMES)
            var best: Triple<String, Pair<Long, Long?>, Long>? = null       // 名前, CRC, 大きさ
            var bestAny: Triple<String, Pair<Long, Long?>, Long>? = null
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val inner = e.name.substringAfterLast('/')
                val ext = inner.substringAfterLast('.', "").lowercase()
                val (crc, noHeader, size) = crc(zip)
                val t = Triple(e.name, crc to noHeader, size)
                if (ext in sys.extensions && (best == null || size > best.third)) best = t
                if (bestAny == null || size > bestAny.third) bestAny = t
            }
            val pick = best ?: bestAny ?: return null
            return RomFile(f.docId, f.name, f.size, f.lastModified, pick.second.first, pick.second.second, pick.first)
        }
    }

    /**
     * 大きなゲーム（DS や CD など）は、全部を読んで CRC を計算すると時間がかかるので、先頭だけを読んでゲームの記号を探す。
     * 記号が読めないもの（圧縮した CHD など）は、ファイルの名前（英語の正式な名前なら見つかる）で探す。
     */
    private fun computeCode(ctx: Context, tree: Uri, f: DocFile, sys: GameSystem): RomFile? {
        fun open(id: String) = ctx.contentResolver.openInputStream(docUri(tree, id))
        val ext = f.name.substringAfterLast('.', "").lowercase()
        var code: Long? = null
        if (ext == "zip") {
            open(f.docId)?.use { s ->
                val zip = ZipInputStream(s.buffered(1 shl 16), ZIP_NAMES)
                while (code == null) {
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory) code = GameCode.find(sys.id, head(zip))
                }
            }
        } else {
            // CD の目次（.cue・.gdi など）なら、書いてあるファイルのほうを読む
            val targets = if (DiscFiles.isSheet(f.name)) {
                val names = open(f.docId)?.use { DiscFiles.namesIn(f.name, DiscFiles.decode(it.readBytes())) } ?: emptyList()
                val near = children(ctx, tree, parentOf(ctx, tree, f.docId))
                names.mapNotNull { n -> near.firstOrNull { it.name.equals(n, ignoreCase = true) }?.docId }
            } else listOf(f.docId)
            for (id in targets) {
                code = open(id)?.use { GameCode.find(sys.id, head(it)) }
                if (code != null) break
            }
        }
        val name = GameCode.ofName(f.name.substringBeforeLast('.'))
        // 画像を保存するときの名前になるので、同じゲームなら同じ数、違うゲームなら違う数にする
        return RomFile(f.docId, f.name, f.size, f.lastModified, name, code, null)
    }

    /** 先頭の 4MB まで */
    private fun head(s: InputStream): ByteArray {
        val buf = ByteArray(4 shl 20)
        val n = readAtLeast(s, buf, buf.size)
        return if (n == buf.size) buf else buf.copyOf(n)
    }

    /** そのファイルが入っているフォルダ */
    fun parentOf(ctx: Context, tree: Uri, docId: String): String {
        val path = try { DocumentsContract.findDocumentPath(ctx.contentResolver, docUri(tree, docId))?.path } catch (_: Exception) { null }
        return path?.getOrNull(path.size - 2) ?: docId.substringBeforeLast('/', rootDocId(tree))
    }

    /**
     * ファイル全体の CRC32 と、16バイトのヘッダー（iNES "NES\x1A"）を除いた CRC32 を同時に計算する。
     * ディスクシステムのディスクは、2つ目がゲームの記号になる。
     * 返す値：(全体, ヘッダーを除いたもの, 大きさ)
     */
    fun crc(s: InputStream): Triple<Long, Long?, Long> {
        val full = CRC32()
        var noHeader: CRC32? = null
        val buf = ByteArray(1 shl 16)
        var total = 0L
        var n = readAtLeast(s, buf, 64)
        val fds = GameCode.find("fds", buf.copyOf(maxOf(n, 0)))
        if (n > 0) {
            full.update(buf, 0, n)
            total += n
            if (n >= 16 && buf[3] == 0x1A.toByte() &&
                buf[0] == 'N'.code.toByte() && buf[1] == 'E'.code.toByte() && buf[2] == 'S'.code.toByte()
            ) {
                noHeader = CRC32().apply { update(buf, 16, n - 16) }
            }
        }
        while (true) {
            n = s.read(buf)
            if (n <= 0) break
            full.update(buf, 0, n)
            noHeader?.update(buf, 0, n)
            total += n
        }
        return Triple(full.value, fds ?: noHeader?.value, total)
    }

    private fun readAtLeast(s: InputStream, buf: ByteArray, min: Int): Int {
        var n = 0
        while (n < min) {
            val r = s.read(buf, n, buf.size - n)
            if (r <= 0) break
            n += r
        }
        return n
    }

    /** ファイル名に使えない文字を置き換える */
    fun safe(name: String): String =
        name.map { if (it == '/' || it == '\\' || it == ':' || it == '*' || it == '?' || it == '"' || it == '<' || it == '>' || it == '|' || it < ' ') '_' else it }
            .joinToString("").ifBlank { "_" }
}
