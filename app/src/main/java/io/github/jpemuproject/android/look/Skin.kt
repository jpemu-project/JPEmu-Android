// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.look

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import io.github.jpemuproject.android.R

// スキン（テーマ）。色と模様は Windows 版の Colors.<名前>.xaml にそろえてある。
// 一覧の画面（Compose）と遊ぶ画面（View）の両方で使うので、android.graphics だけで描く。

private fun c(argb: Long): Int = argb.toInt()

/** グラデーション。x0,y0,x1,y1 は面の大きさに対する割合、stops は「色, 位置」の組 */
class Grad(private val x0: Float, private val y0: Float, private val x1: Float, private val y1: Float, vararg stops: Pair<Long, Float>) {
    val colors = IntArray(stops.size) { stops[it].first.toInt() }
    val positions = FloatArray(stops.size) { stops[it].second }

    fun shader(r: RectF): Shader = LinearGradient(
        r.left + r.width() * x0, r.top + r.height() * y0, r.left + r.width() * x1, r.top + r.height() * y1,
        colors, positions, Shader.TileMode.CLAMP,
    )

    companion object {
        /** 上から下へ */
        fun down(vararg stops: Pair<Long, Float>) = Grad(0f, 0f, 0f, 1f, *stops)
        fun down(top: Long, bottom: Long) = Grad(0f, 0f, 0f, 1f, top to 0f, bottom to 1f)
        fun flat(color: Long) = down(color, color)
    }
}

/** 面の種類 */
enum class Face { PANEL, LIST, BUTTON, INSET }

/** 面の作り方 */
enum class Edge {
    /** 同じ色の面が、光と影だけで浮き出る（ライト・ダーク） */
    SOFT,
    /** 縁取りのある面に、うすい影（アクア・メタル・ピンク・シック） */
    GLASS,
    /** 角が四角く、縁に段のある面（クラシック） */
    BEVEL,
}

