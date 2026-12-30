package com.fitlens.ai.ui

import com.fitlens.ai.data.MfpDiaryPreview
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class DiaryWeekTest {
    @Test fun alignDatesWithoutFillingGaps() {
        val today = LocalDate.of(2026, 1, 2)
        fun day(offset: Long, kcal: Double) = MfpDiaryPreview(today.minusDays(offset).toString(),
            emptyList(), mapOf("calories" to kcal))
        val week = diaryWeek(today, listOf(day(0, 0.0), day(7, 42.0), day(3, 900.0)))
        assertEquals(today.minusDays(6), week.first().first)
        assertEquals(listOf(null, null, null, 900.0, null, null, 0.0), week.map { it.second })
    }
}
