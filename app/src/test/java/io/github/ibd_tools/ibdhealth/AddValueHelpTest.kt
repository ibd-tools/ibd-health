package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class AddValueHelpTest {
    @Test fun dateRoundTrip() {
        val d = LocalDate.of(2026, 3, 7)
        assertEquals("07.03.2026", AddValueHelp.format(d))
        assertEquals(d, AddValueHelp.parse("07.03.2026"))
        assertNull(AddValueHelp.parse("31.02.2026"))
        assertNull(AddValueHelp.parse("abc"))
        assertEquals(d, AddValueHelp.fromPickerMillis(AddValueHelp.toPickerMillis(d)))
    }

    @Test fun filterAndDefaultLab() {
        assertEquals(listOf("Ferritin", "Kreatinin"), AddValueHelp.filterNames(listOf("Ferritin", "Kreatinin", "TSH"), "in"))
        assertEquals(1, AddValueHelp.filterNames(listOf("a", "b"), "", 1).size)
        assertEquals("", AddValueHelp.defaultLab(null, null, emptyList()))
        assertEquals("Labor Eins", AddValueHelp.defaultLab(null, "labor eins", listOf("Labor Eins")))
    }

    @Test fun listShowsManyNamesImmediately() {
        val names = (1..50).map { "P$it" }
        assertEquals(30, AddValueHelp.filterNames(names, "").size)
        assertEquals(listOf("P5", "P50"), AddValueHelp.filterNames(names, "p5"))
    }

    @Test fun onlyKnownParamAccepted() {
        val names = listOf("Ferritin", "TSH")
        assertEquals(true, AddValueHelp.isKnown("TSH", names))
        assertEquals(false, AddValueHelp.isKnown("tsh", names))
        assertEquals(false, AddValueHelp.isKnown("", names))
        assertEquals(false, AddValueHelp.isKnown("Freitext", names))
    }

    @Test fun knownUnitFromMapping() {
        val m = ParamMatcher(listOf(
            MapEntry("TSH", "mU/l", "TSH", 1.0, "", null),
            MapEntry("TSH", "uU/ml", "TSH", 2.0, "", null)), emptyMap())
        assertEquals("mU/l", AddValueHelp.knownUnit(m, "TSH"))
        assertEquals("", AddValueHelp.knownUnit(m, "X"))
    }
}
