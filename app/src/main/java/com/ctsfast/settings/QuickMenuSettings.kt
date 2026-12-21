// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.entry.bubble.QuickMenu
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** What [action] does, in a line, for the lists of actions. */
internal fun actionDetail(action: Int): String = when (action) {
    BubbleSettings.ACTION_CTS -> "Khoanh hoặc chạm vào thứ trên màn hình để tìm"
    BubbleSettings.ACTION_TEXT -> "Gõ hoặc dán một câu, AI dịch sang ngôn ngữ bạn chọn"
    BubbleSettings.ACTION_GEMINI -> "Mở bảng Gemini (Ask Gemini, có nút Live) như khi giữ nút nguồn"
    BubbleSettings.ACTION_NONE -> "Bỏ qua thao tác này"
    else -> "Mở trang cài đặt này"
}

/**
 * "Chạm nút nổi" on the "Thao tác" page: one action ([single]) or the quick menu ([on]), then, for
 * the menu, how it looks with the actions picked, and the actions, each with its own switch, in [order] ([actions]: the ones switched on,
 * in that order). At least one stays in. Dragged into a new order: [onOrder] as they go, [onOrderDone] after.
 */
@Composable
internal fun QuickMenuCard(
    on: Boolean,
    actions: List<Int>,
    onSwitch: (Boolean) -> Unit,
    onActions: (List<Int>) -> Unit,
    order: List<Int>,
    onOrder: (List<Int>) -> Unit,
    onOrderDone: () -> Unit,
    /** "Khoảng cách tới nút", in % of the standard distance: [onDistance] while dragged, [onDistanceDone] on letting go. */
    distancePct: Float,
    onDistance: (Float) -> Unit,
    onDistanceDone: () -> Unit,
    /** "Cỡ ô", in % of the standard tile: [onTile] while dragged, [onTileDone] on letting go. */
    tilePct: Float,
    onTile: (Float) -> Unit,
    onTileDone: () -> Unit,
    /** Off: what to pick the one action a tap does with. */
    single: @Composable () -> Unit,
) {
    HaloCard {
        // What a tap does: one action, or the menu. Double tap and hold stay theirs either way.
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Segmented(listOf(false to "Một thao tác", true to "Menu nhanh"), selected = on, onSelect = onSwitch)
            Text(
                if (on) {
                    "Các thao tác bung ra quanh nút, như AssistiveTouch; chạm vào một ô để chọn"
                } else {
                    "Chạm là làm ngay thao tác chọn dưới đây"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Halo.colors.ink2,
            )
        }
        if (!on) {
            single()
            return@HaloCard
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { QuickMenuPreview(actions, distancePct / 100f, tilePct / 100f) }
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SliderRow(
                "Cỡ ô", "${tilePct.roundToInt()}%", tilePct, BubbleSettings.MENU_TILE_RANGE, step = 5f,
                onChange = onTile,
                onDone = onTileDone,
                fillFrom = BubbleSettings.DEFAULT_MENU_TILE.toFloat(),
                scaleLabels = listOf("Nhỏ", "Lớn"),
            )
            // Of the distance for the tiles' size: the arc widens with bigger tiles on its own.
            SliderRow(
                "Khoảng cách tới nút", "${distancePct.roundToInt()}%", distancePct, BubbleSettings.MENU_DISTANCE_RANGE, step = 5f,
                onChange = onDistance,
                onDone = onDistanceDone,
                scaleLabels = listOf("Gần", "Mặc định"),
            )
        }
        GroupDivider()
        Text(
            "CÁC MỤC TRONG MENU",
            style = MaterialTheme.typography.labelSmall,
            color = Halo.colors.ink2,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
        )
        Text(
            "Kéo ⠿ để đổi thứ tự, mục đầu nằm trên cùng",
            style = MaterialTheme.typography.bodySmall,
            color = Halo.colors.ink2,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 2.dp),
        )
        MenuItemList(order, actions, onActions, onOrder, onOrderDone)
    }
}

/** The order being dragged into, ahead of the recomposition that brings it back as the list's order. */
private class Working(var list: List<Int>)

/**
 * The menu's actions, each with its switch, in [order]. Dragged by the handle at the start of the
 * row: the row lifts and follows the finger, the ones it passes slide out of its way ([onOrder] at
 * each), and it settles in its place when let go ([onOrderDone]). With TalkBack, "Chuyển lên" and
 * "Chuyển xuống" move a row too.
 */
