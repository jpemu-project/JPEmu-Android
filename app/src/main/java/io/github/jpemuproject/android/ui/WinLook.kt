// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.ui

import android.annotation.SuppressLint
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.jpemuproject.android.R
import io.github.jpemuproject.android.data.GameSystem
import io.github.jpemuproject.android.look.Edge
import io.github.jpemuproject.android.look.Face
import io.github.jpemuproject.android.look.Skin
import io.github.jpemuproject.android.look.Skins

/** いまのスキンの色。[skin] を変えると、画面がすべて描き直される */
internal object Win {
    var skin: Skin by mutableStateOf(Skins.light)

    val Base get() = Color(skin.base)
    val Text get() = Color(skin.text)
    val Sub get() = Color(skin.sub)
    /** 一覧の面の上の文字（シックだけ、ほかの所と色が違う） */
    val ListText get() = Color(skin.listText)
    val ListSub get() = Color(skin.listSub)
    val Line get() = Color(skin.line)
    val Ok get() = Color(skin.ok)
    /** 見出しやリンクの色 */
    val Accent get() = Color(skin.accentText)
    val OnAccent get() = Color(skin.onAccent)
    val Red = Color(0xFFE5484D)
    val Logo = FontFamily(Font(R.font.great_vibes))

    fun shape(r: Dp) = RoundedCornerShape(if (skin.edge == Edge.BEVEL) 0.dp else r)
}

/** スキンに合わせた面（浮き出た面・へこんだ面・一覧の面） */
internal fun Modifier.face(radius: Dp, face: Face = Face.PANEL, elevation: Dp = 6.dp): Modifier = drawBehind {
    val s = Win.skin
    drawIntoCanvas { s.drawFace(it.nativeCanvas, RectF(0f, 0f, size.width, size.height), radius.toPx(), face, elevation.toPx(), 1.dp.toPx()) }
}

/** 画面の地（色と模様） */
@Composable
internal fun Modifier.screenBackground(): Modifier {
    val ctx = LocalContext.current
    return drawBehind { drawIntoCanvas { Win.skin.drawBackground(ctx, it.nativeCanvas, size.width, size.height, 1.dp.toPx()) } }
}

/** ロゴ：筆記体の「JPEmu」と、下に赤・紺・赤の3つの点（Windows 版と同じ） */
@Composable
internal fun Logo(size: Int = 40, sub: String? = null) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("JPEmu", style = TextStyle(fontFamily = Win.Logo, fontSize = size.sp, color = Win.Text))
            if (sub != null) {
                Spacer(Modifier.width((size / 6).dp))
                Text(sub, style = TextStyle(fontFamily = Win.Logo, fontSize = (size * 0.62f).sp, color = Win.Text), modifier = Modifier.padding(bottom = (size / 8).dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val d = (size / 8).coerceAtLeast(4).dp
            Box(Modifier.size(d).background(Win.Red, CircleShape))
            Box(Modifier.size(d).background(Win.Text, CircleShape))
            Box(Modifier.size(d).background(Win.Red, CircleShape))
        }
    }
}

/** 機種のアイコン（Windows 版の水玉の絵）。水玉の色はスキンごとに違う */
@SuppressLint("DiscouragedApi")
@Composable
internal fun Orb(sys: GameSystem, size: Dp = 52.dp) {
    val ctx = LocalContext.current
    val orb = Win.skin.orb
    val id = ctx.resources.getIdentifier(if (orb.isEmpty()) "orb_${sys.id}" else "orb_${orb}_${sys.id}", "drawable", ctx.packageName)
    Box(Modifier.size(size + 8.dp), contentAlignment = Alignment.Center) {
        if (id != 0) Image(painterResource(id), null, Modifier.size(size))
    }
}

/** 色のついた丸いボタン（Windows 版の「プレイ」のボタンと同じ色） */
@Composable
internal fun AccentPill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .face(24.dp, Face.BUTTON, 4.dp)
            .accent(24.dp)
            .clip(Win.shape(24.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Win.OnAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
}

/** スキンの主な色で塗る */
internal fun Modifier.accent(radius: Dp): Modifier = drawBehind {
    val s = Win.skin
    val r = RectF(0f, 0f, size.width, size.height)
    val rad = s.radius(radius.toPx())
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { shader = s.accent.shader(r) }
    drawIntoCanvas { it.nativeCanvas.drawRoundRect(r, rad, rad, p) }
}

/** 丸いボタン（Windows 版の「＋ 機種を追加」と同じ見え方）。[selected] のときは、主な色で塗る */
@Composable
internal fun SoftPill(text: String, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier
            .face(24.dp, Face.BUTTON, 4.dp)
            .then(if (selected) Modifier.accent(24.dp) else Modifier)
            .clip(Win.shape(24.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (selected) Win.OnAccent else Win.Text, fontSize = 15.sp, textAlign = TextAlign.Center) }
}

@Composable
internal fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))

/** 丸い、浮き出たボタン（戻る・設定・探すなど）。[pressed] のときはへこませる */
@Composable
internal fun RoundButton(onClick: () -> Unit, size: Dp = 48.dp, pressed: Boolean = false, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).face(size / 2, if (pressed) Face.INSET else Face.BUTTON, 4.dp).clip(Win.shape(size / 2)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 小さな窓 */
@Composable
internal fun SoftDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        val m = if (Win.skin.edge == Edge.BEVEL) Modifier.face(0.dp) else Modifier.background(Win.Base, Win.shape(26.dp))
        Column(Modifier.fillMaxWidth().then(m).padding(22.dp), content = content)
    }
}
