// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import kotlin.math.roundToInt

/**
 * Sub-pages reachable from the home list. `null` page = home. A page with a [parent] is one group of
 * that page's settings, opened from its menu; back goes to the parent.
 */
enum class SettingsPage(val title: String, val parent: SettingsPage? = null) {
    BUBBLE("Bong bóng"),
    BUBBLE_LOOK("Kiểu dáng", BUBBLE),
    BUBBLE_SIZE("Kích thước & vị trí", BUBBLE),
    BUBBLE_ACTIONS("Thao tác", BUBBLE),
    BUBBLE_BEHAVIOUR("Hành vi", BUBBLE),
    TRANSLATE("Dịch AI"),
    AI_PROVIDER("Nhà cung cấp AI", TRANSLATE),
    AI_LANGUAGE("Ngôn ngữ & câu lệnh", TRANSLATE),
    AI_LOOK("Hiển thị bản dịch", TRANSLATE),
    AI_SCREEN("Đọc màn hình", TRANSLATE),
    ASSISTANT("Trợ lý & Google app"),
    TRIGGER("Khi gọi CTS"),
    ACCESSIBILITY("Trợ năng & chạy nền"),
    APPEARANCE("Giao diện"),
    HISTORY("Lịch sử trigger"),
    ADVANCED("Nâng cao"),
    GUIDE("Hướng dẫn");

    companion object {
        fun fromName(name: String?): SettingsPage? = entries.firstOrNull { it.name == name }
    }
}

@Composable
fun SettingsScreen(
    page: SettingsPage?,
    onNavigate: (SettingsPage?) -> Unit,
    refreshTick: Int,
    onTestTrigger: () -> Unit,
) {
    BackHandler(enabled = page != null) { onNavigate(page?.parent) }
    // Saveable, so it also survives rotation / process recreation.
    val homeListState = rememberLazyListState()
    // The floating button's on/off state, shared by the home card, its checklist and the Bubble page.
    val power = rememberBubblePower(refreshTick)
    // Edge to edge: the list scrolls under the system bars, its content stays clear of them.
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    Box(Modifier.fillMaxSize().background(Halo.colors.bg)) {
        key(page) {
            // The home list keeps its scroll position across visits to sub-pages (homeListState lives
            // outside key()); each sub-page starts from the top every time it is opened.
            val listState = if (page == null) homeListState else rememberLazyListState()
            val home = if (page == null) rememberHomeStatus(refreshTick) else null
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = insets.calculateStartPadding(direction) + 20.dp,
                    top = insets.calculateTopPadding() + if (page == null) 28.dp else 20.dp,
                    end = insets.calculateEndPadding(direction) + 20.dp,
                    bottom = insets.calculateBottomPadding() + 40.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item { Header(page, onNavigate, power) }
                when (page) {
                    null -> homePage(home!!, power, onTestTrigger, onNavigate)
                    SettingsPage.BUBBLE -> bubbleMenu(refreshTick, onNavigate)
                    SettingsPage.BUBBLE_LOOK -> bubbleLookPage()
                    SettingsPage.BUBBLE_SIZE -> bubbleSizePage()
                    SettingsPage.BUBBLE_ACTIONS -> bubbleActionsPage(refreshTick, power)
                    SettingsPage.BUBBLE_BEHAVIOUR -> bubbleBehaviourPage(refreshTick, power)
                    SettingsPage.TRANSLATE -> translateMenu(refreshTick, onNavigate)
                    SettingsPage.AI_PROVIDER -> aiProviderPage(refreshTick)
                    SettingsPage.AI_LANGUAGE -> aiLanguagePage()
                    SettingsPage.AI_LOOK -> aiLookPage()
                    SettingsPage.AI_SCREEN -> aiScreenPage(refreshTick)
                    SettingsPage.ASSISTANT -> assistantPage(refreshTick)
                    SettingsPage.TRIGGER -> triggerPage()
                    SettingsPage.ACCESSIBILITY -> accessibilityPage(refreshTick)
                    SettingsPage.APPEARANCE -> appearancePage()
                    SettingsPage.HISTORY -> historyPage(refreshTick)
                    SettingsPage.ADVANCED -> advancedPage()
                    SettingsPage.GUIDE -> guidePage()
                }
            }
        }
        // The screen's background behind the status bar, so scrolled content doesn't run under its icons.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Halo.colors.bg))
    }
}

/** Home: the app name and a help button. Sub-page: back button and title (the Bubble page adds its on/off switch). */
@Composable
private fun Header(page: SettingsPage?, onNavigate: (SettingsPage?) -> Unit, power: BubblePower) {
    if (page == null) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("CTS Fast", style = MaterialTheme.typography.headlineMedium, color = Halo.colors.ink, modifier = Modifier.weight(1f))
            RoundIconButton(R.drawable.ic_halo_help, "Hướng dẫn") { onNavigate(SettingsPage.GUIDE) }
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundIconButton(R.drawable.ic_halo_back, "Quay lại") { onNavigate(page.parent) }
        Text(
            page.title,
            style = MaterialTheme.typography.titleLarge,
            color = Halo.colors.ink,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        if (page == SettingsPage.BUBBLE) {
            HaloSwitch(power.on, power::set, Modifier.semantics { contentDescription = "Bật nút nổi" })
        }
    }
}

