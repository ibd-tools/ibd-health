package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test

class NoCategoryTest {
    private fun series(name: String, vararg categories: String) = LabSeries(name, name, null, "mg/l", categories.toList(), emptyList())

    /** The stand-in for "none" must not become a real category of a new parameter. */
    @Test fun standInIsNeverOffered() {
        val s = listOf(series("Testwert A", NO_CATEGORY), series("Testwert B", "Entzündung"))
        assertEquals(listOf("Entzündung"), allCategories(s))
        assertEquals(listOf("Entzündung"), suggestCategories("Testwert A", "mg/l", null, s))
    }
}
