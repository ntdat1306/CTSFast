// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * A panel of the "Dịch AI" overlay as a pane of frosted glass (the "Hiệu ứng kính" of the
 * "Giao diện" page): a see-through [fill], a [sheen] across its top, and a rim [rimWidth] wide
 * catching the light, bright at the top left ([rimLight]) and faint at the bottom right
 * ([rimShade]). The overlay is one window over the whole screen, so what is behind a panel
 * cannot be blurred: the fill stays mostly opaque, to keep the panel readable.
 */
internal class GlassPanelDrawable(
    private val fill: Int,
    private val rimLight: Int,
    private val rimShade: Int,
    private val sheen: Int,
    private val radius: Float,
    private val rimWidth: Float,
    /** How far down the sheen reaches, at most (px). */
    private val sheenDepth: Float,
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rimWidth
    }
    private val box = RectF()
    private val rim = RectF()

    override fun onBoundsChange(bounds: Rect) {
        box.set(bounds)
        rim.set(box)
        rim.inset(rimWidth / 2, rimWidth / 2)
        val clear = 0x00FFFFFF
        rimPaint.shader = LinearGradient(
            box.left, box.top, box.right, box.bottom,
            intArrayOf(rimLight, rimLight and clear, rimShade and clear, rimShade),
            floatArrayOf(0f, 0.42f, 0.7f, 1f),
            Shader.TileMode.CLAMP,
        )
        sheenPaint.shader = LinearGradient(
            0f, box.top, 0f, box.top + min(sheenDepth, box.height() / 2),
            sheen, sheen and clear, Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        val r = min(radius, box.height() / 2)
        canvas.drawRoundRect(box, r, r, fillPaint)
        canvas.drawRoundRect(box, r, r, sheenPaint)
        canvas.drawRoundRect(rim, r, r, rimPaint)
    }

    /** The panel's shape for its shadow, which shows faintly through the glass. */
    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, min(radius, bounds.height() / 2f))
        outline.alpha = 0.35f
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
