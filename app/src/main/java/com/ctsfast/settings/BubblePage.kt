// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.ctsfast.diagnostics.GEMINI_PACKAGE
import com.ctsfast.diagnostics.GOOGLE_PACKAGE
import com.ctsfast.diagnostics.GeminiStatus
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.bubble.Blob
import com.ctsfast.entry.bubble.Bubble
import com.ctsfast.entry.bubble.BubblePainter
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.entry.bubble.OverlayNoticeHider
import com.ctsfast.entry.bubble.QsTiles
import com.ctsfast.translate.motionOff
import com.ctsfast.trigger.TriggerConfig
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** "Bong bóng": its settings in four groups, each a page of its own, so none is a long scroll. */
internal fun LazyListScope.bubbleMenu(refreshTick: Int, power: BubblePower, onNavigate: (SettingsPage?) -> Unit) {
    // First thing on the page: the QS tile and the shortcut open it when the permission is missing.
    if (!power.canDraw) item { OverlayPermissionBanner(power) }
    item { BubbleMenu(refreshTick, onNavigate) }
    // Keeping the button alive matters once it can show at all.
    if (power.canDraw) item { KeepAliveTip() }
}

internal fun LazyListScope.bubbleLookPage() {
    item { BubbleLook(sizeAndPlace = false) }
}

internal fun LazyListScope.bubbleSizePage() {
    item { BubbleLook(sizeAndPlace = true) }
}

internal fun LazyListScope.bubbleActionsPage(refreshTick: Int, power: BubblePower) {
    item { BubbleBehaviour(refreshTick, power, actions = true) }
}

internal fun LazyListScope.bubbleBehaviourPage(refreshTick: Int, power: BubblePower) {
    item { BubbleBehaviour(refreshTick, power, actions = false) }
}

/** The four groups, each with what is set in it now. */
@Composable
private fun BubbleMenu(refreshTick: Int, onNavigate: (SettingsPage?) -> Unit) {
    val context = LocalContext.current
    // Re-read on coming back from a group (navigating bumps the tick).
    val s = remember(refreshTick) { BubbleSettings.load(context) }
    val form = when (s.style) {
        BubbleSettings.STYLE_CIRCLE -> "Bong bóng · ${designName(s.design, BubbleSettings.DESIGNS)}"
        BubbleSettings.STYLE_SPARK -> "Tia sáng"
        else -> "Thanh mép · ${designName(s.tabDesign, BubbleSettings.TAB_DESIGNS)}"
    }
    val place = when {
        !BubbleSettings.isRound(s.style) -> "sát mép"
        s.edgeHidePct > 0 -> "ẩn vào mép"
        s.edgeHidePct < 0 -> "cách mép"
        else -> "bám mép"
    }
    val groups = listOf(
        MenuEntry(R.drawable.ic_halo_bubble, true, SettingsPage.BUBBLE_LOOK.title, "$form · ${colorName(s.color) ?: "Màu tuỳ chỉnh"}") {
            onNavigate(SettingsPage.BUBBLE_LOOK)
        },
        MenuEntry(R.drawable.ic_halo_sliders, true, SettingsPage.BUBBLE_SIZE.title, "${s.sizePct}% · $place · đậm ${s.idleOpacityPct}% khi nghỉ") {
            onNavigate(SettingsPage.BUBBLE_SIZE)
        },
        MenuEntry(
            R.drawable.ic_halo_play, true, SettingsPage.BUBBLE_ACTIONS.title,
            "Chạm: ${if (s.menu) "menu nhanh" else BubbleSettings.actionVerb(s.tapAction)} · Chạm đúp: ${BubbleSettings.actionVerb(s.doubleTap)} · Giữ: ${BubbleSettings.actionVerb(s.longPress)}",
        ) { onNavigate(SettingsPage.BUBBLE_ACTIONS) },
        MenuEntry(
            R.drawable.ic_halo_bolt, true, SettingsPage.BUBBLE_BEHAVIOUR.title,
            "Ẩn khi chụp, kéo để tắt, tự bật",
        ) { onNavigate(SettingsPage.BUBBLE_BEHAVIOUR) },
    )
    MenuCard(groups)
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
            painter.setCorner(BubbleSettings.cornerFor(settings))
            val d = this.size.minDimension / reach
            drawIntoCanvas {
                drawOrb(painter, it.nativeCanvas, center.x, center.y, d, settings.halo, settings.design, settings.style == BubbleSettings.STYLE_SPARK)
            }
        }
    }
}

