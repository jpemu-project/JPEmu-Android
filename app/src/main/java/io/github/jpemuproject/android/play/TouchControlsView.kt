// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import io.github.jpemuproject.android.data.Pad
import io.github.jpemuproject.android.data.PadColor
import io.github.jpemuproject.android.data.PadLayout
import io.github.jpemuproject.android.look.Skin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/**
 * 画面の上に重ねるタッチボタン（左に十字キー、右にボタン、下にセレクト・スタート、上に L・R とメニュー）。
 * N64 では、本物と同じく十字キーとアナログスティック（指でなぞる丸）、C ボタン、Z を出し、A・B・C・START に本物の色を付ける。
 * バーチャルボーイでは、右にも十字キーを出し、A・B はその上に置く（ワンダースワンの縦画面も同じ）。ワンダースワンの横画面では、左に十字キーを2つ並べる。
 * プレイステーションなどでは、左に十字キーとスティックの両方を並べ、右にもスティックを出す。
 * DS のように画面にさわって遊ぶ機種では、ゲームの画面の中の指の位置を onTouch に渡す。
 * いくつもの指で同時に押せる。押しているボタンが変わるたびに onMask を呼ぶ。
 */
@SuppressLint("ViewConstructor")
class TouchControlsView(
    context: Context,
    private val layout: PadLayout,
    private val skin: Skin,
    private val onMask: (Int) -> Unit,
    private val onMenu: () -> Unit,
    private val onStick: (Float, Float) -> Unit = { _, _ -> },
    private val onStick2: (Float, Float) -> Unit = { _, _ -> },
    private val onTouch: ((Float, Float, Boolean) -> Unit)? = null,     // ゲームの画面の中の位置（-1〜1）と、さわっているか
) : View(context) {

    private class Btn(val id: Int, val label: String, val round: Boolean, val color: Int = 0) {
        val rect = RectF()
        var cx = 0f
        var cy = 0f
        var r = 0f
        fun hit(x: Float, y: Float, slack: Float): Boolean =
            if (round) hypot(x - cx, y - cy) <= r + slack
            else x >= rect.left - slack && x <= rect.right + slack && y >= rect.top - slack && y <= rect.bottom + slack
    }

    private val buttons = mutableListOf<Btn>()
    private val menuBtn = Btn(-1, "≡", false)
    /** 十字キー。ids は上・下・左・右のボタン番号、label は真ん中に出す文字 */
    private class Cross(val ids: List<Int>, val cx: Float, val cy: Float, val r: Float, val label: String = "")

    /** スティック。x・y は倒し具合（-1〜1、右・下がプラス） */
    private class Stick(val color: Int, val send: (Float, Float) -> Unit) {
        var cx = 0f
        var cy = 0f
        var r = 0f
        var pointer = -1
        var x = 0f
        var y = 0f
    }

    private val crosses = mutableListOf<Cross>()
    private val sticks = listOfNotNull(
        if (layout.stick || layout.both) Stick(0, onStick) else null,
        if (layout.stick2) Stick(layout.stick2Color, onStick2) else null,
    )
    private var cX = 0f                     // C ボタン4つの真ん中
    private var cY = 0f
    private var touchPointer = -1
    private var mask = 0
    private val pointers = HashMap<Int, Pair<Float, Float>>()
    private var menuPointer = -1

    // スキンの地の上に置くので、その上で見える色（明るい地には暗い色、暗い地には明るい色）をうすく重ねる
    private fun tone(a: Int) = Skin.alpha(skin.control, a / 255f)
    private val faint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(26) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(42) }
    private val fillOn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(115) }
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(105); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(220); textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    /** 枠の外側の四角（左右の空きを決める）。メニューのボタンは枠の下の欄にあり、枠の方で描く */
    private val bezel = RectF()

    private val screen = RectF()

    fun setBezel(outer: RectF, menu: RectF, screen: RectF) {
        if (bezel == outer && menuBtn.rect == menu && this.screen == screen) return
        this.screen.set(screen)
        bezel.set(outer)
        menuBtn.rect.set(menu)
        if (width > 0) { relayout(width, height); invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = relayout(w, h)

    private fun relayout(w: Int, h: Int) {
        buttons.clear()
        crosses.clear()
        val d = min(w, h) * 0.14f            // ボタン1つの大きさ
        val r = d * 0.5f

        // 十字キー（白い枠の左右の空きに収まる大きさにする）
        val side = if (bezel.isEmpty) (w - h * 4f / 3f) / 2f else bezel.left
        var dpadR = if (side > d * 2f) minOf(d * 1.45f, (side - d * 0.3f) / 2f) else d * 1.45f
        val dpadX = d * 0.15f + dpadR
        var dpadY = h - d * 0.45f - dpadR

        val fx = w - d * 0.15f - dpadR
        val pw = minOf(d * 1.3f, dpadR * 2f)
        val ph = d * 0.5f
        val py = dpadY - dpadR * 1.3f - ph

        // 左：十字キーかスティック。2つあるときは、上・セレクト・下 の順に並べる
        val dpad = listOf(Pad.UP, Pad.DOWN, Pad.LEFT, Pad.RIGHT)
        var fy = dpadY                       // 右のボタンの並びの真ん中
        var sy = py                          // セレクト・スタートの高さ
        if (layout.both || layout.dpad2Left) {
            val most = dpadR
            val top = d * 1f
            val bottom = h - d * 0.3f
            val gap = d * 0.15f
            val mid = if (layout.select != null || layout.stick2) ph + gap * 2 else gap * 1.5f
            // N64 はスティックが主役なので、大きめにする
            val sum = (bottom - top - mid) / 2f
            val r1 = minOf(most, sum * if (layout.cButtons) 0.42f else 0.5f)
            val r2 = minOf(most, sum - r1)
            val y1 = top + r1
            val y2 = bottom - r2
            when {
                layout.dpad2Left -> {
                    crosses.add(Cross(layout.dpad2!!, dpadX, y1, r1, "Y"))
                    crosses.add(Cross(dpad, dpadX, y2, r2, "X"))
                }
                layout.stickTop -> { sticks[0].cx = dpadX; sticks[0].cy = y1; sticks[0].r = r1; crosses.add(Cross(dpad, dpadX, y2, r2)) }
                else -> { crosses.add(Cross(dpad, dpadX, y1, r1)); sticks[0].cx = dpadX; sticks[0].cy = y2; sticks[0].r = r2 }
            }
            if (layout.stick2) {
                // 右も同じ形に、ボタン・スタート・スティック の順に並べる
                sy = (y1 + r1 + y2 - r2) / 2 - ph / 2
                sticks[1].cx = fx; sticks[1].cy = y2; sticks[1].r = r2
                fy = y1
                dpadR = r1
            } else if (layout.select != null) {
                sy = (y1 + r1 + y2 - r2) / 2 - ph / 2
            }
        } else {
            if (layout.stick) { sticks[0].cx = dpadX; sticks[0].cy = dpadY; sticks[0].r = dpadR } else crosses.add(Cross(dpad, dpadX, dpadY, dpadR, layout.dpadNames.first))
        }

        // 右のボタン
        val offsets: List<Pair<Float, Float>> = when (layout.face.size) {
            6 -> listOf(                                                        // 下の段 A B C、上の段 X Y Z
                -d * 0.98f to d * 0.76f, 0f to d * 0.5f, d * 0.98f to d * 0.24f,
                -d * 0.98f to -d * 0.3f, 0f to -d * 0.56f, d * 0.98f to -d * 0.82f,
            )
            4 -> listOf(-d to 0f, 0f to -d, 0f to d, d to 0f)                  // Y, X, B, A（ひし形）
            3 -> listOf(-d * 1.1f to d * 0.35f, 0f to 0f, d * 1.1f to -d * 0.35f)
            else -> listOf(-d * 0.62f to d * 0.38f, d * 0.62f to -d * 0.38f)   // B（左下）, A（右上）
        }
        val k = dpadR / (d * 1.45f)          // 十字キーを小さくしたときは、右のボタンも同じだけ小さくする
        if (layout.dpad2 != null && !layout.dpad2Left) {
            crosses.add(Cross(layout.dpad2, fx, dpadY, dpadR, layout.dpadNames.second))
            // バーチャルボーイ：右の十字キーと START の上に、B・A を並べる
            val by = dpadY - dpadR * 1.3f - d * 1.2f
            layout.face.forEachIndexed { i, f ->
                buttons.add(Btn(f.id, f.label, true).apply { cx = fx + (if (i == 0) -d else d) * 0.62f * k; cy = by + (if (i == 0) d else -d) * 0.12f; this.r = r * k })
            }
        } else if (layout.cButtons) {
            // N64：左下に B・A、右上に C ボタンの小さなひし形
            val ab = listOf(-d * 1.12f to -d * 0.24f, -d * 0.46f to d * 0.62f)
            layout.face.forEachIndexed { i, f ->
                val (ox, oy) = ab.getOrElse(i) { 0f to 0f }
                buttons.add(Btn(f.id, f.label, true, f.color).apply { cx = fx + ox * k; cy = fy + oy * k; this.r = r * k })
            }
            val ccx = fx + d * 0.45f * k
            val ccy = fy - d * 0.75f * k
            val o = d * 0.62f * k
            cX = ccx
            cY = ccy
            listOf(Triple(Pad.C_UP, "▲", 0f to -o), Triple(Pad.C_DOWN, "▼", 0f to o), Triple(Pad.C_LEFT, "◀", -o to 0f), Triple(Pad.C_RIGHT, "▶", o to 0f)).forEach { (id, label, off) ->
                buttons.add(Btn(id, label, true, PadColor.YELLOW).apply { cx = ccx + off.first; cy = ccy + off.second; this.r = d * 0.32f * k })
            }
        } else {
            layout.face.forEachIndexed { i, f ->
                val (ox, oy) = f.x?.let { it * d to f.y * d } ?: offsets.getOrElse(i) { 0f to 0f }
                buttons.add(Btn(f.id, f.label, !f.pill, f.color).apply {
                    cx = fx + ox * k
                    cy = fy + oy * k
                    this.r = r * f.size * (if (layout.face.size == 6 && f.x == null) 0.9f else 1.05f) * k
                    if (f.pill) rect.set(cx - d * 0.46f * k, cy - ph / 2, cx + d * 0.46f * k, cy + ph / 2)
                })
            }
        }

        // セレクト・スタート（十字キーと右のボタンの、それぞれ上）。L3・R3 があれば、外側に並べる
        val startY = if (layout.stick2) sy else py
        if (layout.l3r3) {
            val sw = d * 1.15f
            val tw = d * 0.75f
            val g = d * 0.12f
            val x0 = dpadX - (sw + tw + g) / 2
            buttons.add(Btn(14, "L3", false).apply { rect.set(x0, sy, x0 + tw, sy + ph) })
            layout.select?.let { buttons.add(Btn(Pad.SELECT, it, false).apply { rect.set(x0 + tw + g, sy, x0 + tw + g + sw, sy + ph) }) }
            val x1 = fx - (sw + tw + g) / 2
            layout.start?.let { buttons.add(Btn(Pad.START, it, false).apply { rect.set(x1, sy, x1 + sw, sy + ph) }) }
            buttons.add(Btn(15, "R3", false).apply { rect.set(x1 + sw + g, sy, x1 + sw + g + tw, sy + ph) })
        } else {
            layout.start?.let { buttons.add(Btn(Pad.START, it, false, if (layout.cButtons) PadColor.RED else 0).apply { rect.set(fx - pw / 2, startY, fx + pw / 2, startY + ph) }) }
            layout.select?.let { buttons.add(Btn(Pad.SELECT, it, false).apply { rect.set(dpadX - pw / 2, sy, dpadX + pw / 2, sy + ph) }) }
        }

        // L・R（上の両はし。L2・R2 があれば外側に並べる）
        if (layout.shoulders.isNotEmpty()) {
            val two = layout.shoulders.size >= 4 || layout.z
            val lw = if (two) minOf(d * 1.6f, (side - d * 0.6f) / 2f) else d * 1.6f
            val lh = d * 0.6f
            layout.shoulders.forEachIndexed { i, f ->
                if (f.label.isEmpty()) return@forEachIndexed       // 片側にだけあるボタンのための空き
                val x = d * 0.3f + if (two && i < 2 && !layout.z) lw + d * 0.15f else 0f       // 画面のはしからの位置
                val left = if (i % 2 == 0) x else w - x - lw
                buttons.add(Btn(f.id, f.label, false).apply { rect.set(left, d * 0.25f, left + lw, d * 0.25f + lh) })
            }
            // Z（L のとなり。N64 では左手の人さし指で押す）
            if (layout.z) buttons.add(Btn(Pad.Z, "Z", false).apply { rect.set(d * 0.45f + lw, d * 0.25f, d * 0.45f + lw * 2, d * 0.25f + lh) })
        }

        // メニュー（枠がないときだけ、上の真ん中）
        if (bezel.isEmpty) menuBtn.rect.set(w / 2f - d * 0.55f, d * 0.15f, w / 2f + d * 0.55f, d * 0.15f + d * 0.5f)
        text.textSize = d * 0.32f
    }

    override fun onDraw(canvas: Canvas) {
        sticks.forEach { drawStick(canvas, it) }
        crosses.forEach { drawDpad(canvas, it) }
        for (b in buttons) {
            val on = mask and (1 shl b.id) != 0
            if (b.round) {
                if (b.color != 0) canvas.drawCircle(b.cx, b.cy, b.r, tint.apply { color = b.color })
                if (b.color == 0 || on) canvas.drawCircle(b.cx, b.cy, b.r, if (on) fillOn else fill)
                canvas.drawCircle(b.cx, b.cy, b.r, stroke)
                canvas.drawText(b.label, b.cx, b.cy + text.textSize * 0.36f, text)
            } else {
                if (b.color != 0) { val rr = skin.radius(b.rect.height() / 2); canvas.drawRoundRect(b.rect, rr, rr, tint.apply { color = b.color }) }
                drawPill(canvas, b.rect, on, b.label)
            }
        }
        if (layout.cButtons) canvas.drawText("C", cX, cY + text.textSize * 0.36f, text)
        if (bezel.isEmpty) drawPill(canvas, menuBtn.rect, menuPointer >= 0, menuBtn.label)
        else if (menuPointer >= 0) { val rr = skin.radius(menuBtn.rect.height() / 2); canvas.drawRoundRect(menuBtn.rect, rr, rr, fill) }
    }

    /** アナログスティック：うすい丸の台の上に、指の向きに動くつまみを描く */
    private fun drawStick(canvas: Canvas, s: Stick) {
        canvas.drawCircle(s.cx, s.cy, s.r, faint)
        canvas.drawCircle(s.cx, s.cy, s.r, stroke)
        val kx = s.cx + s.x * s.r * 0.55f
        val ky = s.cy + s.y * s.r * 0.55f
        if (s.color != 0) canvas.drawCircle(kx, ky, s.r * 0.45f, tint.apply { color = s.color })
        if (s.color == 0 || s.pointer >= 0) canvas.drawCircle(kx, ky, s.r * 0.45f, if (s.pointer >= 0) fillOn else fill)
        canvas.drawCircle(kx, ky, s.r * 0.45f, stroke)
        if (s.color != 0) canvas.drawText("C", kx, ky + text.textSize * 0.36f, text)      // ゲームキューブの C スティック
    }

    private fun drawDpad(canvas: Canvas, c: Cross) {
        val (idUp, idDown, idLeft, idRight) = c.ids
        val dpadX = c.cx
        val dpadY = c.cy
        val dpadR = c.r
        val up = mask and (1 shl idUp) != 0
        val down = mask and (1 shl idDown) != 0
        val left = mask and (1 shl idLeft) != 0
        val right = mask and (1 shl idRight) != 0
        // うすい丸の上に十字を描き、押している向きを明るくする
        val arm = dpadR * 0.33f
        val len = dpadR * 0.95f
        canvas.drawCircle(dpadX, dpadY, dpadR, faint)
        // 縦と横の棒を1つの形にまとめて描く（重なった真ん中が濃くならないように）
        val cross = Path().apply {
            addRoundRect(dpadX - arm, dpadY - len, dpadX + arm, dpadY + len, 10f, 10f, Path.Direction.CW)
            op(Path().apply { addRoundRect(dpadX - len, dpadY - arm, dpadX + len, dpadY + arm, 10f, 10f, Path.Direction.CW) }, Path.Op.UNION)
        }
        canvas.drawPath(cross, fill)
        canvas.drawPath(cross, stroke)
        drawArm(canvas, dpadX - arm, dpadY - len, dpadX + arm, dpadY - arm, up)
        drawArm(canvas, dpadX - arm, dpadY + arm, dpadX + arm, dpadY + len, down)
        drawArm(canvas, dpadX - len, dpadY - arm, dpadX - arm, dpadY + arm, left)
        drawArm(canvas, dpadX + arm, dpadY - arm, dpadX + len, dpadY + arm, right)
        if (c.label.isNotEmpty()) canvas.drawText(c.label, dpadX, dpadY + text.textSize * 0.36f, text)
    }

    private fun drawArm(c: Canvas, l: Float, t: Float, r: Float, b: Float, on: Boolean) {
        if (on) c.drawRoundRect(l, t, r, b, 8f, 8f, fillOn)
    }

    private fun drawPill(c: Canvas, rect: RectF, on: Boolean, label: String) {
        val rr = skin.radius(rect.height() / 2)
        c.drawRoundRect(rect, rr, rr, if (on) fillOn else fill)
        c.drawRoundRect(rect, rr, rr, stroke)
        // 長い字（HOME など）は、枠に収まるように縮める
        val size = text.textSize
        val room = rect.width() - rect.height() * 0.45f
        val wide = text.measureText(label)
        if (wide > room) text.textSize = size * room / wide
        c.drawText(label, rect.centerX(), rect.centerY() + text.textSize * 0.36f, text)
        text.textSize = size
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i)
                val y = e.getY(i)
                if (menuBtn.hit(x, y, 12f)) menuPointer = id
                else if (onTouch != null && touchPointer < 0 && screen.contains(x, y)) { touchPointer = id; moveTouch(x, y) }
                else {
                    val s = sticks.firstOrNull { it.pointer < 0 && hypot(x - it.cx, y - it.cy) <= it.r * (if (layout.both) 1.1f else 1.3f) }
                    if (s != null) { s.pointer = id; moveStick(s, x, y) } else pointers[id] = x to y
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i)
                    if (pointers.containsKey(id)) pointers[id] = e.getX(i) to e.getY(i)
                    sticks.forEach { if (id == it.pointer) moveStick(it, e.getX(i), e.getY(i)) }
                    if (id == touchPointer) moveTouch(e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                if (id == menuPointer) {
                    menuPointer = -1
                    invalidate()
                    onMenu()
                }
                sticks.forEach { if (id == it.pointer) releaseStick(it) }
                if (id == touchPointer) releaseTouch()
                pointers.remove(id)
            }
            MotionEvent.ACTION_CANCEL -> {
                pointers.clear()
                menuPointer = -1
                sticks.forEach { releaseStick(it) }
                releaseTouch()
            }
        }
        update()
        return true
    }

    /** テスト用：ボタン・十字キーの向きの番号と、その真ん中の位置 */
    internal fun targets(): List<Triple<Int, Float, Float>> =
        buttons.map { if (it.round) Triple(it.id, it.cx, it.cy) else Triple(it.id, it.rect.centerX(), it.rect.centerY()) } +
            crosses.flatMap { c -> listOf(0f to -0.7f, 0f to 0.7f, -0.7f to 0f, 0.7f to 0f).mapIndexed { i, (x, y) -> Triple(c.ids[i], c.cx + x * c.r, c.cy + y * c.r) } }

    /** テスト用：スティックの真ん中の位置と大きさ */
    internal fun stickPlaces(): List<Triple<Float, Float, Float>> = sticks.map { Triple(it.cx, it.cy, it.r) }

    fun clear() {
        pointers.clear()
        sticks.forEach { releaseStick(it) }
        releaseTouch()
        update()
    }

    /** 指の位置からスティックの倒し具合を決める（台の半分より外は、いっぱいに倒したことにする） */
    private fun moveStick(s: Stick, x: Float, y: Float) {
        var vx = (x - s.cx) / (s.r * 0.55f)
        var vy = (y - s.cy) / (s.r * 0.55f)
        val len = hypot(vx, vy)
        if (len > 1f) { vx /= len; vy /= len }
        if (vx == s.x && vy == s.y) return
        s.x = vx
        s.y = vy
        s.send(vx, vy)
        invalidate()
    }

    /** ゲームの画面にさわっている指。画面の外に出たら、はしをさわっていることにする */
    private fun moveTouch(x: Float, y: Float) {
        fun rel(v: Float, from: Float, to: Float) = ((v - from) / (to - from) * 2 - 1).coerceIn(-1f, 1f)
        onTouch?.invoke(rel(x, screen.left, screen.right), rel(y, screen.top, screen.bottom), true)
    }

    private fun releaseTouch() {
        if (touchPointer < 0) return
        touchPointer = -1
        onTouch?.invoke(0f, 0f, false)
    }

    private fun releaseStick(s: Stick) {
        if (s.pointer < 0 && s.x == 0f && s.y == 0f) return
        s.pointer = -1
        s.x = 0f
        s.y = 0f
        s.send(0f, 0f)
        invalidate()
    }

    private fun update() {
        var m = 0
        for ((x, y) in pointers.values) m = m or maskAt(x, y)
        if (m != mask) {
            // 新しく押したボタンがあれば、軽く震わせる
            if (m and mask.inv() != 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            mask = m
            onMask(m)
            invalidate()
        }
    }

    /** 十字キー（8方向。真ん中の小さな範囲はどこも押さない）。dx, dy は真ん中からの位置。十字キーの外なら null */
    private fun dpadAt(dx: Float, dy: Float, c: Cross): Int? {
        val dpadR = c.r
        val (up, down, left, right) = c.ids
        val dist = hypot(dx, dy)
        if (dist > dpadR * (if (layout.both || layout.dpad2Left) 1.1f else 1.25f)) return null
        if (dist < dpadR * 0.22f) return 0
        val a = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))   // 右が0度、下が90度
        var m = 0
        if (a > -67.5 && a < 67.5) m = m or (1 shl right)
        if (a > 22.5 && a < 157.5) m = m or (1 shl down)
        if (a > 112.5 || a < -112.5) m = m or (1 shl left)
        if (a > -157.5 && a < -22.5) m = m or (1 shl up)
        return m
    }

    private fun maskAt(x: Float, y: Float): Int {
        crosses.forEach { c -> dpadAt(x - c.cx, y - c.cy, c)?.let { return it } }
        // ほかのボタン（2つのボタンの間を押すと、両方を押したことになる）
        var m = 0
        for (b in buttons) if (b.hit(x, y, if (b.round) b.r * 0.25f else 10f)) m = m or (1 shl b.id)
        return m
    }
}