class Skin(
    val id: String,
    val nameRes: Int,
    val edge: Edge,
    /** 地が暗く、文字が明るいか（ステータスバーの文字の色などに使う） */
    val dark: Boolean,
    base: Long, hi: Long, lo: Long,
    text: Long, sub: Long,
    listText: Long, listSub: Long,
    accentText: Long, onAccent: Long,
    val accent: Grad,
    val bg: Grad,
    val panel: Grad, val list: Grad, val button: Grad, val inset: Grad,
    border: Long, buttonBorder: Long, line: Long,
    val bezel: Grad, val bezelEdge: Grad, well: Long, led: Long, tvLogo: Long,
    /** 画面のボタン（十字キーなど）の色。うすく重ねて使う */
    control: Long,
    ok: Long = 0xFF1E8A63,
    val texture: Int = 0, val textureAlpha: Float = 1f, val textureWidth: Int = 256,
    val decor: Int = 0,
    /** アイコンの絵の名前（orb_<この名前>_<機種>）。空のときは orb_<機種> */
    val orb: String = "",
) {
    val base = c(base); val hi = c(hi); val lo = c(lo)
    val text = c(text); val sub = c(sub)
    val listText = c(listText); val listSub = c(listSub)
    val accentText = c(accentText); val onAccent = c(onAccent)
    val border = c(border); val buttonBorder = c(buttonBorder); val line = c(line)
    val well = c(well); val led = c(led); val tvLogo = c(tvLogo)
    val control = c(control); val ok = c(ok)

    /** 角の丸み。クラシックはどこも四角 */
    fun radius(r: Float) = if (edge == Edge.BEVEL) 0f else r

    private fun faceGrad(f: Face) = when (f) {
        Face.PANEL -> panel
        Face.LIST -> list
        Face.BUTTON -> button
        Face.INSET -> inset
    }

    /** 面を描く。[dp] は 1dp の大きさ、[elevation] は影の大きさ */
    fun drawFace(cv: Canvas, r: RectF, radius: Float, face: Face, elevation: Float, dp: Float) {
        val rad = radius(radius)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        when (edge) {
            Edge.SOFT -> {
                if (face != Face.INSET) {
                    p.color = base
                    p.setShadowLayer(elevation * 1.6f, -elevation * 0.6f, -elevation * 0.6f, alpha(hi, 0.9f))
                    cv.drawRoundRect(r, rad, rad, p)
                    p.setShadowLayer(elevation * 1.6f, elevation * 0.7f, elevation * 0.7f, alpha(lo, 0.85f))
                    cv.drawRoundRect(r, rad, rad, p)
                    p.clearShadowLayer()
                }
                p.color = -1
                p.shader = faceGrad(face).shader(r)
                cv.drawRoundRect(r, rad, rad, p)
            }
            Edge.GLASS -> {
                if (face != Face.INSET) {
                    // 面が透けるので、影は面の外側にだけ描く
                    val hole = Path().apply { addRoundRect(r, rad, rad, Path.Direction.CW) }
                    cv.save()
                    cv.clipOutPath(hole)
                    p.color = lo
                    p.setShadowLayer(elevation * 1.3f, 0f, elevation * 0.5f, alpha(lo, 0.6f))
                    cv.drawRoundRect(r, rad, rad, p)
                    cv.restore()
                    p.clearShadowLayer()
                }
                p.color = -1
                p.shader = faceGrad(face).shader(r)
                cv.drawRoundRect(r, rad, rad, p)
                p.shader = null
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp
                p.color = if (face == Face.INSET || face == Face.BUTTON) buttonBorder else border
                val e = RectF(r).apply { inset(dp / 2, dp / 2) }
                cv.drawRoundRect(e, rad - dp / 2, rad - dp / 2, p)
            }
            Edge.BEVEL -> {
                p.shader = faceGrad(face).shader(r)
                cv.drawRect(r, p)
                p.shader = null
                drawBevel(cv, r, sunken = face == Face.INSET || face == Face.LIST, dp)
            }
        }
    }

    /** 昔の Windows の、段のついた縁 */
    private fun drawBevel(cv: Canvas, r: RectF, sunken: Boolean, dp: Float) {
        val p = Paint()
        fun frame(inset: Float, topLeft: Int, bottomRight: Int) {
            val a = RectF(r).apply { inset(inset, inset) }
            p.color = bottomRight
            cv.drawRect(a.left, a.bottom - dp, a.right, a.bottom, p)
            cv.drawRect(a.right - dp, a.top, a.right, a.bottom, p)
            p.color = topLeft
            cv.drawRect(a.left, a.top, a.right - dp, a.top + dp, p)
            cv.drawRect(a.left, a.top, a.left + dp, a.bottom - dp, p)
        }
        if (sunken) {
            frame(0f, lo, hi)
            frame(dp, 0xFF404040.toInt(), base)
        } else {
            frame(0f, hi, 0xFF404040.toInt())
            frame(dp, base, lo)
        }
    }

    /** 画面いっぱいの地（グラデーションの上に、木目や水面の模様を敷く） */
    fun drawBackground(ctx: Context, cv: Canvas, w: Float, h: Float, dp: Float) {
        val r = RectF(0f, 0f, w, h)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        p.shader = bg.shader(r)
        cv.drawRect(r, p)
        tile(ctx, cv, r, texture, textureAlpha, textureWidth, dp)
        tile(ctx, cv, r, decor, 0.9f, 512, dp)
    }

    private fun tile(ctx: Context, cv: Canvas, r: RectF, res: Int, a: Float, widthDp: Int, dp: Float) {
        if (res == 0) return
        val bmp = bitmap(ctx, res) ?: return
        val k = widthDp * dp / bmp.width
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        p.alpha = (a * 255).toInt()
        p.shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(Matrix().apply { setScale(k, k) }) }
        cv.drawRect(r, p)
    }

    companion object {
        private val bitmaps = HashMap<Int, Bitmap?>()

        private fun bitmap(ctx: Context, res: Int): Bitmap? = synchronized(bitmaps) {
            bitmaps.getOrPut(res) { BitmapFactory.decodeResource(ctx.resources, res, BitmapFactory.Options().apply { inScaled = false }) }
        }

        fun alpha(color: Int, a: Float): Int = (color and 0xFFFFFF) or (((color ushr 24) * a).toInt().coerceIn(0, 255) shl 24)
    }
}

