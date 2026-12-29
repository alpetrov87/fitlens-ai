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
}
