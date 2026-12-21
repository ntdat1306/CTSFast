// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import java.text.Normalizer
import kotlinx.coroutines.launch

/**
 * One choice of a [HaloSelect]: its value, its name, a line under it, a small tag (e.g. "Đã có key")
 * and an icon. [iconTinted]: a one-colour icon, drawn in the text's colour; otherwise it keeps its
 * own colours (a brand's logo). [iconAccent]: a one-colour icon in the app's accent. [emoji]: a character in the icon's place, on the same tile (a flag).
 * [leading] draws something else in the icon's place (a colour swatch).
 */
internal data class SelectOption<T>(
    val value: T,
    val label: String,
    val detail: String? = null,
    val badge: String? = null,
    @DrawableRes val icon: Int? = null,
    val iconTinted: Boolean = false,
    val iconAccent: Boolean = false,
    val emoji: String? = null,
    val leading: (@Composable () -> Unit)? = null,
    /** More words a search finds it by (its name in another language, a code). */
    val keywords: String = "",
)

/** [text] made easy to compare: lower case, no accents ("Tiếng Đức" → "tieng duc"). */
internal fun searchKey(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace('đ', 'd')

/** Whether [option] matches [query]: every word of it is in the name, the line under it or the keywords. */
internal fun matches(option: SelectOption<*>, query: String): Boolean {
    val words = searchKey(query).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val key = searchKey(listOfNotNull(option.label, option.detail, option.keywords).joinToString(" "))
    return words.all { it in key }
}

/** An option's icon on a small tile, so logos of any shape and colour sit alike. */
@Composable
internal fun OptionIcon(option: SelectOption<*>, tile: Dp = 36.dp) {
    option.leading?.let { leading ->
        Box(Modifier.size(tile), contentAlignment = Alignment.Center) { leading() }
        return
    }
    if (option.icon == null && option.emoji == null) return
    val c = Halo.colors
    Box(
        Modifier.size(tile).clip(RoundedCornerShape(10.dp)).background(c.surface2),
        contentAlignment = Alignment.Center,
    ) {
        val icon = option.icon
        if (icon == null) {
            // About as big as an icon would be (60 % of the tile).
            Text(option.emoji.orEmpty(), fontSize = with(LocalDensity.current) { (tile * 0.55f).toSp() })
            return@Box
        }
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = when {
                option.iconAccent -> c.accent
                option.iconTinted -> c.ink
                else -> Color.Unspecified
            },
            modifier = Modifier.size(tile * 0.6f),
        )
    }
}

/**
 * A select: a field showing the current choice (like the app's text fields, with an arrow); a tap
 * opens a bottom sheet listing every choice, as phones pick a country code. For lists too long
 * for a row of chips.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> HaloSelect(
    label: String,
    options: List<SelectOption<T>>,
    selected: T,
    sheetTitle: String = label,
    /** Drawn in the field's place, when given: the current choice, and what opens the list. */
    trigger: (@Composable (current: SelectOption<T>?, open: () -> Unit) -> Unit)? = null,
    /** When given, the list has a search field with this hint, and takes most of the screen. */
    searchHint: String? = null,
    onSelect: (T) -> Unit,
) {
    val c = Halo.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val current = options.firstOrNull { it.value == selected }

    if (trigger != null) trigger(current) { open = true } else Box {
        OutlinedTextField(
            colors = haloFieldColors(),
            value = current?.label.orEmpty(),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            leadingIcon = current?.takeIf { it.icon != null || it.emoji != null || it.leading != null }?.let { option -> { OptionIcon(option, tile = 32.dp) } },
            trailingIcon = {
                Icon(
                    painterResource(R.drawable.ic_halo_chevron),
                    contentDescription = null,
                    tint = c.ink2,
                    modifier = Modifier.size(20.dp).rotate(90f),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        // The field only shows the choice: a tap anywhere on it opens the list. (Its label sits on
        // the border, 8 dp above the box.)
        Box(
            Modifier
                .matchParentSize()
                .padding(top = 8.dp)
                .clip(OutlinedTextFieldDefaults.shape)
                .clickable(role = Role.DropdownList) { open = true }
                .semantics { contentDescription = "$label: ${current?.label.orEmpty()}" },
        )
    }

    if (open) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        fun close() {
            scope.launch { sheetState.hide() }.invokeOnCompletion { open = false }
        }
        ModalBottomSheet(
            onDismissRequest = { open = false },
            sheetState = sheetState,
            containerColor = c.surface,
            dragHandle = { BottomSheetDefaults.DragHandle(color = c.line) },
        ) {
            Text(
                sheetTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = c.ink,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
            var query by rememberSaveable { mutableStateOf("") }
            val shown = if (searchHint == null) options else options.filter { matches(it, query) }
            if (searchHint != null) SearchField(query, { query = it }, searchHint)
            LazyColumn(
                // With a search the list keeps its height as it narrows, so the field stays put.
                (if (searchHint != null) Modifier.fillMaxHeight(0.85f) else Modifier)
                    .fillMaxWidth()
                    .nestedScroll(KeepSheetAtEnd)
                    .navigationBarsPadding()
                    .imePadding(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                if (shown.isEmpty()) {
                    item {
                        Text(
                            "Không tìm thấy \"$query\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.ink2,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                        )
                    }
                }
                items(shown) { option ->
                    val chosen = option.value == selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .background(if (chosen) c.accentSoft else Color.Transparent)
                            .clickable(role = Role.RadioButton) {
                                onSelect(option.value)
                                close()
                            }
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OptionIcon(option)
                        Column(Modifier.weight(1f)) {
                            Text(
                                option.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (chosen) c.accent else c.ink,
                            )
                            option.detail?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = c.ink2)
                            }
                        }
                        option.badge?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelSmall,
                                color = c.success,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(c.successSoft)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        if (chosen) {
                            Icon(
                                painterResource(R.drawable.ic_halo_check),
                                contentDescription = "Đang chọn",
                                tint = c.accent,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Between a sheet's list and the sheet: what a scroll or fling towards the list's end leaves over
 * once the list is at its end stops here. Passed on, it pushed the sheet above its open place and
 * the sheet sprang back, again for every fast fling (the sheet jumping up and down). A pull down at
 * the list's top still reaches the sheet, which follows the finger and closes.
 */
private val KeepSheetAtEnd = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0f) Offset(0f, available.y) else Offset.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.y < 0f) Velocity(0f, available.y) else Velocity.Zero
}

/** The list's search: a rounded field with a magnifier, and a cross that empties it. */
@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, hint: String) {
    val c = Halo.colors
    val style = MaterialTheme.typography.bodyLarge.copy(color = c.ink)
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(c.surface2),
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(painterResource(R.drawable.ic_halo_search), contentDescription = null, tint = c.ink2, modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(hint, style = style, color = c.ink2)
                    inner()
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }) {
                        Icon(painterResource(R.drawable.ic_halo_close), contentDescription = "Xoá", tint = c.ink2, modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
    )
}