object Skins {
    private val teal = Grad(0f, 0f, 1f, 1f, 0xFF22B8CF to 0f, 0xFF3DD6A0 to 1f)

    val light = Skin(
        "light", R.string.theme_light, Edge.SOFT, dark = false,
        base = 0xFFE4E9F0, hi = 0xFFFFFFFF, lo = 0xFFB8C2D0,
        text = 0xFF2E3A4C, sub = 0xFF6B788C, listText = 0xFF2E3A4C, listSub = 0xFF6B788C,
        accentText = 0xFF158FA3, onAccent = 0xFFFFFFFF, accent = teal,
        bg = Grad.flat(0xFFE4E9F0),
        panel = Grad.down(0xFFEDF1F6, 0xFFE4E9F0), list = Grad.down(0xFFEDF1F6, 0xFFE4E9F0),
        button = Grad.down(0xFFEDF1F6, 0xFFE4E9F0), inset = Grad.down(0xFFD3DAE4, 0xFFE4E9F0),
        border = 0, buttonBorder = 0, line = 0x59B8C2D0L,
        bezel = Grad.down(0xFFFBFCFD, 0xFFE1E6ED), bezelEdge = Grad.flat(0xFFC9D0DA), well = 0xFFE4E8EE, led = 0xFFB8BFC9, tvLogo = 0xFF808A98,
        control = 0xFF3C485A,
    )

    val dark = Skin(
        "dark", R.string.theme_dark, Edge.SOFT, dark = true,
        base = 0xFF262B34, hi = 0xFF343B46, lo = 0xFF14171D,
        text = 0xFFE3E8F0, sub = 0xFF98A3B4, listText = 0xFFE3E8F0, listSub = 0xFF98A3B4,
        accentText = 0xFF35C6DC, onAccent = 0xFFFFFFFF, accent = teal,
        bg = Grad.flat(0xFF262B34),
        panel = Grad.down(0xFF2C323C, 0xFF262B34), list = Grad.down(0xFF2C323C, 0xFF262B34),
        button = Grad.down(0xFF30363F, 0xFF262B34), inset = Grad.down(0xFF1D2128, 0xFF262B34),
        border = 0, buttonBorder = 0, line = 0xFF343B46,
        bezel = Grad.down(0xFF333A45, 0xFF242932), bezelEdge = Grad.flat(0xFF161A20), well = 0xFF1C2027, led = 0xFF4A525F, tvLogo = 0xFF8C97A8,
        control = 0xFFE3E8F0, ok = 0xFF4ADE9A,
    )

    val aqua = Skin(
        "aqua", R.string.theme_aqua, Edge.GLASS, dark = false,
        base = 0xFFDDF1FC, hi = 0xE6FFFFFF, lo = 0xFF5E9CC6,
        text = 0xFF06304A, sub = 0xFF1D4F6E, listText = 0xFF06304A, listSub = 0xFF2F6383,
        accentText = 0xFF0B5FA8, onAccent = 0xFFFFFFFF,
        accent = Grad.down(0xFF9FDBFF to 0f, 0xFF4FB2F7 to 0.45f, 0xFF1784E6 to 0.5f, 0xFF2FA4F7 to 0.85f, 0xFF8AD8FF to 1f),
        bg = Grad.down(0xFFBFE4FB to 0f, 0xFF8FCDF3 to 0.55f, 0xFF6AB7EA to 1f),
        panel = Grad.down(0xB3FFFFFF, 0x8CF4FBFF), list = Grad.down(0xB3FFFFFF to 0f, 0xA6F4FBFF to 0.7f, 0xB3D8F0FF to 1f),
        button = Grad.down(0xE0FFFFFF to 0f, 0xB0FFFFFF to 0.5f, 0xC0D2EEFF to 1f), inset = Grad.down(0x4D2C78B4L to 0f, 0x66FFFFFFL to 0.45f, 0x8CFFFFFF to 1f),
        border = 0xF2FFFFFF, buttonBorder = 0xF2FFFFFF, line = 0x4D2A7FB5L,
        bezel = Grad.down(0xD9FFFFFF, 0x80BEE6FF), bezelEdge = Grad.flat(0xF2FFFFFF), well = 0x4D2C78B4L, led = 0xFF7FB2D4, tvLogo = 0xFF2F6383,
        control = 0xFF0B3F60, ok = 0xFF13804A,
        texture = R.drawable.skin_aqua_caustics, textureAlpha = 0.75f, textureWidth = 256, decor = R.drawable.skin_aqua_bubbles, orb = "aqua",
    )

