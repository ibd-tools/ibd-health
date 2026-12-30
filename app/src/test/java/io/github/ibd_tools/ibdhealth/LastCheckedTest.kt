package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class LastCheckedTest {
    private val today = LocalDate.of(2030, 6, 15)
    private fun flare(start: String, end: String?, deleted: Boolean = false) = Flare(start, LocalDate.parse(start), end?.let(LocalDate::parse), 2, setOf(FlareKind.LABOR), "", 1, deleted)

    @Test fun ageInDaysThenInMonths() {
        assertEquals(0 to false, LastChecked.age(today, today))
        assertEquals(59 to false, LastChecked.age(today.minusDays(59), today))
        assertEquals(1 to true, LastChecked.age(today.minusDays(60), today))   // 16 April: not yet two full months
        assertEquals(14 to true, LastChecked.age(today.minusMonths(14), today))
    }

    @Test fun flaresThatReachIntoTheLastTwelveMonths() {
        val l = listOf(flare("2028-01-01", "2028-02-01"), flare("2029-05-01", "2029-06-15"), flare("2029-05-02", "2029-06-16"),
            flare("2029-01-01", null), flare("2030-03-01", "2030-04-01"), flare("2030-05-01", null, deleted = true), flare("2030-07-01", null))
        assertEquals(3, LastChecked.flares(l, today))
        assertEquals(0, LastChecked.flares(emptyList(), today))
    }
}
