// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import com.ctsfast.translate.TranslateContexts
import com.ctsfast.translate.TranslateSettings

/** Settings of "Dịch câu": what opening the sheet shows, and the user's contexts. */
internal fun LazyListScope.translatePage() {
    item { RememberTextCard() }
    item { ContextsCard() }
}

@Composable
private fun RememberTextCard() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(TranslateSettings.remembersText(context)) }
    Section("Khi mở bảng Dịch câu") {
        SwitchRow(
            title = "Ghi nhớ câu cần dịch",
            subtitle = if (on) "Mở lại vẫn thấy câu và bản dịch lần trước" else "Mỗi lần mở, ô nhập để trống",
            checked = on,
            onChange = {
                on = it
                TranslateSettings.setRemembersText(context, it)
            },
        )
    }
}

/**
 * The contexts of "Dịch câu": the user writes what they are doing ("Tôi đang chat với nhà bán hàng"), and
 * picks one in the sheet: the AI chooses its words and tone by it. A tap on one edits it.
 */
@Composable
private fun ContextsCard() {
    val context = LocalContext.current
    var list by remember { mutableStateOf(TranslateSettings.contexts(context)) }
    var draft by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(-1) }
    val c = Halo.colors

    fun keep(new: List<String>) {
        list = new
        TranslateSettings.setContexts(context, new)
    }

    val full = list.size >= TranslateContexts.MAX
    val canAdd = TranslateContexts.add(list, draft) != list

    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Section("Thêm ngữ cảnh", "Ghi bạn đang làm gì, AI sẽ chọn từ và giọng văn cho hợp") {
            OutlinedTextField(
                colors = haloFieldColors(),
                value = draft,
                onValueChange = { draft = it.take(TranslateContexts.LENGTH_MAX) },
                placeholder = { Text("Ví dụ: Tôi đang chat với nhà bán hàng trên Taobao") },
                maxLines = 3,
                enabled = !full,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    keep(TranslateContexts.add(list, draft))
                    draft = ""
                },
                enabled = canAdd,
            ) { Text("Thêm") }
            Hint(
                if (full) {
                    "Đã đủ ${TranslateContexts.MAX} ngữ cảnh. Xoá bớt để thêm cái mới."
                } else {
                    "Chọn ngữ cảnh ở bảng Dịch câu, mục Ngữ cảnh. Không chọn thì AI dịch như bình thường."
                },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Ngữ cảnh của bạn", trailing = "${list.size}/${TranslateContexts.MAX}")
            HaloCard(contentPadding = PaddingValues(vertical = 6.dp)) {
                if (list.isEmpty()) {
                    Text(
                        "Chưa có ngữ cảnh nào.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.ink2,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
                list.forEachIndexed { i, text ->
                    if (i > 0) GroupDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { editing = i }.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                        IconButton(onClick = { keep(list.filterIndexed { j, _ -> j != i }) }) {
                            Icon(painterResource(R.drawable.ic_halo_close), contentDescription = "Xoá", tint = c.ink2, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            if (list.isNotEmpty()) Hint("Chạm vào một ngữ cảnh để sửa.")
        }
    }

    list.getOrNull(editing)?.let { old ->
        EditContextDialog(
            old,
            onSave = { new ->
                // Picked in the sheet: still picked, in its new words.
                val wasPicked = TranslateSettings.pickedContext(context) == old
                val changed = TranslateContexts.edit(list, editing, new)
                keep(changed)
                if (wasPicked) TranslateSettings.setPickedContext(context, changed[editing])
                editing = -1
            },
            onDismiss = { editing = -1 },
        )
    }
}

@Composable
private fun EditContextDialog(text: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Halo.colors
    // Ready to type: the keyboard up, the cursor after the last word.
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text("Sửa ngữ cảnh", color = c.ink) },
        text = {
            OutlinedTextField(
                colors = haloFieldColors(),
                value = value,
                onValueChange = { if (it.text.length <= TranslateContexts.LENGTH_MAX) value = it },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.text) }, enabled = TranslateContexts.clean(value.text).isNotEmpty()) { Text("Lưu") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ") } },
    )
}
