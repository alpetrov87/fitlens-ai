package com.fitlens.ai.ui

import org.junit.Assert.*
import org.junit.Test

class SportSharesTest {
    @Test fun noDenominatorOmitsAllShares() {
        assertEquals(listOf(null, null, null), sportShares(listOf(0.0, null, Double.NaN)))
        assertTrue(sportShares(emptyList()).isEmpty())
    }

    @Test fun knownDurationsAreTheDenominatorForPartialSamples() {
        assertEquals(listOf(0.25, null, 0.75, 0.0), sportShares(listOf(15.0, null, 45.0, 0.0)))
    }

    @Test fun roundingIsForDisplayOnly() {
        val shares = sportShares(listOf(1.0, 1.0, 1.0))
        assertEquals(1.0, shares.filterNotNull().sum(), 1e-12)
        assertEquals("33.3", String.format(java.util.Locale.ROOT, "%.1f", shares.first()!! * 100))
    }

    @Test fun onlyPositiveSportsUseSpaceAndKeepLegendIndices() {
        val shares = sportShares(listOf(null, 30.0, 0.0, 10.0, Double.NaN))
        val pills = sportPills(shares, 203f, 18f, 3f)
        assertEquals(listOf(1, 3), pills.map { it.index })
        assertEquals(150f, pills.first().width, 0.001f)
        assertEquals(153f, pills.last().left, 0.001f)
        assertEquals(50f, pills.last().width, 0.001f)
        assertTrue(sportPills(listOf(null, 0.0), 100f, 18f, 3f).isEmpty())
        assertTrue(sportPills(shares, 0f, 18f, 3f).isEmpty())
    }

    @Test fun smallShareGetsDotWithoutChangingPercentages() {
        val shares = sportShares(listOf(80.0, 0.1, 20.0))
        val pills = sportPills(shares, 224f, 18f, 3f)
        assertEquals(listOf(160f, 18f, 40f), pills.map { it.width })
        assertEquals(0.1 / 100.1, shares[1]!!, 1e-12)
    }

    @Test fun crowdedPillsRemainInsideTrack() {
        for (n in listOf(1, 16, 40)) for (width in listOf(12f, 180f, 300f)) {
            val pills = sportPills(sportShares(List(n) { if (it == 0) 1000.0 else 0.01 }), width, 18f, 3f)
            assertEquals(n, pills.size)
            assertTrue(pills.all { it.height > 0 && it.width >= it.height - 0.001f })
            assertTrue(pills.zipWithNext().all { (a, b) -> a.left + a.width < b.left })
            assertEquals(width, pills.last().left + pills.last().width, 0.001f)
        }
    }
}
