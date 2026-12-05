// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaTest {
    @Test
    fun deepSeekBalancePicksTheCurrencyHoldingMoney() {
        val b = Quota.parseDeepSeekBalance(
            """{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"0.00"},{"currency":"CNY","total_balance":"9.95"}]}""",
        )
        assertEquals(9.95, b.remaining!!, 1e-9)
        assertEquals("CNY", b.currency)
        assertTrue(b.usable)
    }

    @Test
    fun deepSeekEmptyAccount() {
        val b = Quota.parseDeepSeekBalance("""{"is_available":false,"balance_infos":[{"currency":"CNY","total_balance":"0.00"}]}""")
        assertFalse(b.usable)
    }

    @Test
    fun openRouterCredits() {
        val b = Quota.parseOpenRouterCredits("""{"data":{"total_credits":10,"total_usage":2.5}}""")
        assertEquals(7.5, b.remaining!!, 1e-9)
        assertEquals(0.75f, b.fraction!!, 1e-6f)
    }

    @Test
    fun openRouterKeyWithoutLimit() {
        val b = Quota.parseOpenRouterKey("""{"data":{"limit":null,"limit_remaining":null,"usage":1.25,"is_free_tier":false}}""")
        assertNull(b.remaining)
        assertNull(b.fraction)
        assertEquals(1.25, b.used!!, 1e-9)
    }

    @Test
    fun openAiStyleHeaders() {
        val now = 1_000_000L
        val limits = Quota.parseRateLimits(
            mapOf(
                "x-ratelimit-limit-requests" to "14400",
                "x-ratelimit-remaining-requests" to "14370",
                "x-ratelimit-reset-requests" to "2m59.56s",
                "x-ratelimit-limit-tokens" to "6000",
                "x-ratelimit-remaining-tokens" to "5900",
                "x-ratelimit-reset-tokens" to "1s",
            ),
            now,
        )
        assertEquals(2, limits.size)
        assertEquals(RateLimit(Quota.REQUESTS, 14370, 14400, now + 179_560), limits[0])
        assertEquals(now + 1000, limits[1].resetAt)
    }

    @Test
    fun anthropicHeaders() {
        val limits = Quota.parseRateLimits(
            mapOf(
                "anthropic-ratelimit-requests-limit" to "50",
                "anthropic-ratelimit-requests-remaining" to "49",
                "anthropic-ratelimit-requests-reset" to "2026-12-05T08:00:30Z",
            ),
            0L,
        )
        assertEquals(1, limits.size)
        assertEquals(49, limits[0].remaining)
        assertEquals(1796457630000L, limits[0].resetAt)
    }

    @Test
    fun noHeadersNoLimits() {
        assertTrue(Quota.parseRateLimits(mapOf("content-type" to "application/json"), 0L).isEmpty())
    }

    @Test
    fun durations() {
        assertEquals(6L, Quota.parseDuration("6ms"))
        assertEquals(2500L, Quota.parseDuration("2.5s"))
        assertEquals(90_500L, Quota.parseDuration("1m30.5s"))
        assertEquals(7_380_000L, Quota.parseDuration("2h3m"))
        assertNull(Quota.parseDuration("soon"))
    }

    @Test
    fun hosts() {
        assertEquals("api.deepseek.com", Quota.host("https://api.deepseek.com/chat/completions"))
        assertEquals("192.168.1.10", Quota.host("http://192.168.1.10:11434/api/chat"))
    }
}
