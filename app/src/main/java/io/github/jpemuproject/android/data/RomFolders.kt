package io.github.jpemuproject.android.data

/**
 * 選んだフォルダの中の、どのサブフォルダを読むか。
 * ZIP は名前だけでは機種が分からないので、機種ごとのフォルダをまとめた1つ上のフォルダ（rom など）を選ぶと、
 * ほかの機種のゲームまで一覧に入ってしまう。フォルダの名前で見分ける。
 */
object RomFolders {
    /** 大文字・小文字、全角・半角、空白・記号を区別しない形 */
    private fun plain(s: String) =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).lowercase().filter { it.isLetterOrDigit() || it == 'ー' }

    private val owners: Map<String, List<GameSystem>> by lazy {
        Systems.all.flatMap { s -> (s.folders + s.id).map { plain(it) to s } }.groupBy({ it.first }, { it.second })
    }

    private fun isOf(sys: GameSystem, name: String) = owners[plain(name)]?.any { it.id == sys.id } == true

    /** ほかの機種のフォルダか。その機種のゲームをこの機種でも遊べるとき（カラーの中の gb）は、ほかの機種とみなさない */
    private fun isOther(sys: GameSystem, name: String): Boolean {
        val o = owners[plain(name)] ?: return false
        return o.none { it.id == sys.id || sys.extensions.containsAll(it.extensions) }
    }

    /** root は選んだフォルダの名前（その中のサブフォルダを見ているときは null） */
    fun toRead(sys: GameSystem, root: String?, dirs: List<String>): Set<String> {
        // まとめのフォルダを選んでいて、その中にこの機種のフォルダがあれば、それだけを読む
        if (root != null && !isOf(sys, root)) {
            val own = dirs.filter { isOf(sys, it) }
            if (own.isNotEmpty()) return own.toSet()
        }
        return dirs.filterNot { isOther(sys, it) }.toSet()
    }
}
