package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Invented entries only. */
class PastEventsTest {
    private fun e(kind: String, year: Int?, ongoing: Boolean = false) = PastEvent("$kind$year", kind, year, ongoing, "", 1)

    @Test fun storageKeepsEverythingAlsoUnknownKinds() {
        val l = listOf(PastEvent("a", PastKind.FISTULA.token, 2001, true, "invented", 5), PastEvent("b", "from_a_newer_version", null, false, "", 6))
        assertEquals(l, PastEvent.LIST.fromBackup(PastEvent.LIST.toBackup(l)).entries)
        assertNull(l[1].known)
        assertTrue(PastEvent.LIST in ExtraLists.all); assertEquals("vorgeschichte.json", PastEvent.LIST.file)
        assertEquals(PastKind.entries.size, PastKind.entries.map { it.token }.toSet().size)
    }

    @Test fun oldestFirstAndWithoutAYearLast() =
        assertEquals(listOf(2001, 2010, null), PastEvent.sorted(listOf(e("fistel", null), e("stenose", 2010), e("asuc", 2001))).map { it.year })

    @Test fun stoolLimitsDoNotApplyAfterSomeOperations() {
        assertTrue(PastEvent.changesStools(listOf(e("kolektomie", 2001)))); assertTrue(PastEvent.changesStools(listOf(e("stoma", 2001, true))))
        assertFalse(PastEvent.changesStools(listOf(e("stoma", 2001)))); assertFalse(PastEvent.changesStools(listOf(e("strikturoplastik", 2001), e("fistel", 2001, true))))
        for (k in listOf("ileozoekal", "duenndarm", "dickdarm")) assertTrue(k, PastEvent.changesStools(listOf(e(k, 2001))))
    }

    @Test fun dateOfBirthIsReadDayFirst() {
        val today = LocalDate.of(2030, 1, 1); val d = LocalDate.of(1970, 4, 3)
        for (t in listOf("03.04.1970", "3.4.1970", "03/04/1970", "3 4 1970", " 1970-04-03 ")) assertEquals(t, d, Profile.birthOf(t, today))
        for (t in listOf("", "1970", "31.02.1970", "03.04.70", "01.01.2031")) assertNull(t, Profile.birthOf(t, today))
        val p = Profile.of(emptyMap(), today, d)
        assertFalse(p.isBlank); assertEquals(d, Profile.fromJson(Profile.toJson(p)).birth); assertEquals("03.04.1970", Profile.birthText(d))
    }

    @Test fun dateOfBirthIsNeverProposedForAReport() {
        val today = LocalDate.of(2030, 6, 1); val born = LocalDate.of(1970, 4, 3)
        val text = "Invented, Alex  03.04.1970\nColonoscopy 12.05.2030"
        assertTrue(born in DocSuggest.find(text, today).dates)
        assertEquals(listOf(LocalDate.of(2030, 5, 12)), DocSuggest.find(text, today, born).dates)
    }
}
