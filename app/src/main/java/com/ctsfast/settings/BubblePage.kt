// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas as NativeCanvas
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.DrawableRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ctsfast.R
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.bubble.Blob
import com.ctsfast.entry.bubble.Bubble
import com.ctsfast.entry.bubble.BubblePainter
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.entry.bubble.QsTiles
import com.ctsfast.trigger.TriggerConfig
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun LazyListScope.bubblePage(refreshTick: Int, power: BubblePower) {
    item { BubbleLook() }
    item { BubbleBehaviour(refreshTick, power) }
    item { KeepAliveTip() }
}

// ---- On / off -----------------------------------------------------------------------------------

/**
 * The floating button's on/off switch, with the permissions turning it on needs (drawing over other
 * apps, then notifications). Shared by the home card, its checklist and the Bubble page's header.
 */
@Stable
internal class BubblePower(private val context: Context) {
    /**
     * The user's wish, KEY_ENABLED, which every on/off path records (the switches, the X, the
     * notification's "Tắt", the QS tile, the shortcut). Asking whether the service is running instead
     * gives the wrong answer while it is still starting or stopping.
     */
    var on by mutableStateOf(wanted())
        private set
    var canDraw by mutableStateOf(Bubble.canDrawOverlays(context))
        private set
    private var pendingEnable = false
    /** Asks for the notification permission, then calls [started]. */
    internal var requestNotifications: () -> Unit = { started() }

    private fun wanted() = Bubble.isEnabled(context) && Bubble.canDrawOverlays(context)

    fun set(wanted: Boolean) {
        if (wanted) {
            enable()
        } else {
            Bubble.stop(context)
            on = false
        }
    }

    private fun enable() {
        when {
            !Bubble.canDrawOverlays(context) -> {
                pendingEnable = true
                SystemChecks.openOverlayPermissionSettings(context)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                requestNotifications()
            else -> started()
        }
    }

    /** After the notification question. Denied only hides the notification; the button still works. */
    fun started() {
        on = Bubble.start(context)
    }

    /** On resume: re-read, and coming back from the overlay permission screen, finish what the switch started. */
    fun refresh() {
        canDraw = Bubble.canDrawOverlays(context)
        on = wanted()
        if (pendingEnable && canDraw) {
            pendingEnable = false
            enable()
        }
    }

    fun follow(enabled: Boolean) {
        on = enabled
    }
}

@Composable
internal fun rememberBubblePower(refreshTick: Int): BubblePower {
    val context = LocalContext.current
    // One state for the life of the screen, only re-read on resume: re-creating it there (as a keyed
    // remember did) left the listener below updating a stale copy, so the switch stopped following
    // a drag onto the X and the next tap did the opposite of what it showed.
    val power = remember { BubblePower(context) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        power.started()
    }
    SideEffect { power.requestNotifications = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) } }
    LaunchedEffect(refreshTick) { power.refresh() }
    val prefs = remember { TriggerConfig.prefs(context) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == BubbleSettings.KEY_ENABLED) power.follow(p.getBoolean(key, false))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return power
}

// ---- The orb in Settings ------------------------------------------------------------------------

/**
 * The orb as the floating button draws it, [size] across, for [settings]' colour, at [alpha]. It
 * takes [size] in the layout; its halo spills past that.
 */
@Composable
internal fun Orb(size: Dp, settings: BubbleSettings, modifier: Modifier = Modifier, alpha: Float = 1f) {
    val context = LocalContext.current
    val painter = remember { BubblePainter(context) }
    val fill = BubbleSettings.resolveColor(context, settings.color, settings.randomPalette)
    val gradient = BubbleSettings.gradientFor(settings.color, settings.gradient)
    val core = BubbleSettings.orbCore(settings.color, fill, settings.gradient, settings.randomPalette)
    // Drawn on a canvas with room for the design's whole halo: faded, the drawing goes through a
    // layer clipped to the canvas, which would cut a halo that only spilled past its bounds.
    val reach = 2f * BubblePainter.DESIGN_HALO_EXTENT
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.requiredSize(size * reach).alpha(alpha)) {
            painter.setColors(fill, gradient, core, settings.glass, settings.randomPalette)
            val d = this.size.minDimension / reach
            drawIntoCanvas { drawOrb(painter, it.nativeCanvas, center.x, center.y, d, settings.halo) }
        }
    }
}

/**
 * The orb as the overlay shows it: with [halo] ("Quầng sáng"), the design's full halo under it (the
 * overlay's halo window); without, only its light shadow.
 */
