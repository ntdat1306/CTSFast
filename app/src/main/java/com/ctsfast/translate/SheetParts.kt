// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ctsfast.settings.SheetStyle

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
 * A field of the sheet in [shape]: a [fill] and no outline, as the settings' cards; an [edge]
 * [rim] wide only when given (the accent of a field being typed in).
 */
internal fun Modifier.sheetField(style: SheetStyle, shape: Shape, fill: Color = style.fill, rim: Dp = 1.dp, edge: Brush? = null): Modifier =
    clip(shape).background(fill).then(if (edge != null) Modifier.border(rim, edge, shape) else Modifier)

/** The "Dịch" button: solid, in the accent. */
internal fun Modifier.sheetButton(style: SheetStyle, shape: Shape): Modifier = clip(shape).background(style.button)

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

/** One line of [style], as tall as it is drawn. */
@Composable
internal fun lineHeight(style: TextStyle): Dp = with(LocalDensity.current) {
    (if (style.lineHeight.isSp) style.lineHeight else style.fontSize * 1.5f).toDp()
}

/**
 * A thin bar at the right edge showing where [scroll] is, when there is more than fits (Compose
 * has none of its own). Put it before [verticalScroll] in the chain, so it stays in place.
 */
internal fun Modifier.scrollBar(scroll: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    val max = scroll.maxValue
    if (max <= 0 || max == Int.MAX_VALUE) return@drawWithContent
    val view = size.height
    val thumb = (view * view / (view + max)).coerceAtLeast(16.dp.toPx())
    val top = (view - thumb) * scroll.value / max
    val width = 3.dp.toPx()
    drawRoundRect(
        color.copy(alpha = 0.45f),
        topLeft = Offset(size.width - width, top),
        size = Size(width, thumb),
        cornerRadius = CornerRadius(width / 2),
    )
}
