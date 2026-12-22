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
import io.github.jpemuproject.android.data.PadLayout
import io.github.jpemuproject.android.look.Skin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/**
 * 画面の上に重ねるタッチボタン（左に十字キー、右にボタン、下にセレクト・スタート、上に L・R とメニュー）。
 * N64 では、本物と同じく十字キーとアナログスティック（指でなぞる丸）、C ボタン、Z を出し、A・B・C・START に本物の色を付ける。
 * バーチャルボーイでは、右にも十字キーを出し、A・B はその上に置く。
 * プレイステーションなどでは、左に十字キーとスティックの両方を並べる。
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
    private var dpadX = 0f
    private var dpadY = 0f
    private var dpadR = 0f
    private var padX2 = 0f                  // 右の十字キーの真ん中（高さと大きさは左と同じ）
    private val hasStick = layout.stick || layout.both
    private val hasDpad = !layout.stick || layout.both
    private var cX = 0f                     // C ボタン4つの真ん中
    private var cY = 0f
    private var stX = 0f                    // スティックの台の真ん中と大きさ
    private var stY = 0f
    private var stR = 0f
    private var touchPointer = -1
    private var mask = 0
    private val pointers = HashMap<Int, Pair<Float, Float>>()
    private var menuPointer = -1
    private var stickPointer = -1
    private var stickX = 0f                 // スティックの倒し具合（-1〜1、右・下がプラス）
    private var stickY = 0f

    // スキンの地の上に置くので、その上で見える色（明るい地には暗い色、暗い地には明るい色）をうすく重ねる
    private fun tone(a: Int) = Skin.alpha(skin.control, a / 255f)
    private val faint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(26) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(42) }
    private val fillOn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(115) }
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(105); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(220); textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    private companion object {
        // N64 のコントローラーのボタンの色（地が透けるくらいにうすくする）
        val N64_GREEN = 0xA02FA968.toInt()
        val N64_BLUE = 0xA03F7FE0.toInt()
        val N64_YELLOW = 0xB0F2C230.toInt()
        val N64_RED = 0xA0E5534B.toInt()
    }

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
        val d = min(w, h) * 0.14f            // ボタン1つの大きさ
        val r = d * 0.5f

        // 十字キー（白い枠の左右の空きに収まる大きさにする）
        val side = if (bezel.isEmpty) (w - h * 4f / 3f) / 2f else bezel.left
        dpadR = if (side > d * 2f) minOf(d * 1.45f, (side - d * 0.3f) / 2f) else d * 1.45f
        dpadX = d * 0.15f + dpadR
        dpadY = h - d * 0.45f - dpadR

        // 右のボタン
        val fx = w - d * 0.15f - dpadR
        val fy = dpadY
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
        padX2 = fx
        if (layout.dpad2) {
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
                buttons.add(Btn(f.id, f.label, true, if (i == 0) N64_GREEN else N64_BLUE).apply { cx = fx + ox * k; cy = fy + oy * k; this.r = r * k })
            }
            val ccx = fx + d * 0.45f * k
            val ccy = fy - d * 0.75f * k
            val o = d * 0.62f * k
            cX = ccx
            cY = ccy
            listOf(Triple(Pad.C_UP, "▲", 0f to -o), Triple(Pad.C_DOWN, "▼", 0f to o), Triple(Pad.C_LEFT, "◀", -o to 0f), Triple(Pad.C_RIGHT, "▶", o to 0f)).forEach { (id, label, off) ->
                buttons.add(Btn(id, label, true, N64_YELLOW).apply { cx = ccx + off.first; cy = ccy + off.second; this.r = d * 0.32f * k })
            }
        } else {
            layout.face.forEachIndexed { i, f ->
                val (ox, oy) = offsets.getOrElse(i) { 0f to 0f }
                buttons.add(Btn(f.id, f.label, true).apply { cx = fx + ox * k; cy = fy + oy * k; this.r = r * (if (layout.face.size == 6) 0.9f else 1.05f) * k })
            }
        }

        // セレクト・スタート（十字キーと右のボタンの、それぞれ上）
        val pw = minOf(d * 1.3f, dpadR * 2f)
        val ph = d * 0.5f
        val py = dpadY - dpadR * 1.3f - ph
        buttons.add(Btn(Pad.START, layout.start, false, if (layout.cButtons) N64_RED else 0).apply { rect.set(fx - pw / 2, py, fx + pw / 2, py + ph) })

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

        // 左：十字キーかスティック。両方あるときは、上から 十字キー・セレクト・スティック の順に並べる
        var sy = py
        if (layout.both) {
            val top = d * 1f
            val bottom = h - d * 0.3f
            val gap = d * 0.15f
            val mid = if (layout.select != null) ph + gap * 2 else gap * 1.5f
            // N64 はスティックが主役なので、大きめにする
            val sum = (bottom - top - mid) / 2f
            val most = dpadR
            dpadR = minOf(most, sum * if (layout.cButtons) 0.42f else 0.5f)
            dpadY = top + dpadR
            stR = minOf(most, sum - dpadR)
            stY = bottom - stR
            sy = (dpadY + dpadR + stY - stR) / 2 - ph / 2
        } else {
            stR = dpadR
            stY = dpadY
        }
        stX = dpadX
        layout.select?.let { buttons.add(Btn(Pad.SELECT, it, false).apply { rect.set(dpadX - pw / 2, sy, dpadX + pw / 2, sy + ph) }) }

        // メニュー（枠がないときだけ、上の真ん中）
        if (bezel.isEmpty) menuBtn.rect.set(w / 2f - d * 0.55f, d * 0.15f, w / 2f + d * 0.55f, d * 0.15f + d * 0.5f)
        text.textSize = d * 0.32f
    }

    override fun onDraw(canvas: Canvas) {
        if (hasStick) drawStick(canvas)
        if (hasDpad) drawDpad(canvas, dpadX, Pad.UP, Pad.DOWN, Pad.LEFT, Pad.RIGHT)
        if (layout.dpad2) drawDpad(canvas, padX2, Pad.R_UP, Pad.R_DOWN, Pad.R_LEFT, Pad.R_RIGHT)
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
    private fun drawStick(canvas: Canvas) {
        canvas.drawCircle(stX, stY, stR, faint)
        canvas.drawCircle(stX, stY, stR, stroke)
        val kx = stX + stickX * stR * 0.55f
        val ky = stY + stickY * stR * 0.55f
        canvas.drawCircle(kx, ky, stR * 0.45f, if (stickPointer >= 0) fillOn else fill)
        canvas.drawCircle(kx, ky, stR * 0.45f, stroke)
    }

    /** 十字キー。dpadX は真ん中の位置、残りは4つの向きのボタン番号 */
    private fun drawDpad(canvas: Canvas, dpadX: Float, idUp: Int, idDown: Int, idLeft: Int, idRight: Int) {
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
    }

    private fun drawArm(c: Canvas, l: Float, t: Float, r: Float, b: Float, on: Boolean) {
        if (on) c.drawRoundRect(l, t, r, b, 8f, 8f, fillOn)
    }

    private fun drawPill(c: Canvas, rect: RectF, on: Boolean, label: String) {
        val rr = skin.radius(rect.height() / 2)
        c.drawRoundRect(rect, rr, rr, if (on) fillOn else fill)
        c.drawRoundRect(rect, rr, rr, stroke)
        c.drawText(label, rect.centerX(), rect.centerY() + text.textSize * 0.36f, text)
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
                else if (hasStick && stickPointer < 0 && hypot(x - stX, y - stY) <= stR * (if (layout.both) 1.1f else 1.3f)) { stickPointer = id; moveStick(x, y) }
                else pointers[id] = x to y
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i)
                    if (pointers.containsKey(id)) pointers[id] = e.getX(i) to e.getY(i)
                    if (id == stickPointer) moveStick(e.getX(i), e.getY(i))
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
                if (id == stickPointer) releaseStick()
                if (id == touchPointer) releaseTouch()
                pointers.remove(id)
            }
            MotionEvent.ACTION_CANCEL -> {
                pointers.clear()
                menuPointer = -1
                releaseStick()
                releaseTouch()
            }
        }
        update()
        return true
    }

    fun clear() {
        pointers.clear()
        releaseStick()
        releaseTouch()
        update()
    }

    /** 指の位置からスティックの倒し具合を決める（台の半分より外は、いっぱいに倒したことにする） */
    private fun moveStick(x: Float, y: Float) {
        var vx = (x - stX) / (stR * 0.55f)
        var vy = (y - stY) / (stR * 0.55f)
        val len = hypot(vx, vy)
        if (len > 1f) { vx /= len; vy /= len }
        if (vx == stickX && vy == stickY) return
        stickX = vx
        stickY = vy
        onStick(vx, vy)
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

    private fun releaseStick() {
        if (stickPointer < 0 && stickX == 0f && stickY == 0f) return
        stickPointer = -1
        stickX = 0f
        stickY = 0f
        onStick(0f, 0f)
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
    private fun dpadAt(dx: Float, dy: Float, up: Int, down: Int, left: Int, right: Int): Int? {
        val dist = hypot(dx, dy)
        if (dist > dpadR * 1.25f) return null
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
        if (hasDpad) dpadAt(x - dpadX, y - dpadY, Pad.UP, Pad.DOWN, Pad.LEFT, Pad.RIGHT)?.let { return it }
        if (layout.dpad2) dpadAt(x - padX2, y - dpadY, Pad.R_UP, Pad.R_DOWN, Pad.R_LEFT, Pad.R_RIGHT)?.let { return it }
        // ほかのボタン（2つのボタンの間を押すと、両方を押したことになる）
        var m = 0
        for (b in buttons) if (b.hit(x, y, if (b.round) b.r * 0.25f else 10f)) m = m or (1 shl b.id)
        return m
    }
}
