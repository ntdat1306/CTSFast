// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale

/** One limit a provider reported with a reply: what is left of it, and when it is full again. */
data class RateLimit(
    /** [Quota.REQUESTS] or [Quota.TOKENS] (or another header's name). */
    val kind: String,
    val remaining: Long,
    val limit: Long,
    /** When it is full again (epoch ms), if the provider said. */
    val resetAt: Long?,
) {
    val fraction: Float get() = if (limit <= 0) 0f else (remaining.toFloat() / limit).coerceIn(0f, 1f)
}

/** The limits of the last reply from one host, and when it came. */
data class RateSnapshot(val at: Long, val limits: List<RateLimit>)

/** Money left on the account (DeepSeek, OpenRouter). */
data class Balance(
    val remaining: Double?,
    /** What [remaining] is measured against: the credits bought, the key's limit, the last top-up. */
    val total: Double?,
    val used: Double?,
    val currency: String,
    /** False when the provider says the account cannot be used (nothing left). */
    val usable: Boolean = true,
    /** How [total] was found, for the caption. */
    val totalIs: TotalIs = TotalIs.NONE,
) {
    enum class TotalIs { NONE, CREDITS, KEY_LIMIT, LAST_TOP_UP }

    val fraction: Float? get() = if (remaining == null || total == null || total <= 0) null else (remaining / total).toFloat().coerceIn(0f, 1f)
}

/**
 * What is left of the AI provider's quota. Providers tell it in different ways, so this shows
 * what each actually gives:
 * - money left on the account, from an API: DeepSeek (`/user/balance`), OpenRouter (`/credits`,
 *   or the key's own limit);
 * - the rate limits sent with every reply (OpenAI, Groq: `x-ratelimit-*`; Claude:
 *   `anthropic-ratelimit-*`), kept from the last translation or connection test;
 * - for every provider, how many requests the app sent today (Gemini tells nothing else).
 */
object Quota {
    const val REQUESTS = "requests"
    const val TOKENS = "tokens"

    const val HOST_DEEPSEEK = "api.deepseek.com"
    const val HOST_OPENROUTER = "openrouter.ai"
    const val HOST_GROQ = "api.groq.com"
    const val HOST_OPENAI = "api.openai.com"
    const val HOST_ANTHROPIC = "api.anthropic.com"
    const val HOST_GEMINI = "generativelanguage.googleapis.com"

    @Volatile
    private var prefs: SharedPreferences? = null
    private val snapshots = HashMap<String, RateSnapshot>()

    /** The store's file, to listen to (a new reply's limits land in it). */
    fun store(context: Context): SharedPreferences {
        attach(context)
        return prefs!!
    }

    /** Gives the store its file; called wherever the translation settings are read. */
    fun attach(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun host(url: String): String =
        url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':').lowercase(Locale.ROOT)

    /** The account's balance can be asked for (a free call, no tokens spent). */
    fun hasBalance(host: String) = host == HOST_DEEPSEEK || host == HOST_OPENROUTER

    /** The provider sends its limits with every reply, so a small request shows them. */
    fun sendsLimits(host: String) = host != HOST_DEEPSEEK && host != HOST_OPENROUTER && host != HOST_GEMINI

    /** Over what time a limit counts, where the provider documents it. */
    fun window(host: String, kind: String): String? = when (host) {
        HOST_GROQ -> if (kind == REQUESTS) "mỗi ngày" else "mỗi phút"
        HOST_OPENAI, HOST_ANTHROPIC -> "mỗi phút"
        else -> null
    }

    // ---- Every reply ----------------------------------------------------------------------------

    /** Called with each reply's headers: counts the request and keeps the limits it carries. */
    fun noteResponse(url: String, headers: Map<String?, List<String>>) {
        val host = host(url)
        countRequest(host)
        val flat = headers.entries.filter { it.key != null }.associate { it.key!!.lowercase(Locale.ROOT) to it.value.lastOrNull().orEmpty() }
        val limits = parseRateLimits(flat, System.currentTimeMillis())
        if (limits.isEmpty()) return
        val snapshot = RateSnapshot(System.currentTimeMillis(), limits)
        synchronized(snapshots) { snapshots[host] = snapshot }
        prefs?.edit()?.putString("$KEY_LIMITS$host", toJson(snapshot))?.apply()
    }