private fun drawOrb(painter: BubblePainter, canvas: NativeCanvas, cx: Float, cy: Float, d: Float, halo: Boolean) {
    if (halo) {
        painter.drawDesignHalo(canvas, cx, cy, d)
        painter.drawBubble(canvas, cx, cy, d, fittedHalo = false)
    } else {
        painter.drawBubble(canvas, cx, cy, d, glow = false)
    }
}

/** Display name of colour [choice], or null for a colour saved by an older version and no longer offered. */
internal fun colorName(choice: Int): String? = when (choice) {
    BubbleSettings.COLOR_SYSTEM -> BubbleSettings.SYSTEM_COLOR_LABEL
    BubbleSettings.COLOR_RANDOM -> BubbleSettings.RANDOM_COLOR_LABEL
    else -> BubbleSettings.PALETTE.firstOrNull { it.first == choice }?.second
}

// ---- Look ---------------------------------------------------------------------------------------

/** Preview, style, colour, size and position: one item, as they share the settings they show. */
@Composable
private fun BubbleLook() {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    var style by remember { mutableIntStateOf(prefs.getInt(BubbleSettings.KEY_STYLE, BubbleSettings.DEFAULT_STYLE)) }
    var size by remember {
        mutableFloatStateOf(
            prefs.getInt(BubbleSettings.KEY_SIZE, BubbleSettings.DEFAULT_SIZE).coerceIn(BubbleSettings.SIZE_RANGE).toFloat()
        )
    }
    var opacity by remember {
        mutableFloatStateOf(prefs.getInt(BubbleSettings.KEY_OPACITY, BubbleSettings.DEFAULT_OPACITY).toFloat())
    }
    var colorChoice by remember { mutableIntStateOf(prefs.getInt(BubbleSettings.KEY_COLOR, BubbleSettings.DEFAULT_COLOR)) }
    val colors = remember {
        // "Theo hình nền" comes first, where Android has a wallpaper accent to follow; "Ngẫu nhiên" last.
        val system = if (BubbleSettings.systemColorAvailable) {
            listOf(BubbleSettings.COLOR_SYSTEM to BubbleSettings.SYSTEM_COLOR_LABEL)
        } else {
            emptyList()
        }
        system + BubbleSettings.PALETTE + (BubbleSettings.COLOR_RANDOM to BubbleSettings.RANDOM_COLOR_LABEL)
    }
    var randomPalette by remember { mutableStateOf(BubbleSettings.load(context).randomPalette) }
    var edgeHide by remember {
        mutableFloatStateOf(
            prefs.getInt(BubbleSettings.KEY_EDGE_HIDE, BubbleSettings.DEFAULT_EDGE_HIDE)
                .coerceIn(BubbleSettings.EDGE_HIDE_RANGE).toFloat()
        )
    }
    var gradientOn by remember { mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_GRADIENT, BubbleSettings.DEFAULT_GRADIENT)) }
    var glassOn by remember { mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_GLASS, BubbleSettings.DEFAULT_GLASS)) }
    var haloOn by remember { mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_HALO, BubbleSettings.DEFAULT_HALO)) }
    fun storedVertical() = prefs.getFloat(BubbleSettings.KEY_Y, BubbleSettings.DEFAULT_Y).coerceIn(0f, 1f) * 100f
    var vertical by remember { mutableFloatStateOf(storedVertical()) }
    // The height also changes when the button is dragged or reset while this page is open: follow it.
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == BubbleSettings.KEY_Y) vertical = storedVertical()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val fill = BubbleSettings.resolveColor(context, colorChoice, randomPalette)
    val circle = style == BubbleSettings.STYLE_CIRCLE

    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        BubblePreview(
            style, fill, BubbleSettings.gradientFor(colorChoice, gradientOn),
            BubbleSettings.orbCore(colorChoice, fill, gradientOn, randomPalette), glassOn, haloOn, randomPalette,
            size.roundToInt(), opacity.roundToInt(), edgeHide.roundToInt(),
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Kiểu")
            Segmented(
                listOf(BubbleSettings.STYLE_CIRCLE to "Bong bóng", BubbleSettings.STYLE_EDGE to "Thanh mép"),
                selected = style,
            ) {
                style = it
                prefs.edit().putInt(BubbleSettings.KEY_STYLE, it).apply()
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Màu", trailing = colorName(colorChoice) ?: "Tuỳ chỉnh", trailingColor = Halo.colors.ink)
            HaloCard(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SwatchGrid(colors, colorChoice, gradientOn, randomPalette) {
                    if (it == BubbleSettings.COLOR_RANDOM) {
                        // Every tap rolls a new palette, and picks it.
                        val rolled = BubbleSettings.rollPalette()
                        randomPalette = rolled
                        BubbleSettings.saveRandomPalette(context, rolled)
                    } else {
                        prefs.edit().putInt(BubbleSettings.KEY_COLOR, it).apply()
                    }
                    colorChoice = it
                }
                Text(
                    "Màu nằm trong lõi; vỏ trắng sữa, hoặc kính tối khi máy ở chế độ tối." +
                        if (BubbleSettings.systemColorAvailable) " A = lấy theo hình nền (Material You)." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = Halo.colors.ink2,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            HaloCard {
                SwitchRow(
                    title = "Màu chuyển",
                    subtitle = "Sáng sang đậm; Google: 4 màu hoà vào nhau",
                    checked = gradientOn,
                    onChange = {
                        gradientOn = it
                        prefs.edit().putBoolean(BubbleSettings.KEY_GRADIENT, it).apply()
                    },
                    padding = RowPadding,
                )
                // Both styles share the material: glass (frosted, colour blurred inside) or plain.
                GroupDivider()
                SwitchRow(
                    title = "Hiệu ứng kính",
                    subtitle = when {
                        glassOn -> "Nền trong, màu nhoè trong lớp sương, viền sáng"
                        circle -> "Tắt: nền trơn theo giao diện máy, ngôi sao mang màu"
                        else -> "Tắt: nền trơn theo giao diện máy, dải màu rõ nét"
                    },
                    checked = glassOn,
                    onChange = {
                        glassOn = it
                        prefs.edit().putBoolean(BubbleSettings.KEY_GLASS, it).apply()
                    },
                    padding = RowPadding,
                )
                if (circle) {
                    GroupDivider()
                    SwitchRow(
                        title = "Quầng sáng",
                        subtitle = if (haloOn) "Quầng theo màu nút toả quanh bong bóng" else "Tắt: chỉ còn bóng đổ nhẹ",
                        checked = haloOn,
                        onChange = {
                            haloOn = it
                            prefs.edit().putBoolean(BubbleSettings.KEY_HALO, it).apply()
                        },
                        padding = RowPadding,
                    )
                }
            }
        }

        Section("Kích thước & vị trí", spacing = 22.dp) {
            SliderRow(
                "Kích thước", "${size.roundToInt()}%", size, BubbleSettings.SIZE_RANGE, step = 5f,
                onChange = {
                    size = it
                    prefs.edit().putInt(BubbleSettings.KEY_SIZE, it.roundToInt()).apply()
                },
                scaleLabels = listOf("${BubbleSettings.SIZE_RANGE.first}%", "${BubbleSettings.SIZE_RANGE.last}%"),
            )
            if (circle) {
                val edgePos = edgeHide.roundToInt()
                SliderRow(
                    "Vị trí so với mép",
                    when {
                        edgePos > 0 -> "+$edgePos% · ra ngoài"
                        edgePos < 0 -> "−${-edgePos}% · vào trong"
                        else -> "0 · sát mép"
                    },
                    edgeHide, BubbleSettings.EDGE_HIDE_RANGE, step = 5f,
                    onChange = {
                        edgeHide = it
                        prefs.edit().putInt(BubbleSettings.KEY_EDGE_HIDE, it.roundToInt()).apply()
                    },
                    fillFrom = 0f,
                    scaleLabels = listOf("Vào trong −50%", "Sát mép 0", "Ra ngoài +50%"),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SliderRow(
                    "Độ đậm khi nghỉ", "${opacity.roundToInt()}%", opacity, BubbleSettings.OPACITY_RANGE, step = 5f,
                    onChange = {
                        opacity = it
                        prefs.edit().putInt(BubbleSettings.KEY_OPACITY, it.roundToInt()).apply()
                    },
                )
                Hint("Mờ đi sau 2 giây không chạm để đỡ che nội dung.")
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SliderRow(
                    "Vị trí dọc",
                    when (vertical.roundToInt()) {
                        0 -> "0% · trên cùng"
                        100 -> "100% · dưới cùng"
                        else -> "${vertical.roundToInt()}%"
                    },
                    vertical, 0..100, step = 1f,
                    onChange = {
                        vertical = it
                        prefs.edit().putFloat(BubbleSettings.KEY_Y, it / 100f).apply()
                    },
                )
                TextButton(onClick = {
                    prefs.edit()
                        .putInt(BubbleSettings.KEY_SIDE, BubbleSettings.DEFAULT_SIDE)
                        .putFloat(BubbleSettings.KEY_Y, BubbleSettings.DEFAULT_Y)
                        .apply()
                }) { Text("Đặt lại vị trí nút") }
            }
        }
    }
}

/** Six swatches a row, each at most 48 dp and shrinking on narrow screens. */
@Composable
private fun SwatchGrid(
    colors: List<Pair<Int, String>>,
    selected: Int,
    gradientOn: Boolean,
    randomPalette: IntArray,
    onPick: (Int) -> Unit,
) {
    val context = LocalContext.current
    // One painter for all the swatches: each draw sets its colours before drawing.
    val painter = remember { BubblePainter(context) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        colors.chunked(SWATCHES_PER_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (choice, label) ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        val fill = BubbleSettings.resolveColor(context, choice, randomPalette)
                        val random = choice == BubbleSettings.COLOR_RANDOM
                        ColorSwatch(
                            painter = painter,
                            core = BubbleSettings.orbCore(choice, fill, gradientOn, randomPalette),
                            fill = fill,
                            // The roll button: tapping it again rolls again, so it says so.
                            label = if (random) "$label: chạm để đổi bộ màu" else label,
                            mark = if (choice == BubbleSettings.COLOR_SYSTEM) "A" else null,
                            icon = if (random) R.drawable.ic_halo_shuffle else null,
                            selected = choice == selected,
                        ) { onPick(choice) }
                    }
                }
                repeat(SWATCHES_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private const val SWATCHES_PER_ROW = 6

/**
 * A small orb of the colour; the chosen one gets an accent ring 3 dp out. [mark] (a letter) or
 * [icon] tags special choices.
 */
@Composable
private fun ColorSwatch(
    painter: BubblePainter,
    core: Array<Blob>,
    fill: Int,
    label: String,
    mark: String?,
    @DrawableRes icon: Int?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .widthIn(max = 48.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(CircleShape)
            .border(2.dp, if (selected) Halo.colors.accent else Color.Transparent, CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            painter.setColors(fill, BubbleSettings.GRADIENT_NONE, core, glass = true)
            drawIntoCanvas { painter.drawSwatch(it.nativeCanvas, center.x, center.y, this.size.minDimension) }
        }
        val markColor = if (isSystemInDarkTheme()) SWATCH_MARK_DARK else SWATCH_MARK
        if (mark != null) Text(mark, color = markColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = markColor, modifier = Modifier.size(18.dp))
    }
}

/** The "A" on the wallpaper-colour swatch: dark indigo on the milky swatch of the light theme. */
private val SWATCH_MARK = Color(0xFF2B2F6B)
/** The same on the dark-glass swatch of the dark theme. */
private val SWATCH_MARK_DARK = Color(0xFFE7EAFC)

/**
 * True-size preview over a stand-in app screen: the button docked on the right edge (clipped like a
 * real screen edge), at its idle opacity, with the edge position under the bubble.
 */
@Composable
private fun BubblePreview(
    style: Int, fillArgb: Int, gradient: Int, core: Array<Blob>, glass: Boolean, halo: Boolean, quad: IntArray,
    sizePct: Int, opacityPct: Int, edgeHidePct: Int,
) {
    // The overlay's own painter, so the preview is exactly what the button will look like.
    val context = LocalContext.current
    val painter = remember { BubblePainter(context) }
    val measurer = rememberTextMeasurer()
    val c = Halo.colors
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.sp, color = c.ink2)
    val circle = style == BubbleSettings.STYLE_CIRCLE
    Box(
        Modifier
            .fillMaxWidth()
            .height(232.dp)
            .clip(CardShape)
            .background(c.surface3),
    ) {
        // A stand-in app screen behind the button.
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 64.dp, top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PreviewLine(0.6f, 12.dp, c.previewLine)
            PreviewLine(0.92f, 10.dp, c.previewLine2)
            PreviewLine(0.84f, 10.dp, c.previewLine2)
            Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(72.dp).clip(RoundedCornerShape(12.dp)).background(c.previewLine2))
            PreviewLine(0.7f, 10.dp, c.previewLine2)
        }
        val scale = sizePct / 100f
        // Where the bubble's centre sits from the right edge: the docking rule of FloatingButtonService
        // (half its window in from the edge, minus how far the window lies past the edge).
        fun circleInset(density: Float): Float {
            val d = BubbleSettings.CIRCLE_DIAMETER_DP * density * scale
            val pad = BubbleSettings.CIRCLE_PADDING_DP * density * scale
            val gap = BubbleSettings.CIRCLE_EDGE_GAP_DP * density
            return pad + d / 2f - BubbleSettings.circleEdgeShift(d, pad, gap, edgeHidePct)
        }
        Canvas(Modifier.fillMaxWidth().height(232.dp).alpha(opacityPct / 100f)) {
            painter.setColors(fillArgb, gradient, core, glass, quad)
            val y = size.height * PREVIEW_CENTER
            drawIntoCanvas { cv ->
                if (circle) {
                    val d = BubbleSettings.CIRCLE_DIAMETER_DP.dp.toPx() * scale
                    drawOrb(painter, cv.nativeCanvas, size.width - circleInset(density), y, d, halo)
                } else {
                    val w = BubbleSettings.PILL_WIDTH_DP.dp.toPx() * scale
                    val h = BubbleSettings.PILL_HEIGHT_DP.dp.toPx() * scale
                    painter.drawTab(cv.nativeCanvas, size.width, y, w, h, BubbleSettings.SIDE_RIGHT)
                }
            }
        }
        if (circle) {
            // Edge position under the bubble, at full opacity.
            Canvas(Modifier.fillMaxWidth().height(232.dp)) {
                val text = when {
                    edgeHidePct > 0 -> "+$edgeHidePct%"
                    edgeHidePct < 0 -> "−${abs(edgeHidePct)}%"
                    else -> "0%"
                }
                val layout = measurer.measure(text, labelStyle)
                val d = BubbleSettings.CIRCLE_DIAMETER_DP.dp.toPx() * scale
                val x = (size.width - circleInset(density) - layout.size.width / 2f)
                    .coerceAtMost(size.width - layout.size.width - 4.dp.toPx())
                drawText(layout, topLeft = Offset(x, size.height * PREVIEW_CENTER + d / 2f + 8.dp.toPx()))
            }
        }
        Text(
            "Xem trước · cập nhật ngay",
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 0.sp,
            color = c.ink2,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = 14.dp)
                .clip(CircleShape)
                .background(c.previewChip)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/** Vertical centre of the button in the preview, as a share of its height. */
private const val PREVIEW_CENTER = 0.534f

@Composable
private fun PreviewLine(width: Float, height: Dp, color: Color) {
    Box(Modifier.fillMaxWidth(width).height(height).clip(CircleShape).background(color))
}

// ---- Behaviour ----------------------------------------------------------------------------------

@Composable
private fun BubbleBehaviour(refreshTick: Int, power: BubblePower) {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    var hideCapture by remember {
        mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_HIDE_CAPTURE, BubbleSettings.DEFAULT_HIDE_CAPTURE))
    }
    var restoreMs by remember {
        mutableFloatStateOf(prefs.getInt(BubbleSettings.KEY_RESTORE_MS, BubbleSettings.DEFAULT_RESTORE_MS).toFloat())
    }
    var restoreOnClose by remember {
        mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_RESTORE_ON_CTS_CLOSE, BubbleSettings.DEFAULT_RESTORE_ON_CTS_CLOSE))
    }
    val usageAccess = remember(refreshTick) { SystemChecks.usageAccessGranted(context) }
    var pendingUsageAccess by remember { mutableStateOf(false) }

    // Coming back from the Usage access screen: turn on what the switch asked for, if it was granted.
    LaunchedEffect(refreshTick) {
        if (pendingUsageAccess && usageAccess) {
            pendingUsageAccess = false
            restoreOnClose = true
            prefs.edit().putBoolean(BubbleSettings.KEY_RESTORE_ON_CTS_CLOSE, true).apply()
        }
    }
    var startOnBoot by remember {
        mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_START_ON_BOOT, BubbleSettings.DEFAULT_START_ON_BOOT))
    }
    var dragToDismiss by remember {
        mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_DRAG_DISMISS, BubbleSettings.DEFAULT_DRAG_DISMISS))
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Hành vi")
        HaloCard {
            if (!power.canDraw) {
                Row(
                    Modifier.fillMaxWidth().padding(RowPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        RowText("Hiển thị trên ứng dụng khác", "Cần quyền này để nút nổi hiện lên")
                        StatusChip("Chưa cấp", Tone.WARNING)
                    }
                    SmallTonalButton("Cấp quyền") { SystemChecks.openOverlayPermissionSettings(context) }
                }
                GroupDivider()
            }
            SwitchRow(
                title = "Ẩn nút khỏi ảnh chụp CTS",
                subtitle = "Chờ nút ẩn hẳn (~1–2 khung hình) rồi mới gọi",
                checked = hideCapture,
                onChange = {
                    hideCapture = it
                    prefs.edit().putBoolean(BubbleSettings.KEY_HIDE_CAPTURE, it).apply()
                },
                padding = RowPadding,
            )
            if (hideCapture) {
                GroupDivider()
                SwitchRow(
                    title = "Hiện lại khi CTS đóng",
                    subtitle = if (restoreOnClose) "Ẩn trong lúc CTS đang mở" else "Tắt: hiện lại sau thời gian cố định",
                    checked = restoreOnClose,
                    onChange = { wanted ->
                        if (wanted && !usageAccess) {
                            pendingUsageAccess = true
                            SystemChecks.openUsageAccessSettings(context)
                        } else {
                            restoreOnClose = wanted
                            prefs.edit().putBoolean(BubbleSettings.KEY_RESTORE_ON_CTS_CLOSE, wanted).apply()
                        }
                    },
                    padding = RowPadding,
                    extra = if (restoreOnClose) {
                        {
                            if (usageAccess) {
                                StatusChip("Quyền dữ liệu sử dụng", Tone.SUCCESS)
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StatusChip("Chưa cấp quyền dữ liệu sử dụng", Tone.WARNING, Modifier.weight(1f, fill = false))
                                    SmallTonalButton("Cấp quyền") { SystemChecks.openUsageAccessSettings(context) }
                                }
                            }
                        }
                    } else {
                        null
                    },
                )
                if (!restoreOnClose || !usageAccess) {
                    GroupDivider()
                    Box(Modifier.padding(RowPadding)) {
                        SliderRow(
                            "Hiện lại nút sau khi bấm", "%.1f s".format(restoreMs / 1000f), restoreMs, BubbleSettings.RESTORE_RANGE,
                            step = 100f,
                            onChange = { restoreMs = it },
                            onDone = { prefs.edit().putInt(BubbleSettings.KEY_RESTORE_MS, restoreMs.roundToInt()).apply() },
                        )
                    }
                }
            }
            GroupDivider()
            SwitchRow(
                title = "Kéo xuống dấu X để tắt",
                subtitle = "Như bong bóng chat Messenger",
                checked = dragToDismiss,
                onChange = {
                    dragToDismiss = it
                    prefs.edit().putBoolean(BubbleSettings.KEY_DRAG_DISMISS, it).apply()
                },
                padding = RowPadding,
            )
            GroupDivider()
            SwitchRow(
                title = "Tự bật sau khi khởi động",
                subtitle = "Chỉ khi lần trước đang bật",
                checked = startOnBoot,
                onChange = {
                    startOnBoot = it
                    prefs.edit().putBoolean(BubbleSettings.KEY_START_ON_BOOT, it).apply()
                },
                padding = RowPadding,
            )
            if (QsTiles.canRequestAdd) {
                GroupDivider()
                NavRow("Thêm ô vào Trung tâm điều khiển", "Bật/tắt nút nổi ngay từ Quick Settings", onClick = {
                    QsTiles.requestAddBubbleTile(context) { message ->
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                })
            }
            GroupDivider()
            RowText("Thao tác", "Chạm: mở CTS · Giữ: cài đặt · Kéo: di chuyển", Modifier.padding(RowPadding))
        }
    }
}

/** Compact tonal action inside a row (36 dp). */
@Composable
internal fun SmallTonalButton(text: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 36.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, fontSize = 14.sp) }
}

/** The OriginOS tip: what to do when the button keeps disappearing. */
@Composable
private fun KeepAliveTip() {
    val context = LocalContext.current
    val c = Halo.colors
    Row(
        Modifier.fillMaxWidth().clip(CardShape).background(c.warningSoft).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_halo_info),
            contentDescription = null,
            tint = c.warningText,
            modifier = Modifier.padding(top = 1.dp).size(22.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("Bong bóng tự biến mất?") }
                    append(" Trên OriginOS, tắt tối ưu pin, bật Tự khởi động và khoá app trong đa nhiệm.")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = c.warningInk,
            )
            Text(
                "Mở cài đặt pin",
                style = MaterialTheme.typography.labelLarge,
                fontSize = 14.sp,
                color = c.warningInk,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clickable(role = Role.Button) { SystemChecks.openAppDetails(context, context.packageName) }
                    .padding(vertical = 4.dp),
            )
        }
    }
}