/**
 * The orb as the overlay shows it: with [halo] ("Quầng sáng"), the design's full halo under it (the
 * overlay's halo window); without, only its light shadow.
 */
private fun drawOrb(
    painter: BubblePainter, canvas: NativeCanvas, cx: Float, cy: Float, d: Float, halo: Boolean, design: Int,
    spark: Boolean = false,
) {
    if (spark) {
        painter.drawSpark(canvas, cx, cy, d)
        return
    }
    if (halo) {
        painter.drawDesignHalo(canvas, cx, cy, d)
        painter.drawBubble(canvas, cx, cy, d, fittedHalo = false, design = design)
    } else {
        painter.drawBubble(canvas, cx, cy, d, glow = false, design = design)
    }
}

/** "Kiểu n · name" of [design] in [designs] (the bubble's or the bar's), for the picker's heading. */
internal fun designName(design: Int, designs: List<Pair<Int, String>> = BubbleSettings.DESIGNS): String {
    val index = designs.indexOfFirst { it.first == design }.coerceAtLeast(0)
    return "Kiểu ${index + 1} · ${designs[index].second}"
}

/** Display name of colour [choice], or null for a colour saved by an older version and no longer offered. */
internal fun colorName(choice: Int): String? = when (choice) {
    BubbleSettings.COLOR_SYSTEM -> BubbleSettings.SYSTEM_COLOR_LABEL
    BubbleSettings.COLOR_RANDOM -> BubbleSettings.RANDOM_COLOR_LABEL
    else -> BubbleSettings.PALETTE.firstOrNull { it.first == choice }?.second
}

// ---- Look ---------------------------------------------------------------------------------------

/**
 * The button's look over its preview: its form, design and colour, or ([sizeAndPlace]) its size,
 * place and opacity. One composable for both, as the preview shows the settings of each.
 */