    /** The limits from the last reply of [host], if it sent any. */
    fun snapshot(host: String): RateSnapshot? {
        synchronized(snapshots) { snapshots[host] }?.let { return it }
        return prefs?.getString("$KEY_LIMITS$host", null)?.let { runCatching { fromJson(it) }.getOrNull() }
    }

    private fun countRequest(host: String) {
        val p = prefs ?: return
        synchronized(this) {
            val today = today()
            val (day, n) = p.getString("$KEY_COUNT$host", null)?.split(':')?.takeIf { it.size == 2 }
                ?.let { it[0] to (it[1].toIntOrNull() ?: 0) } ?: (today to 0)
            p.edit().putString("$KEY_COUNT$host", "$today:${if (day == today) n + 1 else 1}").apply()
        }
    }

    /** Requests the app sent to [host] today (retries included: each counts against a quota). */
    fun requestsToday(host: String): Int {
        val saved = prefs?.getString("$KEY_COUNT$host", null)?.split(':') ?: return 0
        return if (saved.size == 2 && saved[0] == today()) saved[1].toIntOrNull() ?: 0 else 0
    }

    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())

    // ---- Balance --------------------------------------------------------------------------------

    /** The account's balance for [config]'s host. Blocking. Throws [TranslateException]. */
    fun balance(config: ProviderConfig): Balance {
        val host = host(config.url)
        val key = config.apiKey.trim()
        if (key.isEmpty()) throw TranslateException(TranslateException.Kind.NO_KEY)
        return when (host) {
            HOST_DEEPSEEK -> withLastTopUp(host, parseDeepSeekBalance(get("https://api.deepseek.com/user/balance", key)))
            HOST_OPENROUTER -> {
                // The account's credits need a key allowed to see them; the key's own limit always shows.
                runCatching { parseOpenRouterCredits(get("https://openrouter.ai/api/v1/credits", key)) }.getOrNull()
                    ?: parseOpenRouterKey(get("https://openrouter.ai/api/v1/key", key))
            }
            else -> throw TranslateException(TranslateException.Kind.BAD_RESPONSE, detail = "Nhà cung cấp này không cho xem số dư")
        }
    }

    /**
     * DeepSeek gives no total, only what is left: the bar measures it against the balance right
     * after the last top-up seen (a rise in the balance means money was added).
     */
    private fun withLastTopUp(host: String, b: Balance): Balance {
        val remaining = b.remaining ?: return b
        val p = prefs ?: return b.copy(total = remaining, totalIs = Balance.TotalIs.LAST_TOP_UP)
        val last = p.getFloat("$KEY_LAST$host", -1f).toDouble()
        var top = p.getFloat("$KEY_TOP$host", -1f).toDouble()
        if (top <= 0 || last < 0 || remaining > last + 0.005) top = remaining
        p.edit().putFloat("$KEY_LAST$host", remaining.toFloat()).putFloat("$KEY_TOP$host", top.toFloat()).apply()
        return b.copy(total = top, used = (top - remaining).coerceAtLeast(0.0), totalIs = Balance.TotalIs.LAST_TOP_UP)
    }

    private fun get(url: String, key: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Authorization", "Bearer $key")
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw TranslateException(TranslateException.Kind.HTTP, code, AiApi.errorMessage(body))
            return body
        } catch (e: TranslateException) {
            throw e
        } catch (e: IOException) {
            throw TranslateException(TranslateException.Kind.NETWORK, detail = e.message)
        } finally {
            connection.disconnect()
        }
    }

    // ---- Parsing (no Android, unit tested) -------------------------------------------------------

    /** `{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"9.95",…}]}` */
    fun parseDeepSeekBalance(body: String): Balance {
        val json = JSONObject(body)
        val infos = json.optJSONArray("balance_infos") ?: JSONArray()
        // One entry per currency; the one holding money (an account tops up in one).
        val all = (0 until infos.length()).map { infos.getJSONObject(it) }
        val pick = all.maxByOrNull { it.optString("total_balance").toDoubleOrNull() ?: 0.0 }
        val remaining = pick?.optString("total_balance")?.toDoubleOrNull() ?: 0.0
        return Balance(
            remaining = remaining,
            total = null,
            used = null,
            currency = pick?.optString("currency").orEmpty().ifEmpty { "CNY" },
            usable = json.optBoolean("is_available", remaining > 0),
        )
    }

    /** `{"data":{"total_credits":10,"total_usage":2.5}}` */
    fun parseOpenRouterCredits(body: String): Balance {
        val data = JSONObject(body).getJSONObject("data")
        val total = data.getDouble("total_credits")
        val used = data.optDouble("total_usage", 0.0)
        val left = (total - used).coerceAtLeast(0.0)
        return Balance(left, total, used, "USD", usable = left > 0, totalIs = Balance.TotalIs.CREDITS)
    }

    /** `{"data":{"limit":5,"limit_remaining":3.2,"usage":1.8,"is_free_tier":false}}` (limit null: none set) */
    fun parseOpenRouterKey(body: String): Balance {
        val data = JSONObject(body).getJSONObject("data")
        val limit = if (data.isNull("limit")) null else data.optDouble("limit")
        val left = if (data.isNull("limit_remaining")) null else data.optDouble("limit_remaining")
        val used = data.optDouble("usage", 0.0)
        return Balance(
            remaining = left,
            total = limit,
            used = used,
            currency = "USD",
            usable = left == null || left > 0,
            totalIs = if (limit != null) Balance.TotalIs.KEY_LIMIT else Balance.TotalIs.NONE,
        )
    }

    /**
     * The rate limits in a reply's headers (names in lower case): OpenAI and Groq send
     * `x-ratelimit-{limit,remaining,reset}-{requests,tokens}`, resets as durations ("1m30.5s");
     * Claude sends `anthropic-ratelimit-{requests,tokens}-{limit,remaining,reset}`, resets as times.
     */
    fun parseRateLimits(headers: Map<String, String>, now: Long): List<RateLimit> {
        val out = ArrayList<RateLimit>()
        for (kind in listOf(REQUESTS, TOKENS)) {
            val openAi = limitOf(kind, headers["x-ratelimit-limit-$kind"], headers["x-ratelimit-remaining-$kind"]) {
                headers["x-ratelimit-reset-$kind"]?.let { r -> parseDuration(r)?.let { now + it } }
            }
            val anthropic = limitOf(kind, headers["anthropic-ratelimit-$kind-limit"], headers["anthropic-ratelimit-$kind-remaining"]) {
                headers["anthropic-ratelimit-$kind-reset"]?.let { r -> runCatching { OffsetDateTime.parse(r).toInstant().toEpochMilli() }.getOrNull() }
            }
            (openAi ?: anthropic)?.let(out::add)
        }
        return out
    }

    private fun limitOf(kind: String, limit: String?, remaining: String?, reset: () -> Long?): RateLimit? {
        val l = limit?.trim()?.toLongOrNull() ?: return null
        val r = remaining?.trim()?.toLongOrNull() ?: return null
        return RateLimit(kind, r, l, reset())
    }

    /** "6ms", "2.5s", "1m30.5s", "2h3m" → milliseconds; null if it is not a duration. */
    fun parseDuration(text: String): Long? {
        val parts = Regex("(\\d+(?:\\.\\d+)?)(ms|h|m|s)").findAll(text.trim()).toList()
        if (parts.isEmpty() || parts.sumOf { it.value.length } != text.trim().length) return null
        return parts.sumOf { m ->
            val n = m.groupValues[1].toDouble()
            when (m.groupValues[2]) {
                "ms" -> n
                "s" -> n * 1000
                "m" -> n * 60_000
                else -> n * 3_600_000
            }
        }.toLong()
    }

    private fun toJson(s: RateSnapshot) = JSONObject()
        .put("at", s.at)
        .put("limits", JSONArray(s.limits.map { l -> JSONObject().put("kind", l.kind).put("remaining", l.remaining).put("limit", l.limit).put("resetAt", l.resetAt ?: -1L) }))
        .toString()

    private fun fromJson(text: String): RateSnapshot {
        val json = JSONObject(text)
        val arr = json.getJSONArray("limits")
        return RateSnapshot(
            json.getLong("at"),
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                RateLimit(o.getString("kind"), o.getLong("remaining"), o.getLong("limit"), o.getLong("resetAt").takeIf { it >= 0 })
            },
        )
    }

    private const val FILE = "translate_quota"
    private const val KEY_LIMITS = "limits_"
    private const val KEY_COUNT = "count_"
    private const val KEY_LAST = "last_balance_"
    private const val KEY_TOP = "top_up_balance_"
}