    val metal = Skin(
        "metal", R.string.theme_metal, Edge.GLASS, dark = false,
        base = 0xFFE9EBEE, hi = 0xFFFFFFFF, lo = 0xFF6E747C,
        text = 0xFF1C2026, sub = 0xFF464D57, listText = 0xFF1C2026, listSub = 0xFF464D57,
        accentText = 0xFF1F4E7A, onAccent = 0xFF1F242B,
        accent = Grad.down(0xFFFFFFFF to 0f, 0xFFE3E6EA to 0.45f, 0xFFB5BAC1 to 0.5f, 0xFFD3D7DC to 0.8f, 0xFFF4F5F7 to 1f),
        bg = Grad(0f, 0.3f, 1f, 0.7f, 0xFFC9CDD3 to 0f, 0xFFEEF0F3 to 0.22f, 0xFFB7BCC4 to 0.46f, 0xFFE3E6EA to 0.7f, 0xFFAEB3BB to 1f),
        panel = Grad.down(0xCCEEF0F2, 0xB3E4E7EA), list = Grad.down(0xD9E4E7EA, 0xE6F2F3F5),
        button = Grad.down(0xFFFDFDFE to 0f, 0xFFE6E9EC to 0.5f, 0xFFCFD3D8 to 0.51f, 0xFFE2E5E9 to 1f), inset = Grad.down(0xFFA9AEB6 to 0f, 0xFFC9CDD3 to 0.35f, 0xFFE9EBEE to 1f),
        border = 0xE6FFFFFF, buttonBorder = 0x8C6E747D, line = 0x596E747DL,
        bezel = Grad(0f, 0f, 1f, 1f, 0xFF7B8189 to 0f, 0xFFF7F8FA to 0.17f, 0xFF9BA1A9 to 0.33f, 0xFFEEF0F3 to 0.5f, 0xFF70767E to 0.67f, 0xFFE6E9EC to 0.83f, 0xFF7B8189 to 1f),
        bezelEdge = Grad.flat(0xFF5A6068), well = 0xFF2B2F35, led = 0xFF5D636B, tvLogo = 0xFF2B3038,
        control = 0xFF22262C, ok = 0xFF16733F,
        texture = R.drawable.skin_metal_hairline, textureAlpha = 0.85f, textureWidth = 512, orb = "metal",
    )

    val pink = Skin(
        "pink", R.string.theme_pink, Edge.GLASS, dark = false,
        base = 0xFFFFF0F6, hi = 0xFFFFFFFF, lo = 0xFFD9A2BE,
        text = 0xFF4E1A37, sub = 0xFF844366, listText = 0xFF4E1A37, listSub = 0xFF844366,
        accentText = 0xFFC22F74, onAccent = 0xFFFFFFFF,
        accent = Grad.down(0xFFFFC2DD to 0f, 0xFFFF7DB3 to 0.48f, 0xFFE8458C to 0.52f, 0xFFFF7AB6 to 0.88f, 0xFFFFB8D7 to 1f),
        bg = Grad(0f, 0f, 1f, 1f, 0xFFFFE3EE to 0f, 0xFFFFF1F6 to 0.2f, 0xFFF6DCFF to 0.42f, 0xFFFFE8F1 to 0.62f, 0xFFFFD7E7 to 0.82f, 0xFFF3E2FF to 1f),
        panel = Grad.down(0xCCFFFFFF, 0x99FFFFFF), list = Grad(0f, 0f, 1f, 1f, 0xE6FFFFFF to 0f, 0xD4FFF2F8 to 0.5f, 0xD4F4EAFF to 1f),
        button = Grad(0f, 0f, 1f, 1f, 0xFFFFFFFF to 0f, 0xFFFFF0F7 to 0.5f, 0xFFF6EAFF to 1f), inset = Grad.down(0x40D65C92L to 0f, 0x80FFFFFF to 0.45f, 0xA6FFFFFF to 1f),
        border = 0xFFFFFFFF, buttonBorder = 0xFFFFFFFF, line = 0x40C85A8CL,
        bezel = Grad(0f, 0f, 1f, 1f, 0xFFFFFFFF to 0f, 0xFFFFE1EE to 0.4f, 0xFFF3E2FF to 0.7f, 0xFFFFFFFF to 1f), bezelEdge = Grad.flat(0xFFF0C4D9), well = 0x33C85A8CL, led = 0xFFE3B5CB, tvLogo = 0xFFB2386F,
        control = 0xFF7A2A55, ok = 0xFF15803D, orb = "pink",
    )

