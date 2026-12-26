// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.view.View
import android.widget.FrameLayout
import io.github.jpemuproject.android.data.Systems
import io.github.jpemuproject.android.look.Edge
import io.github.jpemuproject.android.look.Face
import io.github.jpemuproject.android.look.Skin
import kotlin.math.min

/**
 * 遊ぶ画面の枠（テレビのような台）。ゲームの画面は枠の中の黒い窓に出し、
 * 枠の下の欄に、左の3つの点・真ん中のロゴ・右のメニューのボタンを置く。
 * 子は「ゲームの画面（screen）」と「タッチボタン（controls）」。枠は、ゲームの画面の上・タッチボタンの下に描く
 * （窓の角を丸くするため。ゲームの画面は SurfaceView なので、上から描いて角を隠す）。
 */
@SuppressLint("ViewConstructor")
class BezelLayout(
    context: Context,
    aspect: Float,
    private val menuLabel: String,
    private val skin: Skin,
) : FrameLayout(context) {

    /** 画面の縦横の比。2画面の並べ方を変えると変わる */
    var aspect = aspect
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    /** ゲームの絵が映っているか。左下のランプが、映っていれば緑、まだなら赤になる（Windows 版と同じ） */
    var lit = false
        set(v) { if (field != v) { field = v; invalidate() } }

    var screen: View? = null
        set(v) { field?.let { removeView(it) }; field = v; if (v != null) addView(v, 0) }
    var controls: TouchControlsView? = null
        set(v) { field?.let { removeView(it) }; field = v; if (v != null) { addView(v); v.setBezel(outer, menuRect, screenRect) } }

    private val outer = RectF()
    private val screenRect = RectF()
    private val ring = RectF()
    private val menuRect = RectF()
    private var rim = 0f
    private var strip = 0f

    private val dp = context.resources.displayMetrics.density
    private val glass = skin.edge == Edge.GLASS
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (skin.dark) Color.argb(90, 0, 0, 0) else Skin.alpha(skin.control, 0.22f) }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = if (skin.dark) Color.argb(26, 255, 255, 255) else Color.argb(230, 255, 255, 255) }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = skin.well }
    private val ringEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Skin.alpha(skin.control, 0.16f) }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = skin.tvLogo
        typeface = androidx.core.content.res.ResourcesCompat.getFont(context, io.github.jpemuproject.android.R.font.great_vibes) ?: Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        textAlign = Paint.Align.CENTER
    }
    private val menuText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = skin.sub; textAlign = Paint.Align.CENTER }
    private var shownTitle = ""
    private var titleX = 0f
    private var dots = true

    init {
        setWillNotDraw(false)
        clipChildren = false
    }

    /** 枠と窓の位置を決める。左右にはタッチボタンの場所を残す */
    private fun place(w: Int, h: Int) {
        val margin = h * 0.035f
        val rimK = 0.045f      // 窓のまわりの枠の太さ（枠の高さに対して）
        val stripK = 0.11f     // 下の欄の高さ
        val maxW = w * 0.62f
        val b = min(h - margin * 2, maxW / ((1 - rimK - stripK) * aspect + rimK * 2))
        rim = b * rimK
        strip = b * stripK
        val sh = b - rim - strip
        val sw = sh * aspect
        val bw = sw + rim * 2
        outer.set((w - bw) / 2, (h - b) / 2, (w + bw) / 2, (h + b) / 2)
        screenRect.set(outer.left + rim, outer.top + rim, outer.right - rim, outer.top + rim + sh)
        // ゲームの画面は整数の位置に置くので、窓も整数にそろえる（すき間の線が出ないように）
        screenRect.set(screenRect.left.toInt().toFloat(), screenRect.top.toInt().toFloat(), screenRect.right.toInt().toFloat(), screenRect.bottom.toInt().toFloat())
        val g = rim * 0.35f
        ring.set(screenRect.left - g, screenRect.top - g, screenRect.right + g, screenRect.bottom + g)

        val my = screenRect.bottom + g + (outer.bottom - screenRect.bottom - g) / 2
        val mh = strip * 0.56f
        val mw = strip * 2.6f
        menuRect.set(screenRect.right - mw, my - mh / 2, screenRect.right, my + mh / 2)

        bodyPaint.shader = skin.bezel.shader(outer)
        edgePaint.shader = skin.bezelEdge.shader(outer)
        edgePaint.strokeWidth = if (glass) rim * 0.1f + 1f else rim * 0.05f + 1f
        shinePaint.strokeWidth = rim * 0.08f + 1f
        ringEdge.strokeWidth = rim * 0.05f + 1f
        titlePaint.textSize = outer.height() * LOGO_K
        menuText.textSize = strip * 0.3f
        // 真ん中にロゴ（Windows 版のテレビの枠と同じ）
        titleX = outer.centerX()
        shownTitle = "JPEmu"
        // 縦の画面では欄が狭く、ロゴがメニューのボタンに重なるので、点を出さずに、あいた左側に置く
        val half = titlePaint.measureText(shownTitle) / 2
        dots = titleX + half < menuRect.left
        if (!dots) {
            val room = menuRect.left - screenRect.left
            titleX = screenRect.left + room / 2
            if (half * 2 > room * 0.9f) titlePaint.textSize *= room * 0.9f / (half * 2)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        place(w, h)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c === screen) c.measure(
                MeasureSpec.makeMeasureSpec(screenRect.width().toInt(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(screenRect.height().toInt(), MeasureSpec.EXACTLY),
            )
            else c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c === screen) c.layout(screenRect.left.toInt(), screenRect.top.toInt(), screenRect.left.toInt() + c.measuredWidth, screenRect.top.toInt() + c.measuredHeight)
            else c.layout(0, 0, r - l, b - t)
        }
        controls?.setBezel(outer, menuRect, screenRect)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val r = super.drawChild(canvas, child, drawingTime)
        if (child === screen) drawBezel(canvas)     // ゲームの画面のすぐ後（タッチボタンより下）に枠を描く
        return r
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (screen == null) drawBezel(canvas)        // 読み込み中など、ゲームの画面がまだないとき
        super.dispatchDraw(canvas)
    }

    private fun drawBezel(c: Canvas) {
        if (outer.isEmpty) return
        val hr = skin.radius(rim * 0.45f)
        val hole = Path().apply { addRoundRect(screenRect, hr, hr, Path.Direction.CW) }
        c.save()
        c.clipOutPath(hole)
        skin.drawBackground(context, c, width.toFloat(), height.toFloat(), dp)

        val r = skin.radius(rim * 1.7f)
        if (skin.edge == Edge.BEVEL) {
            skin.drawFace(c, outer, 0f, Face.PANEL, 0f, dp)
            skin.drawFace(c, ring, 0f, Face.INSET, 0f, dp)
            c.drawRect(RectF(ring).apply { inset(dp * 2, dp * 2) }, ringPaint)
        } else {
            // 下にうすい影（枠が透けるスキンもあるので、枠の外側にだけ描く）
            val sh = RectF(outer).apply { offset(0f, rim * 0.25f); inset(-rim * 0.1f, 0f) }
            c.save()
            c.clipOutPath(Path().apply { addRoundRect(outer, r, r, Path.Direction.CW) })
            c.drawRoundRect(sh, r, r, shadowPaint)
            c.restore()
            c.drawRoundRect(outer, r, r, bodyPaint)
            if (!glass) {
                val shine = RectF(outer).apply { inset(rim * 0.12f, rim * 0.12f) }
                c.drawRoundRect(shine, r * 0.9f, r * 0.9f, shinePaint)
            }
            c.drawRoundRect(outer, r, r, edgePaint)

            // 窓のまわりの、少し沈んだ縁
            c.drawRoundRect(ring, rim * 0.8f, rim * 0.8f, ringPaint)
            c.drawRoundRect(ring, rim * 0.8f, rim * 0.8f, ringEdge)
        }
        c.restore()

        // 下の欄：左に3つの点、真ん中にロゴ、右にメニュー
        val cy = menuRect.centerY()
        val dr = strip * 0.075f
        val dx = screenRect.left + strip * 0.25f
        if (dots) {
            dotPaint.color = if (lit) LAMP_ON else LAMP_OFF; c.drawCircle(dx, cy, dr, dotPaint)
            dotPaint.color = skin.led; c.drawCircle(dx + dr * 3.6f, cy, dr, dotPaint)
            c.drawCircle(dx + dr * 7.2f, cy, dr, dotPaint)
        }
        c.drawText(shownTitle, titleX,cy + titlePaint.textSize * 0.35f, titlePaint)

        val mr = menuRect.height() / 2
        skin.drawFace(c, menuRect, mr, Face.BUTTON, rim * 0.12f, dp)
        if (skin.edge == Edge.SOFT) c.drawRoundRect(menuRect, mr, mr, ringEdge)
        c.drawText("≡ $menuLabel", menuRect.centerX(), cy + menuText.textSize * 0.36f, menuText)
    }

    companion object {
        /** ランプの色。Windows 版（MainWindow.xaml の下の帯）と同じで、スキンが変わっても同じ色 */
        val LAMP_ON = Color.rgb(0x39, 0xD1, 0x7A)
        val LAMP_OFF = Color.rgb(0xD9, 0x47, 0x3F)

        /** ロゴの文字の大きさ（枠の高さに対して）。Windows 版のテレビの枠（高さ 320 に文字 15）と同じ割合 */
        private const val LOGO_K = 15f / 320f

        /** ゲーム機ごとの画面の縦横の比（だいたい） */
        fun aspectOf(systemId: String): Float = Systems.byId(systemId)?.aspect ?: (4f / 3f)
    }
}