@Composable
private fun MenuItemList(
    order: List<Int>,
    actions: List<Int>,
    onActions: (List<Int>) -> Unit,
    onOrder: (List<Int>) -> Unit,
    onOrderDone: () -> Unit,
) {
    val c = Halo.colors
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val heights = remember { mutableMapOf<Int, Int>() }
    val shifts = remember { mutableMapOf<Int, Animatable<Float, AnimationVector1D>>() }
    fun shiftOf(action: Int) = shifts.getOrPut(action) { Animatable(0f) }
    var dragged by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    val working = remember { Working(order) }
    if (dragged == null) working.list = order

    /** Swaps [action] with its neighbour [by] places off (-1 up, +1 down), which slides over to its new place. */
    fun move(action: Int, by: Int): Boolean {
        val list = working.list
        val i = list.indexOf(action)
        val j = i + by
        if (i < 0 || j !in list.indices) return false
        val other = list[j]
        val moved = list.toMutableList().apply {
            this[i] = other
            this[j] = action
        }
        working.list = moved
        // The neighbour's place jumps by the moved row's height: start it where it was, let it slide.
        val h = (heights[action] ?: 0).toFloat()
        scope.launch {
            shiftOf(other).snapTo(if (by > 0) h else -h)
            shiftOf(other).animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
        }
        onOrder(moved)
        return true
    }

    fun drop() {
        val from = offset
        settle = scope.launch {
            animate(from, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> offset = v }
            dragged = null
        }
        onOrderDone()
    }

    Column {
        order.forEach { action ->
            key(action) {
                val chosen = action in actions
                // The last one cannot go: an empty menu would leave the tap doing nothing.
                val locked = chosen && actions.size == 1
                val lifted = dragged == action
                val shape = RoundedCornerShape(18.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(if (lifted) 1f else 0f)
                        .onSizeChanged { heights[action] = it.height }
                        .graphicsLayer { translationY = if (lifted) offset else shiftOf(action).value }
                        .then(if (lifted) Modifier.shadow(10.dp, shape).background(c.surface, shape) else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .padding(start = 4.dp)
                            .size(40.dp, 48.dp)
                            .pointerInput(action) {
                                detectDragGestures(
                                    onDragStart = {
                                        settle?.cancel()
                                        dragged = action
                                        offset = 0f
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDragEnd = { drop() },
                                    onDragCancel = { drop() },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                    val list = working.list
                                    val i = list.indexOf(action)
                                    if (offset > 0f && i < list.lastIndex) {
                                        val h = heights[list[i + 1]] ?: 0
                                        if (offset > h / 2f && move(action, 1)) {
                                            offset -= h
                                        }
                                    } else if (offset < 0f && i > 0) {
                                        val h = heights[list[i - 1]] ?: 0
                                        if (-offset > h / 2f && move(action, -1)) {
                                            offset += h
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_halo_drag),
                            contentDescription = null,
                            tint = if (lifted) c.ink else c.ink2,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .semantics {
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction("Chuyển lên") { move(action, -1).also { if (it) onOrderDone() } }
                                        .takeIf { order.first() != action },
                                    CustomAccessibilityAction("Chuyển xuống") { move(action, 1).also { if (it) onOrderDone() } }
                                        .takeIf { order.last() != action },
                                )
                            }
                            .toggleable(value = chosen, enabled = !locked, role = Role.Switch) { want ->
                                onActions(order.filter { if (it == action) want else it in actions })
                            }
                            .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // One line a row: the icon and the name are enough here, what each does is on
                        // the gestures' list.
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.surface2),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(QuickMenu.iconOf(action)), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            QuickMenu.labelOf(action),
                            style = MaterialTheme.typography.bodyLarge,
                            color = c.ink,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        HaloSwitch(chosen, onCheckedChange = null, modifier = Modifier.alpha(if (locked) 0.5f else 1f))
                    }
                }
            }
        }
    }
}

/**
 * The menu as it opens on the screen, small: an app dimmed behind, the button at the right edge
 * turned into a close disc, and the actions on their arc, as [QuickMenu] lays them out: tiles
 * [tileScale] times the standard size, [distance] times the standard distance for that size.
 */
@Composable
private fun QuickMenuPreview(actions: List<Int>, distance: Float, tileScale: Float) {
    val c = Halo.colors
    val k = 0.74f
    val tileDp = QuickMenu.TILE_DP * tileScale
    val tile = (tileDp * k).dp
    // The close disc below stands for a 46 dp button (34 dp at this scale).
    val radius = k * maxOf(
        QuickMenu.distanceDp(distance * 100f, tileScale * 100f),
        QuickMenu.minDistanceDp(actions.size, 46f, tileDp),
    )
    val n = actions.size
    val step = (if (n <= 2) QuickMenu.STEP_FEW_DEG else QuickMenu.STEP_DEG) * PI.toFloat() / 180f
    // Tall enough for the arc, whatever the distance: the top and bottom tiles with a margin.
    val reach = radius * sin(((n - 1) / 2f * step).coerceAtMost(PI.toFloat() / 2f))
    val height = maxOf(160.dp, (2 * reach).dp + tile + 28.dp)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface3),
    ) {
        // An app's lines, behind the dim.
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(0.5f, 0.82f, 0.7f, 0.36f, 0.78f, 0.6f, 0.72f, 0.44f).forEach { w ->
                Box(Modifier.fillMaxWidth(w).height(10.dp).clip(CircleShape).background(c.previewLine))
            }
        }
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (Halo.dark) 0.5f else 0.32f)))
        val cx = maxWidth - 28.dp
        val cy = maxHeight / 2
        val disc = 34.dp
        Box(
            Modifier
                .offset(cx - disc / 2, cy - disc / 2)
                .size(disc)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(c.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_halo_close), contentDescription = null, tint = c.ink2, modifier = Modifier.size(14.dp))
        }
        actions.forEachIndexed { i, action ->
            // As QuickMenu.place for a button on the right: the first action at the top.
            val a = PI.toFloat() - (i - (n - 1) / 2f) * step
            val x = cx + (cos(a) * radius).dp
            val y = cy + (sin(a) * radius).dp
            Box(
                Modifier
                    .offset(x - tile / 2, y - tile / 2)
                    .size(tile)
                    .shadow(5.dp, CircleShape)
                    .clip(CircleShape)
                    .background(c.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(QuickMenu.iconOf(action)), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(tile * 0.5f))
            }
        }
    }
}
