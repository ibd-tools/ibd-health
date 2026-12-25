package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test

class SectionNavTest {
    private val titles = listOf("A", "B", "C")

    @Test fun picksLastSectionStartedAtOrBeforeFirstVisible() {
        val starts = mapOf("A" to 0, "B" to 5, "C" to 12)
        assertEquals(0, currentSection(titles, starts, 0))
        assertEquals(0, currentSection(titles, starts, 4))
        assertEquals(1, currentSection(titles, starts, 5))
        assertEquals(2, currentSection(titles, starts, 40))
    }

    @Test fun missingStartsFallBackToFirst() {
        assertEquals(0, currentSection(titles, emptyMap(), 10))
        assertEquals(1, currentSection(titles, mapOf("B" to 3), 10))
    }
}
