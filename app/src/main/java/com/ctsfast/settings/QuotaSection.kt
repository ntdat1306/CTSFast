// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ctsfast.translate.Balance
import com.ctsfast.translate.Quota
import com.ctsfast.translate.RateLimit
import com.ctsfast.translate.TextTranslate
import com.ctsfast.translate.TranslateEngine
import com.ctsfast.translate.TranslateException
import com.ctsfast.translate.TranslateSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Hạn mức còn lại": what is left of the chosen provider's quota, as bars. Only what the provider
 * really tells: the account's balance (DeepSeek, OpenRouter), the rate limits sent with its
 * replies (OpenAI, Groq, Claude), and how many requests the app sent today.
 */
@Composable
internal fun QuotaSection(refreshTick: Int) {
    val context = LocalContext.current
    // Follows the provider picked above, and the limits each new reply brings.
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val settings = TranslateSettings.prefs(context)
        val store = Quota.store(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> tick++ }
        settings.registerOnSharedPreferenceChangeListener(listener)
        store.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            settings.unregisterOnSharedPreferenceChangeListener(listener)
            store.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val config = remember(refreshTick, tick) { TranslateSettings.load(context).provider }
    val host = Quota.host(config.url)
    val snapshot = remember(host, refreshTick, tick) { Quota.snapshot(host) }
    val today = remember(host, refreshTick, tick) { Quota.requestsToday(host) }
    val ready = TranslateSettings.configured(config)
    var balance by remember(host, config.apiKey) { mutableStateOf<Result<Balance>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var probeError by remember(host) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun loadBalance() {
        balance = withContext(Dispatchers.IO) { runCatching { Quota.balance(config) } }
    }
    // The balance costs nothing to ask: asked whenever the page shows it.
    LaunchedEffect(host, config.apiKey) {
        if (Quota.hasBalance(host) && config.apiKey.isNotBlank()) loadBalance()
    }

    // The balance is asked only with a key: "Tuỳ chỉnh" counts as ready with a URL alone.
    val askBalance = Quota.hasBalance(host) && config.apiKey.isNotBlank()
    val canRefresh = ready && (askBalance || Quota.sendsLimits(host))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Hạn mức còn lại", trailing = config.preset.label, trailingColor = Halo.colors.ink)
        HaloCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (Quota.hasBalance(host)) {
                when (val b = balance) {
                    null -> Hint(if (askBalance) "Đang hỏi số dư…" else "Nhập API key để xem số dư.")
                    else -> b.fold(
                        { BalanceBar(it) },
                        { e -> Text((e as? TranslateException)?.userMessage ?: "Không lấy được số dư: ${e.message}", style = MaterialTheme.typography.bodyMedium, color = Halo.colors.danger) },
                    )
                }
            }
            snapshot?.let { s ->
                s.limits.forEach { LimitBar(it, host, s.at) }
            }
            probeError?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Halo.colors.danger) }
            Hint(
                buildString {
                    append(
                        when {
                            host == Quota.HOST_DEEPSEEK -> "Không giới hạn lượt gọi, mỗi lần dịch trừ vào số dư. Thanh tính từ lần nạp gần nhất."
                            host == Quota.HOST_GEMINI -> "Google không cho xem hạn mức qua API key. Xem mức đã dùng tại aistudio.google.com/usage."
                            host == Quota.HOST_OPENROUTER -> "Số dư tín dụng OpenRouter, hoặc giới hạn của key này."
                            snapshot == null && Quota.sendsLimits(host) && canRefresh -> "Chưa có số liệu. Bấm Làm mới để hỏi (gửi một yêu cầu rất nhỏ)."
                            snapshot == null && Quota.sendsLimits(host) -> "Hạn mức hiện sau lần dịch đầu tiên."
                            snapshot == null -> "Máy chủ này không gửi thông tin hạn mức."
                            else -> "Theo lần gọi gần nhất. Đầy dần lại theo thời gian."
                        },
                    )
                    append(" Hôm nay: $today yêu cầu.")
                },
            )
            if (canRefresh) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            probeError = null
                            scope.launch {
                                if (askBalance) loadBalance()
                                if (Quota.sendsLimits(host)) {
                                    withContext(Dispatchers.IO) {
                                        runCatching { TextTranslate.translate(TranslateEngine(), PROBE, config, TextTranslate.VIETNAMESE) }
                                    }.onFailure { e -> probeError = (e as? TranslateException)?.userMessage ?: e.message }
                                }
                                tick++
                                busy = false
                            }
                        },
                    ) { Text(if (busy) "Đang làm mới…" else "Làm mới", style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}

private const val PROBE = "OK"

@Composable
private fun BalanceBar(b: Balance) {
    val left = b.remaining
    val value = when {
        left != null -> money(left, b.currency)
        b.used != null -> "Đã dùng ${money(b.used, b.currency)}"
        else -> "?"
    }
    val caption = when (b.totalIs) {
        Balance.TotalIs.CREDITS -> "Đã dùng ${money(b.used ?: 0.0, b.currency)} trên ${money(b.total ?: 0.0, b.currency)} đã nạp"
        Balance.TotalIs.KEY_LIMIT -> "Giới hạn của key: ${money(b.total ?: 0.0, b.currency)}"
        Balance.TotalIs.LAST_TOP_UP -> "Đã dùng ${money(b.used ?: 0.0, b.currency)} kể từ khi còn ${money(b.total ?: 0.0, b.currency)}"
        Balance.TotalIs.NONE -> "Key không đặt giới hạn"
    }
    QuotaBar(
        title = if (b.usable) "Số dư" else "Số dư (đã hết, cần nạp thêm)",
        value = value,
        fraction = if (!b.usable) 0f else b.fraction,
        caption = caption,
    )
}

@Composable
private fun LimitBar(l: RateLimit, host: String, at: Long) {
    val name = when (l.kind) {
        Quota.REQUESTS -> "Lượt gọi"
        Quota.TOKENS -> "Token"
        else -> l.kind
    }
    val window = Quota.window(host, l.kind)
    val now = System.currentTimeMillis()
    val caption = when {
        l.resetAt != null && l.resetAt > now -> "Đầy lại sau ${duration(l.resetAt - now)}"
        l.resetAt != null -> "Đã đầy lại (số liệu lúc ${SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(at))})"
        else -> "Số liệu lúc ${SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(at))}"
    }
    QuotaBar(
        title = if (window != null) "$name $window" else name,
        value = "${count(l.remaining)} / ${count(l.limit)}",
        fraction = l.fraction,
        caption = caption,
    )
}

/** A labelled bar of what is left: full is plenty, amber when low, red when nearly out. */
@Composable
private fun QuotaBar(title: String, value: String, fraction: Float?, caption: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Halo.colors.ink, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = Halo.colors.ink)
        }
        if (fraction != null) {
            val color: Color = when {
                fraction < 0.05f -> Halo.colors.danger
                fraction < 0.2f -> Halo.colors.warning
                else -> Halo.colors.accent
            }
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Halo.colors.surface3)) {
                Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(color))
            }
        }
        Text(caption, style = MaterialTheme.typography.bodySmall, color = Halo.colors.ink2, modifier = Modifier.padding(top = 0.dp))
    }
}

private fun money(amount: Double, currency: String): String {
    val n = String.format(Locale("vi"), "%,.2f", amount)
    return when (currency.uppercase(Locale.ROOT)) {
        "USD" -> "$$n"
        "CNY" -> "$n ¥"
        else -> "$n $currency"
    }
}

private fun count(n: Long): String = String.format(Locale("vi"), "%,d", n)

private fun duration(ms: Long): String {
    val s = (ms / 1000.0).roundToLong().coerceAtLeast(1)
    return when {
        s < 60 -> "$s giây"
        s < 3600 -> "${s / 60} phút${if (s % 60 != 0L) " ${s % 60} giây" else ""}"
        else -> "${s / 3600} giờ${if ((s % 3600) / 60 != 0L) " ${(s % 3600) / 60} phút" else ""}"
    }
}
