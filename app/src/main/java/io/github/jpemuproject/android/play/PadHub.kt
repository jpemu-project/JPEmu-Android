// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

import io.github.jpemuproject.android.data.Pad

/**
 * つないだコントローラーごとの、押しているボタンと、何人目か。
 * 先に押したコントローラーから順に、1人目・2人目…にする。つながりが切れても番号は取っておき、つなぎ直すと同じ番号に戻る。
 * 切れている間に別のコントローラーを使うと、あいた番号をそれに渡す（1台で遊ぶ人が、持ち替えても1人目のままになるように）。
 * 携帯機のように1人用の機種（players が 1）では、どれを使っても1人目になる。
 */
class PadHub(private val players: Int) {

    /** half は、2つで1組のコントローラー（Joy-Con）の左（1）・右（2）。ふつうは 0 */
    class State(val key: String, val half: Int) {
        var keys = 0
        var axes = 0
        var lx = 0f
        var ly = 0f
        var rx = 0f
        var ry = 0f
        /** SELECT＋START を押してから、全部離すまで。この間のボタンはゲームに送らない */
        var menu = false
        var port = -1
            internal set
    }

    private val states = HashMap<Int, State>()                 // 端末がつけた番号（つなぎ直すたびに変わる）→ 状態
    private val owners = Array(players) { mutableSetOf<String>() }   // 何人目か → コントローラーの名前（つなぎ直しても同じ）

    /**
     * key が空のもの（リモコンの十字キーなど、コントローラーではないもの）は、いつも1人目。
     * used は、ボタンを押したか、スティックをはっきり倒したか。まだ番号のないものが used でなければ null
     * （置いてあるだけのコントローラーの、スティックの小さなぶれで番号を取らないように）
     */
    fun state(device: Int, key: String, half: Int = 0, used: Boolean = true): State? {
        states[device]?.let { if (it.port >= 0) return it }
        if (!used) return null
        val s = states.getOrPut(device) { State(key, half) }
        if (s.port < 0) s.port = portOf(s)
        return s
    }

    private fun portOf(s: State): Int {
        if (players == 1 || s.key.isEmpty()) return 0
        owners.indexOfFirst { s.key in it }.let { if (it >= 0) return it }
        fun used(p: Int) = states.values.filter { it.port == p && it.key.isNotEmpty() }
        if (s.half != 0) {
            // Joy-Con の左と右は、合わせて1人分
            for (p in owners.indices) {
                val u = used(p)
                if (u.size == 1 && u[0].half == 3 - s.half) { owners[p] += s.key; return p }
            }
        }
        val free = owners.indices.firstOrNull { used(it).isEmpty() } ?: return -1
        owners[free].clear()
        owners[free] += s.key
        return free
    }

    /** つながりが切れた */
    fun remove(device: Int) { states.remove(device) }

    /** 押しているボタンを、全部離したことにする（番号はそのまま） */
    fun clear() = states.values.forEach { it.keys = 0; it.axes = 0; it.lx = 0f; it.ly = 0f; it.rx = 0f; it.ry = 0f; it.menu = false }

    /** ボタンを押した・離した。メニューを開くときだけ true */
    fun key(s: State, button: Int, down: Boolean, repeat: Boolean = false): Boolean {
        if (down) s.keys = s.keys or (1 shl button) else s.keys = s.keys and (1 shl button).inv()
        // ほかのボタンもいっしょに押しているとき（A＋B＋SELECT＋START でのリセットなど）は、ゲームに任せる
        if (down && !repeat && s.keys or s.axes == MENU) s.menu = true
        // 押したまま開くと、メニューの項目まで押したことになるので、離すのを待つ
        if (s.menu && s.keys == 0) { s.menu = false; return true }
        return false
    }

    fun buttons(port: Int): Int = states.values.filter { it.port == port && !it.menu }.fold(0) { m, s -> m or s.keys or s.axes }

    /** スティックの倒し具合（左の x・y、右の x・y） */
    fun sticks(port: Int): FloatArray {
        val r = FloatArray(4)
        for (s in states.values) if (s.port == port) { r[0] += s.lx; r[1] += s.ly; r[2] += s.rx; r[3] += s.ry }
        return r
    }

    companion object {
        private const val MENU = (1 shl Pad.SELECT) or (1 shl Pad.START)
    }
}
