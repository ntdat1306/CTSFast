// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ctsfast.settings.GlassStyle

/**
 * Whether the phone's animations are turned off (Trợ năng > "Xoá hiệu ứng động", or the animator
 * scale set to off): then nothing here moves.
 */
@Composable
internal fun motionOff(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/**
 * The edge of a piece of glass catching the light: bright at the top left, gone in the middle,
 * faint again at the bottom right, as light from above crosses a thick pane.
 */
internal fun glassRim(style: GlassStyle): Brush =
    // Without the glass, rims are one even hairline.
    if (style.rimLight == style.rimShade) {
        SolidColor(style.rimLight)
    } else {
        Brush.linearGradient(
            0f to style.rimLight,
            0.42f to style.rimLight.copy(alpha = 0f),
            0.7f to style.rimShade.copy(alpha = 0f),
            1f to style.rimShade,
        )
    }

/**
 * Clear glass in [shape]: a [fill] over whatever is behind, its rim [rim] wide, lit ([glassRim])
 * unless another [edge] is given (one colour, e.g. the accent of a field being typed in).
 */
internal fun Modifier.glass(style: GlassStyle, shape: Shape, fill: Color = style.fill, rim: Dp = 1.dp, edge: Brush? = null): Modifier =
    clip(shape).background(fill).border(rim, edge ?: glassRim(style), shape)

/**
 * A button of glass tinted with the accent, as iOS's prominent glass buttons: one colour a little
 * see-through ([GlassStyle.button]), the light caught in a sheen across its top and thrown back
 * faintly at its bottom, and its rim lit at the top left and the bottom right. Without the glass
 * (no [GlassStyle.sheen]), a plain solid button.
 */
internal fun Modifier.glassButton(style: GlassStyle, shape: Shape): Modifier {
    val plain = clip(shape).background(style.button)
    if (style.sheen.alpha == 0f) return plain
    return plain
        .drawBehind {
            drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.34f), 0.5f to Color.Transparent))
            drawRect(Brush.verticalGradient(0.62f to Color.Transparent, 1f to Color.White.copy(alpha = 0.14f)))
        }
        .border(
            1.dp,
            Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.75f),
                0.45f to Color.White.copy(alpha = 0.08f),
                0.65f to Color.White.copy(alpha = 0.08f),
                1f to Color.White.copy(alpha = 0.4f),
            ),
            shape,
        )
}

/**
 * Where the translation will be, while it is being made: two lines of a light sweeping across.
 * With animations off, they stand still, half lit.
 */
@Composable
internal fun AiThinking(track: Color, light: Color, modifier: Modifier = Modifier) {
    val x = if (motionOff()) {
        0.5f
    } else {
        val t = rememberInfiniteTransition(label = "thinking")
        t.animateFloat(
            -1f, 2f,
            infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
            label = "sweep",
        ).value
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(1f, 0.62f).forEach { width ->
            Box(
                Modifier
                    .fillMaxWidth(width)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(track)
                    .drawBehind {
                        val band = size.width * 0.6f
                        val start = x * size.width - band / 2
                        drawRect(
                            Brush.horizontalGradient(
                                0f to light.copy(alpha = 0f),
                                0.5f to light.copy(alpha = 0.4f),
                                1f to light.copy(alpha = 0f),
                                startX = start,
                                endX = start + band,
                            ),
                        )
                    },
            )
        }
    }
}