@Composable
private fun BubbleLook(sizeAndPlace: Boolean) {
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
    var colorChoice by remember { mutableIntStateOf(BubbleSettings.colorChoice(prefs)) }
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
    var corner by remember {
        mutableFloatStateOf(prefs.getInt(BubbleSettings.KEY_CORNER, BubbleSettings.DEFAULT_CORNER).toFloat())
    }
    var sparkCorner by remember {
        mutableFloatStateOf(prefs.getInt(BubbleSettings.KEY_SPARK_CORNER, BubbleSettings.DEFAULT_SPARK_CORNER).toFloat())
    }
    // Always a gradient: "Màu chuyển" is no longer a setting.
    val gradientOn = BubbleSettings.DEFAULT_GRADIENT
    var glassOn by remember { mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_GLASS, BubbleSettings.DEFAULT_GLASS)) }
    var haloOn by remember { mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_HALO, BubbleSettings.DEFAULT_HALO)) }
    var design by remember { mutableIntStateOf(BubbleSettings.load(context).design) }
    var tabDesign by remember { mutableIntStateOf(BubbleSettings.load(context).tabDesign) }
    // The first design of either style is the original, the only one the glass switch applies to.
    // The star has no glass: it is only its colour.
    val originalDesign = when (style) {
        BubbleSettings.STYLE_CIRCLE -> design == BubbleSettings.DESIGN_ORB
        BubbleSettings.STYLE_SPARK -> false
        else -> tabDesign == BubbleSettings.TAB_GLASS
    }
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
    val spark = style == BubbleSettings.STYLE_SPARK
    val round = BubbleSettings.isRound(style)

    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        BubblePreview(
            style, fill, BubbleSettings.gradientFor(colorChoice, gradientOn),
            BubbleSettings.orbCore(colorChoice, fill, gradientOn, randomPalette), glassOn, haloOn, randomPalette,
            size.roundToInt(), opacity.roundToInt(), edgeHide.roundToInt(), design, tabDesign,
            (if (spark) sparkCorner else corner).roundToInt(),
        )

        if (!sizeAndPlace) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // "Dạng nút", not "Kiểu": the bubble's designs below are "Kiểu 1…3".
                Overline("Dạng nút")
                Segmented(
                    listOf(
                        BubbleSettings.STYLE_CIRCLE to "Bong bóng",
                        BubbleSettings.STYLE_SPARK to "Tia sáng",
                        BubbleSettings.STYLE_EDGE to "Thanh mép",
                    ),
                    selected = style,
                ) {
                    style = it
                    prefs.edit().putInt(BubbleSettings.KEY_STYLE, it).apply()
                }
        }

        // The designs of the chosen style: the bubble's, or the bar's (the star has only one).
        if (!spark) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val designs = if (circle) BubbleSettings.DESIGNS else BubbleSettings.TAB_DESIGNS
            val current = if (circle) design else tabDesign
            Overline(
                if (circle) "Mẫu bong bóng" else "Mẫu thanh mép",
                trailing = designName(current, designs),
                trailingColor = Halo.colors.ink,
            )
            DesignPicker(
                designs = designs,
                tab = !circle,
                selected = current,
                fill = fill,
                gradient = BubbleSettings.gradientFor(colorChoice, gradientOn),
                core = BubbleSettings.orbCore(colorChoice, fill, gradientOn, randomPalette),
                glass = glassOn,
                quad = randomPalette,
                corner = corner.roundToInt(),
            ) {
                if (circle) {
                    design = it
                    prefs.edit().putInt(BubbleSettings.KEY_DESIGN, it).apply()
                } else {
                    tabDesign = it
                    prefs.edit().putInt(BubbleSettings.KEY_TAB_DESIGN, it).apply()
                }
            }
        }

        // "Độ bo góc": the background of the bubble designs, or the star's square, from square to round.
        if (round && !sizeAndPlace) Section(null) {
            val value = if (spark) sparkCorner else corner
            SliderRow(
                "Độ bo góc",
                if (value.roundToInt() >= 100) "Tròn" else "${value.roundToInt()}%",
                value, BubbleSettings.CORNER_RANGE, step = 5f,
                onChange = {
                    if (spark) sparkCorner = it else corner = it
                    prefs.edit().putInt(if (spark) BubbleSettings.KEY_SPARK_CORNER else BubbleSettings.KEY_CORNER, it.roundToInt()).apply()
                },
                scaleLabels = listOf("Vuông", "Tròn"),
            )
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
            }
            // Both styles share the material: glass (frosted, colour blurred inside) or plain. The
            // other designs have their own material, so it only shows for each style's Kiểu 1.
            if (originalDesign || circle) HaloCard {
                if (originalDesign) {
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
                }
                if (circle) {
                    if (originalDesign) GroupDivider()
                    SwitchRow(
                        title = "Quầng sáng",
                        subtitle = if (haloOn) "Quầng theo màu nút toả quanh bong bóng" else "Tắt: chỉ còn bóng xám nhạt dưới nút",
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

        }

        if (sizeAndPlace) Section(null, spacing = 22.dp) {
            SliderRow(
                "Kích thước", "${size.roundToInt()}%", size, BubbleSettings.SIZE_RANGE, step = 5f,
                onChange = {
                    size = it
                    prefs.edit().putInt(BubbleSettings.KEY_SIZE, it.roundToInt()).apply()
                },
                scaleLabels = listOf("${BubbleSettings.SIZE_RANGE.first}%", "${BubbleSettings.SIZE_RANGE.last}%"),
            )
            if (round) {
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
        val markColor = if (Halo.dark) SWATCH_MARK_DARK else SWATCH_MARK
        if (mark != null) Text(mark, color = markColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = markColor, modifier = Modifier.size(18.dp))
    }
}

/** The "A" on the wallpaper-colour swatch: dark indigo on the milky swatch of the light theme. */
private val SWATCH_MARK = Color(0xFF2B2F6B)
/** The same on the dark-glass swatch of the dark theme. */
private val SWATCH_MARK_DARK = Color(0xFFE7EAFC)

/**
 * "Mẫu bong bóng" / "Mẫu thanh mép": one tile per design in [designs], each drawing the bubble (or,
 * with [tab], the bar, free-floating) in the chosen colour with the overlay's own painter, "Kiểu n"
 * under it; the chosen tile gets the accent ring.
 */
@Composable
private fun DesignPicker(
    designs: List<Pair<Int, String>>,
    tab: Boolean,
    selected: Int,
    fill: Int,
    gradient: Int,
    core: Array<Blob>,
    glass: Boolean,
    quad: IntArray,
    corner: Int,
    onPick: (Int) -> Unit,
) {
    val context = LocalContext.current
    val painter = remember { BubblePainter(context) }
    val tilePx = with(LocalDensity.current) { TILE_SIZE.roundToPx() }
    val c = Halo.colors
    HaloCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            designs.forEachIndexed { index, (design, name) ->
                val isSelected = design == selected
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .border(2.dp, if (isSelected) c.accent else Color.Transparent, RoundedCornerShape(16.dp))
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onPick(design) })
                        .semantics { contentDescription = "Kiểu ${index + 1}, $name" }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Drawn once on the CPU into a bitmap (again only when the colour, design or theme
                    // changes): every design brings its own gradients and blurs, and drawing them all
                    // at once on the GPU means compiling many shader programs as the page opens.
                    val dark = Halo.dark
                    val tile = remember(design, tab, fill, gradient, core.contentHashCode(), glass, quad.contentHashCode(), dark, tilePx, corner) {
                        designTile(painter, tilePx, tab, design, fill, gradient, core, glass, quad, corner)
                    }
                    Image(tile, contentDescription = null, modifier = Modifier.size(TILE_SIZE))
                    Text(
                        "Kiểu ${index + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) c.ink else c.ink2,
                    )
                }
            }
        }
    }
}

