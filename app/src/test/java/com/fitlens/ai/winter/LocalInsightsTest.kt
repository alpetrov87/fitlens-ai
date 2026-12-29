package com.fitlens.ai.winter

import com.fitlens.ai.winter.domain.RecordedActivity
import com.fitlens.ai.winter.ui.difference
import com.fitlens.ai.winter.ui.observedVolume
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class LocalInsightsTest {
    @Test fun differencePreservesZeroAndMissing() {
        assertNull(difference(null, 4.0))
        assertNull(difference(Double.NaN, 4.0))
        assertEquals(4.0 to null, difference(0.0, 4.0))
        assertEquals(-10.0 to -50.0, difference(20.0, 10.0))
    }

    @Test fun volumeUsesInclusiveDatesAndUniqueIds() {
        val date = LocalDate.of(2026, 3, 29)
        val activity = RecordedActivity(1, date, null, 120.0, null, null, null, null, null)
        assertEquals(2.0, observedVolume(listOf(activity, activity), date, date))
        assertNull(observedVolume(listOf(activity), date.minusDays(2), date.minusDays(1)))
        assertNull(observedVolume(listOf(activity.copy(seconds = null)), date, date))
        assertEquals(0.0, observedVolume(listOf(activity.copy(seconds = 0.0)), date, date))
    }
}
