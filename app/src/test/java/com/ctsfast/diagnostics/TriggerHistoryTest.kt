// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.diagnostics

import com.ctsfast.settings.shortVersion
import com.ctsfast.trigger.TriggerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TriggerHistoryTest {
    private fun record(entry: Long, call: Long, ok: Boolean = true, cold: Boolean = false, google: String? = "17.11.56.ve.x86_64") =
        TriggerRecord(1_000, TriggerSource.BUBBLE, cold, -1, entry, 0, 0, call, ok, if (ok) null else "x", google)

    @Test
    fun theGoogleVersionIsSavedAndOldRecordsReadWithout() {
        val r = record(12, 4)
        assertEquals(r, TriggerRecord.parse(r.serialize()))
        // A line written before 1.36 has no version field.
        val old = r.serialize().substringBeforeLast('\t')
        assertNull(TriggerRecord.parse(old)!!.googleVersion)
        assertNull(TriggerRecord.parse(record(1, 1, google = null).serialize())!!.googleVersion)
    }

    @Test
    fun theSummaryCountsSuccessesAndTakesTheMiddleTimesOfTheSuccessfulOnes() {
        val s = HistorySummary.of(
            listOf(record(10, 3), record(30, 5, cold = true), record(20, 4), record(500, 900, ok = false)),
        )
        assertEquals(4, s.count)
        assertEquals(3, s.successes)
        assertEquals(75, s.successPercent)
        assertEquals(20, s.medianEntryToCallMs)
        assertEquals(4, s.medianCallMs)
        assertEquals(1, s.coldStarts)
        // The slowest successful one: a failure does not count.
        assertEquals(35, s.slowest!!.entryToCallMs + s.slowest!!.callMs)
    }

    @Test
    fun anEmptyHistoryHasNoTimes() {
        val s = HistorySummary.of(emptyList())
        assertEquals(0, s.successPercent)
        assertEquals(-1, s.medianEntryToCallMs)
        assertNull(s.slowest)
    }

    @Test
    fun theGoogleVersionIsShownAsItsNumbers() {
        assertEquals("17.11.56", shortVersion("17.11.56.ve.x86_64"))
        assertEquals("15.2", shortVersion("15.2"))
        assertEquals("beta", shortVersion("beta"))
    }
}