    val chic = Skin(
        "chic", R.string.theme_chic, Edge.GLASS, dark = true,
        base = 0xFF4A2B19, hi = 0x4DFFDCAAL, lo = 0xFF140904,
        text = 0xFFF7EDDD, sub = 0xFFD8C3A2, listText = 0xFF32220F, listSub = 0xFF6A533C,
        accentText = 0xFFEBCB8E, onAccent = 0xFF3A2410,
        accent = Grad.down(0xFFF7E2A8 to 0f, 0xFFD8B064 to 0.45f, 0xFFB8873A to 0.52f, 0xFFD9B46A to 0.85f, 0xFFF1D696 to 1f),
        bg = Grad.down(0xFF7A4A2B to 0f, 0xFF5B3520 to 0.6f, 0xFF4A2B19 to 1f),
        panel = Grad.down(0x8C140A04 to 0f, 0x70140A04L to 0.5f, 0x66140A04L to 1f), list = Grad.down(0xFFF6EDDC, 0xFFEFE3CC),
        button = Grad.down(0xFF7C4E30, 0xFF5E3822), inset = Grad.down(0x8C140A04 to 0f, 0x59140A04L to 0.5f, 0x40140A04L to 1f),
        border = 0x66D9B98AL, buttonBorder = 0x80D9B98A, line = 0x33785028L,
        bezel = Grad.down(0xFF3B2213, 0xFF24140A), bezelEdge = Grad.down(0xFFF1D696 to 0f, 0xFFB8873A to 0.5f, 0xFFD9B46A to 1f), well = 0xFF1A0E06, led = 0xFF5C3D24, tvLogo = 0xFFE8C98F,
        control = 0xFFF7EDDD, ok = 0xFF3F7A35,
        texture = R.drawable.skin_chic_walnut, textureWidth = 384, orb = "chic",
    )

    val classic = Skin(
        "classic", R.string.theme_classic, Edge.BEVEL, dark = false,
        base = 0xFFD4D0C8, hi = 0xFFFFFFFF, lo = 0xFF808080,
        text = 0xFF000000, sub = 0xFF404040, listText = 0xFF000000, listSub = 0xFF404040,
        accentText = 0xFF0A246A, onAccent = 0xFFFFFFFF,
        accent = Grad(0f, 0f, 1f, 0f, 0xFF0A246A to 0f, 0xFF3A6EA5 to 1f),
        bg = Grad.flat(0xFFD4D0C8),
        panel = Grad.flat(0xFFD4D0C8), list = Grad.flat(0xFFFFFFFF), button = Grad.flat(0xFFD4D0C8), inset = Grad.flat(0xFFFFFFFF),
        border = 0xFF808080, buttonBorder = 0xFF808080, line = 0xFFE0E0E0,
        bezel = Grad.flat(0xFFD4D0C8), bezelEdge = Grad.flat(0xFF808080), well = 0xFF000000, led = 0xFF808080, tvLogo = 0xFF404040,
        control = 0xFF202020, ok = 0xFF006400, orb = "classic",
    )

    /** 並び順は Windows 版の設定と同じ */
    val all = listOf(light, dark, aqua, metal, pink, chic, classic)

    fun byId(id: String?): Skin = all.firstOrNull { it.id == id } ?: light
}
