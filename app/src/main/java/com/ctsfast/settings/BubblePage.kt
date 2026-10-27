// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.Manifest
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.bubble.Bubble
import com.ctsfast.entry.bubble.BubblePainter
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.entry.bubble.QsTiles
import com.ctsfast.trigger.TriggerConfig
import kotlin.math.roundToInt


internal fun LazyListScope.bubblePage(refreshTick: Int) {
    item { BubblePowerCard(refreshTick) }
    item { BubbleLookCard() }
    item { BubbleBehaviourCard(refreshTick) }
    item {
        Section("Lưu ý") {
            Hint(
                "• Chạm: mở CTS · Giữ: mở cài đặt · Kéo: di chuyển (tự hít vào mép gần nhất).\n" +
                    "• Kéo nút xuống dấu X hiện ở cuối màn hình rồi thả (hoặc hất mạnh nút về phía X) để tắt nút nổi, giống bong bóng chat Messenger. Bỏ được ở mục Hành vi.\n" +
                    "• App ngân hàng thường chỉ tự ẩn nút nổi khi bạn ở trong app đó, không chặn như với trợ năng.\n" +
                    "• Để OriginOS không tắt nút: tắt tối ưu pin cho CTS Fast, bật Tự khởi động, khoá app trong đa nhiệm."
            )
        }
    }
}