private val TILE_SIZE = 56.dp

/**
 * One picker tile, [px] square: the bubble with room for its shadow, or the bar (free-floating) at
 * the tile's height less room for its shadow, in the given colours, drawn on a software canvas.
 */
private fun designTile(
    painter: BubblePainter, px: Int, tab: Boolean, design: Int,
    fill: Int, gradient: Int, core: Array<Blob>, glass: Boolean, quad: IntArray, corner: Int,
): ImageBitmap {
    val bitmap = Bitmap.createBitmap(px.coerceAtLeast(1), px.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = NativeCanvas(bitmap)
    painter.setColors(fill, gradient, core, glass, quad)
    painter.setCorner(corner)
    val c = px / 2f
    if (tab) {
        val h = px * BubbleSettings.PILL_HEIGHT_DP.toFloat() / BubbleSettings.EDGE_WINDOW_HEIGHT_DP
        val w = h * BubbleSettings.PILL_WIDTH_DP / BubbleSettings.PILL_HEIGHT_DP
        painter.drawTab(canvas, c, c, w, h, attachedSide = null, design)
    } else {
        val d = px * BubbleSettings.CIRCLE_DIAMETER_DP.toFloat() /
            (BubbleSettings.CIRCLE_DIAMETER_DP + 2f * BubbleSettings.CIRCLE_PADDING_DP)
        painter.drawBubble(canvas, c, c, d, glow = false, design = design)
    }
    return bitmap.asImageBitmap()
}

/**
 * True-size preview over a stand-in app screen: the button docked on the right edge (clipped like a
 * real screen edge), at its idle opacity, with the edge position under the bubble.
 */
@Composable
private fun BubblePreview(
    style: Int, fillArgb: Int, gradient: Int, core: Array<Blob>, glass: Boolean, halo: Boolean, quad: IntArray,
    sizePct: Int, opacityPct: Int, edgeHidePct: Int, design: Int, tabDesign: Int, cornerPct: Int,
) {
    // The overlay's own painter, so the preview is exactly what the button will look like.
    val context = LocalContext.current
    val painter = remember { BubblePainter(context) }
    val measurer = rememberTextMeasurer()
    val c = Halo.colors
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.sp, color = c.ink2)
    val circle = BubbleSettings.isRound(style)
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
            painter.setCorner(cornerPct)
            val y = size.height * PREVIEW_CENTER
            drawIntoCanvas { cv ->
                if (circle) {
                    val d = BubbleSettings.CIRCLE_DIAMETER_DP.dp.toPx() * scale
                    drawOrb(painter, cv.nativeCanvas, size.width - circleInset(density), y, d, halo, design, style == BubbleSettings.STYLE_SPARK)
                } else {
                    val w = BubbleSettings.PILL_WIDTH_DP.dp.toPx() * scale
                    val h = BubbleSettings.PILL_HEIGHT_DP.dp.toPx() * scale
                    painter.drawTab(cv.nativeCanvas, size.width, y, w, h, BubbleSettings.SIDE_RIGHT, tabDesign)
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
private fun BubbleBehaviour(refreshTick: Int, power: BubblePower, actions: Boolean) {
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
    var showHints by remember { mutableStateOf(BubbleSettings.showHints(context)) }
    val initial = remember { BubbleSettings.load(context) }
    var tapAction by remember { mutableIntStateOf(initial.tapAction) }
    var longPress by remember { mutableIntStateOf(initial.longPress) }
    var doubleTap by remember { mutableIntStateOf(initial.doubleTap) }
    var menuOn by remember { mutableStateOf(initial.menu) }
    var menuActions by remember { mutableStateOf(initial.menuActions) }
    var menuOrder by remember { mutableStateOf(initial.menuOrder) }
    var menuDistance by remember { mutableFloatStateOf(initial.menuDistancePct.toFloat()) }
    var menuTile by remember { mutableFloatStateOf(initial.menuTilePct.toFloat()) }
    // Re-read on resume: the user may just have installed Gemini or changed the default assistant.
    val gemini = remember(refreshTick) { SystemChecks.gemini(context) }

    // "Thao tác" ([actions]): what a tap and a hold do. "Hành vi": everything else about how it behaves.
    if (actions) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // A tap: one action or the quick menu. The other gestures work with both, as on AssistiveTouch.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("Chạm nút nổi")
                QuickMenuCard(
                    on = menuOn,
                    actions = menuActions,
                    order = menuOrder,
                    onSwitch = {
                        menuOn = it
                        prefs.edit().putBoolean(BubbleSettings.KEY_MENU, it).apply()
                    },
                    onActions = {
                        menuActions = it
                        BubbleSettings.saveMenuActions(context, it)
                    },
                    onOrder = { order ->
                        menuOrder = order
                        menuActions = order.filter { it in menuActions }
                    },
                    onOrderDone = { BubbleSettings.saveMenuOrder(context, menuOrder) },
                    distancePct = menuDistance,
                    onDistance = { menuDistance = it },
                    onDistanceDone = { prefs.edit().putInt(BubbleSettings.KEY_MENU_DISTANCE, menuDistance.roundToInt()).apply() },
                    tilePct = menuTile,
                    onTile = { menuTile = it },
                    onTileDone = {
                        prefs.edit()
                            .putInt(BubbleSettings.KEY_MENU_TILE, menuTile.roundToInt())
                            .remove(BubbleSettings.LEGACY_KEY_MENU_TILE_52)
                            .apply()
                    },
                    single = {
                        ActionChoice("Thao tác khi chạm", tapAction) {
                            tapAction = it
                            prefs.edit().putInt(BubbleSettings.KEY_TAP_ACTION, it).apply()
                        }
                    },
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("Cử chỉ khác")
                BubbleGestures(menuOn, doubleTap, longPress, prefs,
                    onDoubleTap = { doubleTap = it }, onLongPress = { longPress = it })
            }
            // Whether Gemini can open, in its own section that says which gestures it is for.
            val geminiUses = listOfNotNull(
                "chạm nút nổi".takeIf { !menuOn && tapAction == BubbleSettings.ACTION_GEMINI },
                "menu nhanh".takeIf { menuOn && BubbleSettings.ACTION_GEMINI in menuActions },
                "chạm đúp".takeIf { doubleTap == BubbleSettings.ACTION_GEMINI },
                "giữ nút nổi".takeIf { longPress == BubbleSettings.ACTION_GEMINI },
            )
            if (geminiUses.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Overline("Gemini")
                    HaloCard {
                        Column(Modifier.padding(RowPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            RowText("Kiểm tra Gemini", "Đang dùng ở: " + geminiUses.joinToString(", "))
                            GeminiReadiness(gemini)
                        }
                    }
                }
            }
        }
        return
    }
    HaloCard {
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
                        "Hiện lại nút sau khi gọi CTS", "%.1f s".format(restoreMs / 1000f), restoreMs, BubbleSettings.RESTORE_RANGE,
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
            title = "Hiện chữ hướng dẫn",
            subtitle = if (showHints) {
                "Chữ dưới dấu X khi kéo, thông báo khi bật/tắt nút nổi"
            } else {
                "Tắt: chỉ còn dấu X, không có chữ; vẫn báo khi có lỗi"
            },
            checked = showHints,
            onChange = {
                showHints = it
                prefs.edit().putBoolean(BubbleSettings.KEY_SHOW_HINTS, it).apply()
            },
            padding = RowPadding,
        )
        GroupDivider()
        OverlayNoticeRow(refreshTick)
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
    }
}

