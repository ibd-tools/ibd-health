package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    private class FakeStore : PrefsStore {
        val m = mutableMapOf<String, String>()
        override fun getString(key: String) = m[key]
        override fun putString(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    @Test fun defaults() {
        val c = PrefsCore(FakeStore())
        assertTrue(c.ignoreLabChanges())
        assertEquals(60, c.recentDays())
        assertEquals(6, c.heatmapMinN())
        assertEquals(18, c.baselineMonths())
        assertTrue(c.hiddenKeys().isEmpty())
    }

    @Test fun hiddenRoundTrip() {
        val s = FakeStore()
        PrefsCore(s).setHiddenKeys(setOf("a|mg/dl", "b|%"))
        assertEquals(setOf("a|mg/dl", "b|%"), PrefsCore(s).hiddenKeys())
        PrefsCore(s).setHiddenKeys(emptySet())
        assertTrue(PrefsCore(s).hiddenKeys().isEmpty())
    }

    @Test fun rangeCheckAndReset() {
        val c = PrefsCore(FakeStore())
        assertTrue(c.setRecentDays(90))
        assertFalse(c.setRecentDays(0))
        assertEquals(90, c.recentDays())
        c.setHeatmapMinN(10); c.setBaselineMonths(24)
        c.setIgnoreLabChanges(false)
        c.resetDefaults()
        assertEquals(60, c.recentDays()); assertEquals(6, c.heatmapMinN()); assertEquals(18, c.baselineMonths())
        assertFalse(c.ignoreLabChanges())
    }

    @Test fun corruptValueFallsBack() {
        val s = FakeStore(); s.m[PrefsCore.K_RECENT] = "abc"
        assertEquals(60, PrefsCore(s).recentDays())
    }

    @Test fun bristolThresholdDefaultRangeAndReset() {
        val c = PrefsCore(FakeStore())
        assertEquals(6, c.bristolThreshold())
        assertTrue(c.setBristolThreshold(5)); assertEquals(5, c.bristolThreshold())
        assertFalse(c.setBristolThreshold(4)); assertFalse(c.setBristolThreshold(8))
        assertEquals(5, c.bristolThreshold())
        c.resetDefaults()
        assertEquals(6, c.bristolThreshold())
    }

    @Test fun symptomCategoriesAddRemove() {
        val s = FakeStore(); val c = PrefsCore(s)
        assertTrue(c.symptomCategories().isEmpty())
        assertTrue(c.addSymptomCategory("  Rückenschmerz "))
        assertFalse(c.addSymptomCategory("rückenschmerz"))      // already present (case-insensitive)
        assertFalse(c.addSymptomCategory("fieber"))             // default category
        assertFalse(c.addSymptomCategory("   "))
        assertTrue(c.addSymptomCategory("Kopf\nschmerz"))
        assertEquals(listOf("Rückenschmerz", "Kopf schmerz"), PrefsCore(s).symptomCategories())
        c.resetDefaults()                                        // leaves custom categories untouched
        assertEquals(2, c.symptomCategories().size)
        c.removeSymptomCategory("Rückenschmerz"); c.removeSymptomCategory("Kopf schmerz")
        assertTrue(c.symptomCategories().isEmpty())
        assertEquals(40, run { c.addSymptomCategory("x".repeat(60)); c.symptomCategories()[0].length })
    }
}