@Composable
private fun BubblePowerCard(refreshTick: Int) {
    val context = LocalContext.current
    val canDraw = remember(refreshTick) { Bubble.canDrawOverlays(context) }
    // The switch shows the user's wish, KEY_ENABLED, which every on/off path records (this switch,
    // the X, the notification's "Tắt", the QS tile, the shortcut). Asking whether the service is
    // running instead gives the wrong answer while it is still starting or stopping.
    fun wanted() = Bubble.isEnabled(context) && Bubble.canDrawOverlays(context)
    // One state for the life of the page, only re-read on resume: re-creating it there (as a keyed
    // remember did) left the listener below updating a stale copy, so the switch stopped following
    // a drag onto the X and the next tap did the opposite of what it showed.
    var on by remember { mutableStateOf(wanted()) }
    LaunchedEffect(refreshTick) { on = wanted() }
    val prefs = remember { TriggerConfig.prefs(context) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == BubbleSettings.KEY_ENABLED) on = p.getBoolean(key, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var pendingEnable by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Denied only hides the notification; the button still works.
        on = Bubble.start(context)
    }

    fun enable() {
        when {
            !Bubble.canDrawOverlays(context) -> {
                pendingEnable = true
                SystemChecks.openOverlayPermissionSettings(context)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> on = Bubble.start(context)
        }
    }

    // Coming back from the overlay permission screen: finish what the switch started.
    LaunchedEffect(refreshTick) {
        if (pendingEnable && Bubble.canDrawOverlays(context)) {
            pendingEnable = false
            enable()
        }
    }

    Section("Nút nổi", "Gọi CTS nhanh nhất mà không cần trợ năng") {
        SwitchRow(
            title = "Bật nút nổi",
            subtitle = if (on) "Đang chạy" else "Đang tắt — không tốn pin",
            checked = on,
            onChange = { wanted ->
                if (wanted) enable() else {
                    Bubble.stop(context)
                    on = false
                }
            },
        )
        StatusLine("Quyền hiển thị trên ứng dụng khác", if (canDraw) "đã cấp" else "chưa cấp", canDraw)
        if (!canDraw) {
            OutlinedButton(onClick = { SystemChecks.openOverlayPermissionSettings(context) }) { Text("Cấp quyền") }
        }
        Hint(
            "Khi bật, nút không chạy timer hay quét gì, chỉ giữ app trong bộ nhớ; tắt là giải phóng hoàn toàn. " +
                "Bật/tắt nhanh: kéo nút xuống dấu X ở cuối màn hình (nếu bật trong Hành vi), nút \"Tắt\" trên thông báo, ô \"Nút nổi CTS\" trong Trung tâm điều khiển, hoặc giữ icon app → \"Bật/tắt nút nổi\"."
        )
        if (QsTiles.canRequestAdd) {
            OutlinedButton(onClick = {
                QsTiles.requestAddBubbleTile(context) { message ->
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }) { Text("Thêm ô bật/tắt vào Trung tâm điều khiển") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BubbleLookCard() {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    var style by remember { mutableIntStateOf(prefs.getInt(BubbleSettings.KEY_STYLE, BubbleSettings.DEFAULT_STYLE)) }
    var size by remember {
        mutableFloatStateOf(prefs.getInt(BubbleSettings.KEY_SIZE, BubbleSettings.DEFAULT_SIZE).toFloat())
    }
    var opacity by remember {
        mutableFloatStateOf(prefs.getInt(BubbleSettings.KEY_OPACITY, BubbleSettings.DEFAULT_OPACITY).toFloat())
    }
    var colorChoice by remember { mutableIntStateOf(prefs.getInt(BubbleSettings.KEY_COLOR, BubbleSettings.DEFAULT_COLOR)) }
    val colors = remember {
        val system = if (BubbleSettings.systemColorAvailable) listOf(BubbleSettings.COLOR_SYSTEM to "Theo hệ thống") else emptyList()
        system + BubbleSettings.PALETTE
    }
    var edgeHide by remember {
        mutableFloatStateOf(
            prefs.getInt(BubbleSettings.KEY_EDGE_HIDE, BubbleSettings.DEFAULT_EDGE_HIDE)
                .coerceIn(BubbleSettings.EDGE_HIDE_RANGE).toFloat()
        )
    }
    var gradientOn by remember { mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_GRADIENT, BubbleSettings.DEFAULT_GRADIENT)) }
    var glassOn by remember { mutableStateOf(prefs.getBoolean(BubbleSettings.KEY_GLASS, BubbleSettings.DEFAULT_GLASS)) }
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
    val fill = BubbleSettings.resolveColor(context, colorChoice)

    Section("Giao diện", "Thay đổi áp dụng ngay cho nút đang hiện") {
        val styles = listOf(BubbleSettings.STYLE_EDGE to "Thanh mép", BubbleSettings.STYLE_CIRCLE to "Bong bóng")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            styles.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = style == value,
                    onClick = {
                        style = value
                        prefs.edit().putInt(BubbleSettings.KEY_STYLE, value).apply()
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, styles.size),
                ) { Text(label) }
            }
        }
        BubblePreview(
            style, fill, BubbleSettings.gradientFor(colorChoice, gradientOn),
            BubbleSettings.fluidPalette(colorChoice, fill, gradientOn), glassOn,
            size.roundToInt(), opacity.roundToInt(), edgeHide.roundToInt(),
        )
        if (style == BubbleSettings.STYLE_CIRCLE) {
            SwitchRow(
                title = "Hiệu ứng kính",
                subtitle = if (glassOn) {
                    "Bong bóng kính trong, quầng màu toả tròn, viền sáng"
                } else {
                    "Tắt: hình tròn nền trơn theo màu đã chọn"
                },
                checked = glassOn,
                onChange = {
                    glassOn = it
                    prefs.edit().putBoolean(BubbleSettings.KEY_GLASS, it).apply()
                },
            )
            val edgePos = edgeHide.roundToInt()
            SliderRow(
                "Vị trí so với mép",
                when {
                    edgePos > 0 -> "$edgePos% · ẩn vào mép"
                    edgePos < 0 -> "$edgePos% · vào trong"
                    else -> "0% · sát mép"
                },
                edgeHide, BubbleSettings.EDGE_HIDE_RANGE, step = 5f,
                onChange = {
                    edgeHide = it
                    prefs.edit().putInt(BubbleSettings.KEY_EDGE_HIDE, it.roundToInt()).apply()
                },
            )
            Hint(
                "Dịch bong bóng theo phần trăm đường kính, như nhau cho mép trái và mép phải. 0%: sát mép. " +
                    "Số dương: đẩy dần ra ngoài mép, 50% là khuất đúng một nửa (phần còn lộ ra vẫn chạm được). " +
                    "Số âm: kéo dần vào trong màn hình (thấy cả bóng đổ phía mép), -50% là cách mép nửa bong bóng."
            )
        }
        Text(
            "Màu: ${colors.firstOrNull { it.first == colorChoice }?.second ?: "Tuỳ chỉnh"}",
            style = MaterialTheme.typography.bodyLarge,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            colors.forEach { (choice, label) ->
                ColorSwatch(
                    fill = BubbleSettings.resolveColor(context, choice),
                    gradient = BubbleSettings.gradientFor(choice, gradientOn),
                    label = label,
                    mark = if (choice == BubbleSettings.COLOR_SYSTEM) "A" else null,
                    selected = choice == colorChoice,
                ) {
                    colorChoice = choice
                    prefs.edit().putInt(BubbleSettings.KEY_COLOR, choice).apply()
                }
            }
        }
        SwitchRow(
            title = "Màu gradient",
            subtitle = if (gradientOn) {
                "Màu chuyển từ sáng sang đậm; màu Google: 4 màu logo hoà vào nhau"
            } else {
                "Tắt: màu phẳng; màu Google: 4 mảng màu logo tách bạch"
            },
            checked = gradientOn,
            onChange = {
                gradientOn = it
                prefs.edit().putBoolean(BubbleSettings.KEY_GRADIENT, it).apply()
            },
        )
        SliderRow("Kích thước", "${size.roundToInt()}%", size, BubbleSettings.SIZE_RANGE, step = 5f, onChange = {
            size = it
            prefs.edit().putInt(BubbleSettings.KEY_SIZE, it.roundToInt()).apply()
        })
        SliderRow("Độ đậm khi không chạm", "${opacity.roundToInt()}%", opacity, BubbleSettings.OPACITY_RANGE, step = 5f, onChange = {
            opacity = it
            prefs.edit().putInt(BubbleSettings.KEY_OPACITY, it.roundToInt()).apply()
        })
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

private val googleSweepColors = BubbleSettings.GOOGLE_SWEEP.map { Color(it) }
private val googleLinearColors = BubbleSettings.GOOGLE_LINEAR.map { Color(it) }
private val googleSegmentStops = colorStops(BubbleSettings.GOOGLE_SEGMENT_STOPS, BubbleSettings.GOOGLE_SEGMENT_COLORS)
private val googleBandStops = colorStops(BubbleSettings.GOOGLE_BAND_STOPS, BubbleSettings.GOOGLE_BAND_COLORS)

private fun colorStops(stops: FloatArray, colors: IntArray): Array<Pair<Float, Color>> =
    Array(stops.size) { stops[it] to Color(colors[it]) }

/**
 * Same fill as BubbleView for a GRADIENT_* [kind], over the shape at [topLeft] / [size]; [circle]
 * picks the bubble layout (sweep / diagonal) over the pill's (top to bottom).
 */
private fun fillBrush(kind: Int, fill: Int, circle: Boolean, topLeft: Offset, size: Size): Brush {
    val bottomRight = topLeft + Offset(size.width, size.height)
    return when (kind) {
        BubbleSettings.GRADIENT_GOOGLE -> if (circle) {
            Brush.sweepGradient(googleSweepColors, topLeft + Offset(size.width / 2f, size.height / 2f))
        } else {
            Brush.verticalGradient(googleLinearColors, startY = topLeft.y, endY = bottomRight.y)
        }
        BubbleSettings.GRADIENT_GOOGLE_BLOCKS -> if (circle) {
            Brush.sweepGradient(*googleSegmentStops, center = topLeft + Offset(size.width / 2f, size.height / 2f))
        } else {
            Brush.verticalGradient(*googleBandStops, startY = topLeft.y, endY = bottomRight.y)
        }
        BubbleSettings.GRADIENT_SHADE -> {
            val shade = BubbleSettings.shadeColors(fill).map { Color(it) }
            if (circle) Brush.linearGradient(shade, topLeft, bottomRight) else Brush.verticalGradient(shade, topLeft.y, bottomRight.y)
        }
        else -> SolidColor(Color(fill))
    }
}

/** Round colour chip drawn as the button would be; [mark] tags special choices, ✓ marks the current one. */
@Composable
private fun ColorSwatch(
    fill: Int, gradient: Int, label: String, mark: String?, selected: Boolean, onClick: () -> Unit,
) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .size(44.dp)
            .border(if (selected) 3.dp else 1.dp, ring, CircleShape)
            .padding(5.dp)
            .drawBehind { drawCircle(fillBrush(gradient, fill, circle = true, Offset.Zero, size)) }
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        val shown = if (selected) "✓" else mark
        if (shown != null) {
            Text(shown, color = Color(BubbleSettings.glyphColorFor(fill)), fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

/**
 * True-size preview against a mock screen: the button is drawn docked on BOTH the left and right
 * edge (clipped like a real screen edge) so edge hiding can be checked for both sides.
 */
@Composable
private fun BubblePreview(
    style: Int, fillArgb: Int, gradient: Int, palette: IntArray, glass: Boolean,
    sizePct: Int, opacityPct: Int, edgeHidePct: Int,
) {
    // The overlay's own painter, so the preview is exactly what the button will look like.
    val context = LocalContext.current
    val painter = remember { BubblePainter(context) }
    painter.setColors(fillArgb, gradient, palette, glass)
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant, shape),
    ) {
        Canvas(Modifier.fillMaxWidth().height(140.dp).alpha(opacityPct / 100f)) {
            val scale = sizePct / 100f
            val y = size.height / 2f
            drawIntoCanvas { c ->
                val canvas = c.nativeCanvas
                if (style == BubbleSettings.STYLE_CIRCLE) {
                    val d = BubbleSettings.CIRCLE_DIAMETER_DP.dp.toPx() * scale
                    val pad = BubbleSettings.CIRCLE_PADDING_DP.dp.toPx() * scale
                    // Same docking rule as FloatingButtonService: the bubble's centre is half its
                    // window in from the edge, minus how far the window lies past the edge.
                    val gap = BubbleSettings.CIRCLE_EDGE_GAP_DP.dp.toPx()
                    val inset = pad + d / 2f - BubbleSettings.circleEdgeShift(d, pad, gap, edgeHidePct)
                    painter.drawBubble(canvas, inset, y, d)
                    painter.drawBubble(canvas, size.width - inset, y, d)
                } else {
                    val w = BubbleSettings.PILL_WIDTH_DP.dp.toPx() * scale
                    val h = BubbleSettings.PILL_HEIGHT_DP.dp.toPx() * scale
                    painter.drawTab(canvas, 0f, y, w, h, BubbleSettings.SIDE_LEFT)
                    painter.drawTab(canvas, size.width, y, w, h, BubbleSettings.SIDE_RIGHT)
                }
            }
        }
    }
}

@Composable
private fun BubbleBehaviourCard(refreshTick: Int) {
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

    Section("Hành vi") {
        SwitchRow(
            title = "Ẩn nút khỏi ảnh chụp CTS",
            subtitle = "Chờ hệ thống xác nhận nút đã ẩn (~1–2 khung hình) rồi mới gọi",
            checked = hideCapture,
            onChange = {
                hideCapture = it
                prefs.edit().putBoolean(BubbleSettings.KEY_HIDE_CAPTURE, it).apply()
            },
        )
        if (hideCapture) {
            SwitchRow(
                title = "Hiện lại nút khi CTS đóng",
                subtitle = when {
                    !restoreOnClose -> "Tắt: hiện lại sau thời gian cố định bên dưới"
                    usageAccess -> "Nút ẩn suốt lúc CTS mở, hiện lại ngay khi CTS đóng"
                    else -> "Chưa có quyền Truy cập dữ liệu sử dụng — đang dùng thời gian cố định"
                },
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
            )
            if (restoreOnClose) {
                StatusLine("Quyền truy cập dữ liệu sử dụng", if (usageAccess) "đã cấp" else "chưa cấp", usageAccess)
                if (!usageAccess) {
                    OutlinedButton(onClick = { SystemChecks.openUsageAccessSettings(context) }) { Text("Cấp quyền") }
                }
                Hint(
                    "CTS chạy như một màn hình của Google app; quyền này cho app biết khi nào màn hình đó đóng. " +
                        "App chỉ kiểm tra trong lúc nút đang ẩn (4 lần/giây), không theo dõi gì khi rảnh. " +
                        "Nếu sau 8 giây không thấy CTS mở, nút cũng hiện lại."
                )
            }
            if (!restoreOnClose || !usageAccess) {
                SliderRow(
                    "Hiện lại nút sau khi bấm", "%.1f s".format(restoreMs / 1000f), restoreMs, BubbleSettings.RESTORE_RANGE,
                    step = 100f,
                    onChange = { restoreMs = it },
                    onDone = { prefs.edit().putInt(BubbleSettings.KEY_RESTORE_MS, restoreMs.roundToInt()).apply() },
                )
            }
        }
        SwitchRow(
            title = "Kéo xuống dấu X để tắt",
            subtitle = if (dragToDismiss) {
                "Khi kéo nút, dấu X hiện ở cuối màn hình; thả hoặc hất nút vào đó để tắt nút nổi"
            } else {
                "Tắt: kéo chỉ để di chuyển nút, không hiện dấu X"
            },
            checked = dragToDismiss,
            onChange = {
                dragToDismiss = it
                prefs.edit().putBoolean(BubbleSettings.KEY_DRAG_DISMISS, it).apply()
            },
        )
        SwitchRow(
            title = "Tự bật lại sau khi khởi động máy",
            subtitle = "Chỉ khi lần trước bạn để nút bật",
            checked = startOnBoot,
            onChange = {
                startOnBoot = it
                prefs.edit().putBoolean(BubbleSettings.KEY_START_ON_BOOT, it).apply()
            },
        )
    }
}