/**
 * Hides Android's own "displaying over other apps" notification (see [OverlayNoticeHider]). Turning it
 * on without Notification access opens that screen, and finishes when the user comes back with it.
 */
@Composable
private fun OverlayNoticeRow(refreshTick: Int) {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    val granted = remember(refreshTick) { OverlayNoticeHider.accessGranted(context) }
    var on by remember {
        mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_HIDE_OVERLAY_NOTICE, BubbleSettings.DEFAULT_HIDE_OVERLAY_NOTICE))
    }
    var pending by remember { mutableStateOf(false) }
    // Came back without the access: Android 13+ blocks it for apps not installed from a store.
    var refused by remember { mutableStateOf(false) }
    fun save(value: Boolean) {
        on = value
        prefs.edit().putBoolean(BubbleSettings.KEY_HIDE_OVERLAY_NOTICE, value).apply()
        OverlayNoticeHider.sync(context)
    }
    fun ask() {
        pending = true
        SystemChecks.openNotificationAccessSettings(context, OverlayNoticeHider.component(context))
    }
    LaunchedEffect(refreshTick) {
        if (granted) refused = false
        if (pending) {
            pending = false
            if (granted) save(true) else refused = true
        }
    }
    SwitchRow(
        title = "Ẩn thông báo hiển thị trên ứng dụng khác",
        subtitle = if (on) "Chỉ ẩn thông báo này, không đọc thông báo khác" else "Android tự hiện khi nút nổi bật. Cần quyền truy cập thông báo",
        checked = on,
        onChange = { wanted -> if (wanted && !granted) ask() else save(wanted) },
        padding = RowPadding,
        extra = when {
            granted -> null
            refused && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                {
                    Hint("Máy không cho bật? Mở Thông tin app → ⋮ → Cho phép chế độ cài đặt bị hạn chế, rồi bật lại.")
                    SmallTonalButton("Thông tin app") { SystemChecks.openAppDetails(context, context.packageName) }
                }
            }
            on -> {
                {
                    StatusChip("Chưa cấp quyền truy cập thông báo", Tone.WARNING)
                    SmallTonalButton("Cấp quyền") { ask() }
                }
            }
            else -> null
        },
    )
}