/** 44 dp white round button with a 22 dp icon. */
@Composable
private fun RoundIconButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.size(44.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Halo.colors.surface, contentColor = Halo.colors.ink),
    ) {
        Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(22.dp))
    }
}

// ---- Home menu (grouped list) -------------------------------------------------------------------

internal class MenuEntry(
    @param:DrawableRes val icon: Int,
    /** Accent tile (everyday settings) or a grey one (history, help, advanced). */
    val accent: Boolean,
    val title: String,
    val subtitle: String?,
    val onClick: () -> Unit,
)

/** A titled card of rows: icon tile, wrapping title, optional status line, chevron. */
@Composable
internal fun MenuGroup(title: String, entries: List<MenuEntry>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline(title)
        MenuCard(entries)
    }
}

/** A card of rows that open something (a [MenuGroup] without its title): a page's menu of groups. */
@Composable
internal fun MenuCard(entries: List<MenuEntry>) {
    HaloCard {
        entries.forEachIndexed { index, e ->
            NavRow(e.title, e.subtitle, e.onClick, icon = e.icon, accent = e.accent)
            // Inset divider that starts under the text, past the icon tile.
            if (index < entries.lastIndex) GroupDivider(start = 70.dp)
        }
    }
}

/** A row that opens something: optional icon tile, title (no maxLines: long titles wrap), status line, chevron. */
@Composable
internal fun NavRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    @DrawableRes icon: Int? = null,
    accent: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(RowPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) IconTile(icon, accent)
        RowText(title, subtitle, Modifier.weight(1f))
        Icon(painterResource(R.drawable.ic_halo_chevron), contentDescription = null, tint = Halo.colors.ink2, modifier = Modifier.size(20.dp))
    }
}

/** A row's title and one line of supporting text. */
@Composable
internal fun RowText(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = Halo.colors.ink)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Halo.colors.ink2)
    }
}

// ---- Shared building blocks ---------------------------------------------------------------------

/** Overline heading, then a padded white card ([subtitle] first inside it) with [spacing] between its parts. */
@Composable
internal fun Section(
    title: String? = null,
    subtitle: String? = null,
    spacing: Dp = 14.dp,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title != null) Overline(title)
        HaloCard(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Halo.colors.ink2)
            content()
        }
    }
}

/** A label with its state in a chip after it ([toneOf] [ok]); a long value moves the chip to its own line. */
@Composable
internal fun StatusLine(label: String, value: String, ok: Boolean?) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Halo.colors.ink)
        StatusChip(value, toneOf(ok))
    }
}

/** A checklist row with a ✓ / ! / ✕ badge, and an optional action at the right. */
@Composable
internal fun CheckRow(title: String, detail: String?, ok: Boolean?, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val tone = toneOf(ok)
        StatusBadge(tone)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontSize = MaterialTheme.typography.labelLarge.fontSize, color = Halo.colors.ink)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ok == true) Halo.colors.ink2 else toneTextColor(tone),
                )
            }
        }
        action?.invoke()
    }
}

/**
 * Title, one line of supporting text and a switch; the whole row toggles. [padding] is [RowPadding]
 * inside a group card, none inside a padded [Section]. [extra] goes under the text (e.g. a chip).
 */
@Composable
internal fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    padding: PaddingValues = PaddingValues(0.dp),
    extra: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RowText(title, subtitle)
            extra?.invoke()
        }
        HaloSwitch(checked, onCheckedChange = null)
    }
}

/**
 * Label with its value at the right, then the slider. [fillFrom] makes a two-way slider (the fill
 * runs from that value, which gets a mark); [scaleLabels] are spread under the track.
 */
@Composable
internal fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: IntRange,
    step: Float,
    onChange: (Float) -> Unit,
    onDone: () -> Unit = {},
    fillFrom: Float? = null,
    scaleLabels: List<String> = emptyList(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = Halo.colors.ink, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = Halo.colors.accent)
        }
        val start = range.first.toFloat()
        val end = range.last.toFloat()
        HaloSlider(
            value = value,
            onValueChange = { onChange(((it / step).roundToInt() * step).coerceIn(start, end)) },
            valueRange = start..end,
            fillFrom = fillFrom ?: start,
            onValueChangeFinished = onDone,
        )
        if (scaleLabels.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                scaleLabels.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontSize = MaterialTheme.typography.labelSmall.fontSize, color = Halo.colors.ink2) }
            }
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Halo.colors.ink2)
}