/**
 * "Cử chỉ khác": double tap, hold and drag. They work the same whether a tap does one action or
 * opens the quick menu, so they are always here.
 */
@Composable
private fun BubbleGestures(
    menuOn: Boolean,
    doubleTap: Int,
    longPress: Int,
    prefs: SharedPreferences,
    onDoubleTap: (Int) -> Unit,
    onLongPress: (Int) -> Unit,
) {
    HaloCard {
        ActionChoice(
            "Chạm đúp nút nổi",
            doubleTap,
            hint = when {
                doubleTap == BubbleSettings.ACTION_NONE -> null
                menuOn -> "Có chạm đúp thì menu nhanh mở chậm hơn khoảng 0,3 giây, để chờ xem bạn có chạm tiếp không."
                else -> "Khi có thao tác chạm đúp, chạm một lần sẽ chờ khoảng 0,3 giây để xem bạn có chạm tiếp không."
            },
        ) {
            onDoubleTap(it)
            prefs.edit().putInt(BubbleSettings.KEY_DOUBLE_TAP, it).apply()
        }
        GroupDivider()
        ActionChoice("Giữ nút nổi", longPress) {
            onLongPress(it)
            prefs.edit().putInt(BubbleSettings.KEY_LONG_PRESS, it).apply()
        }
        GroupDivider()
        RowText(
            "Kéo nút nổi",
            "Di chuyển nút đến chỗ khác trên màn hình",
            Modifier.padding(RowPadding),
        )
    }
}

/**
 * A gesture of the button ([title]) and the action it does: a select, its sheet listing every action
 * with its icon and what it does.
 */
@Composable
private fun ActionChoice(title: String, selected: Int, hint: String? = null, onSelect: (Int) -> Unit) {
    Column(Modifier.padding(RowPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HaloSelect(
            label = title,
            options = BubbleSettings.ACTIONS.map { (action, name) ->
                SelectOption(
                    value = action,
                    label = if (action == BubbleSettings.ACTION_CTS) "Circle to Search" else name,
                    detail = actionDetail(action),
                    icon = when (action) {
                        BubbleSettings.ACTION_CTS -> R.drawable.ic_action_cts
                        BubbleSettings.ACTION_TEXT -> R.drawable.ic_action_text
                        BubbleSettings.ACTION_GEMINI -> R.drawable.ic_provider_gemini
                        BubbleSettings.ACTION_NONE -> R.drawable.ic_halo_close
                        else -> R.drawable.ic_action_settings
                    },
                    iconTinted = action == BubbleSettings.ACTION_NONE,
                )
            },
            selected = selected,
            onSelect = onSelect,
        )
        if (hint != null) Hint(hint)
    }
}

/**
 * Under the "Gemini" choice: whether the panel can open now, and the one button that fixes the first
 * missing piece (install or enable Gemini / the Google app, pick the default assistant). The button
 * itself shows the same message as a toast and brings the user here when something is missing.
 */
@Composable
private fun GeminiReadiness(status: GeminiStatus) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (status.ready) {
            StatusChip("Sẵn sàng · Gemini ${status.geminiVersion ?: ""}".trimEnd(), Tone.SUCCESS)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip(status.problem ?: "", Tone.WARNING, Modifier.weight(1f, fill = false))
                when {
                    !status.androidOk -> Unit
                    !status.geminiInstalled -> SmallTonalButton("Cài Gemini") { SystemChecks.openPlayStore(context, GEMINI_PACKAGE) }
                    !status.geminiEnabled -> SmallTonalButton("Bật") { SystemChecks.openAppDetails(context, GEMINI_PACKAGE) }
                    !status.googleInstalled -> SmallTonalButton("Cài Google") { SystemChecks.openPlayStore(context, GOOGLE_PACKAGE) }
                    !status.googleEnabled -> SmallTonalButton("Bật") { SystemChecks.openAppDetails(context, GOOGLE_PACKAGE) }
                    else -> SmallTonalButton("Chọn trợ lý") { SystemChecks.openDefaultAppsSettings(context) }
                }
            }
        }
        Hint("Thao tác Gemini mở bảng của trợ lý đang chọn trong Google app. Nếu bảng hiện ra là Google Assistant cũ, mở app Gemini và chuyển sang Gemini.")
    }
}

/**
 * The floating button cannot show without "Hiển thị trên ứng dụng khác": says so at the top of the
 * Bubble page, with the way to grant it. Granted, back here, the button turns on (what the tile or
 * the shortcut that led here was for), as the header's switch does.
 */
@Composable
private fun OverlayPermissionBanner(power: BubblePower) {
    val c = Halo.colors
    // On showing, the card's fill flashes twice (~1.6 s) to the warning's light yellow ([HaloColors.warningSoft]),
    // to catch the eye; then rests white. Not at all with the phone's animations off.
    val flash = remember { Animatable(0f) }
    val still = motionOff()
    LaunchedEffect(Unit) {
        if (still) return@LaunchedEffect
        // After the page has slid in, or the flash is over before it is seen.
        delay(400)
        repeat(2) {
            flash.animateTo(1f, tween(350))
            flash.animateTo(0f, tween(450))
        }
    }
    // A row as the home page's checklist has: the "!" badge, what is missing, the button.
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(lerp(c.surface, c.warningSoft, flash.value))
            .padding(vertical = 6.dp),
    ) {
        CheckRow("Quyền hiển thị", "Chưa cấp", ok = null) {
            SmallTonalButton("Cấp quyền") { power.set(true) }
        }
    }
}

/** The keep-alive tip: what to do when the phone's background cleanup keeps killing the button. */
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
                    append(" Trong cài đặt điện thoại, tắt tối ưu pin cho app này, cho phép tự khởi động và khoá app trong đa nhiệm.")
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
