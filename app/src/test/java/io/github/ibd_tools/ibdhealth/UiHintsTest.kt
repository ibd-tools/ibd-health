package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.LocalDate

class UiHintsTest {
    private fun point(value: Double, flag: String? = null, lo: Double? = 10.0, hi: Double? = 20.0) =
        LabPoint(date = LocalDate.of(2001, 1, 1), value = value, display = "$value", comparator = null, refLow = lo, refHigh = hi, flag = flag)

    private val ready = UiState.Ready(LabData(emptyList(), emptyList(), 0), medsGranted = false)

    @Test fun failedReloadKeepsShownData() {
        assertEquals(ready.copy(reloadError = "boom"), mergeReload(ready, UiState.Error("boom")))
    }

    @Test fun otherResultsReplaceState() {
        val next = ready.copy(medsGranted = true)
        assertSame(next, mergeReload(ready.copy(reloadError = "old"), next))
        assertSame(UiState.NeedPermission, mergeReload(ready, UiState.NeedPermission))
        val err = UiState.Error("boom")
        assertSame(err, mergeReload(UiState.Loading, err))
    }

    @Test fun abnormalValuesHaveATextMark() {
        assertEquals("", abnormalMark(point(15.0)))
        assertEquals("↑", abnormalMark(point(25.0)))
        assertEquals("↓", abnormalMark(point(5.0)))
        assertEquals("H", abnormalMark(point(25.0, flag = "H")))
        assertEquals("", abnormalMark(point(25.0, flag = "N")))
    }

    @Test fun heatCellsMarkOutsideValuesOnly() {
        assertEquals("▲1250", heatCellText("1250", 0.7))
        assertEquals("▼3", heatCellText("3", -0.9))
        assertEquals("15", heatCellText("15", 0.5))
        assertEquals("15", heatCellText("15", null))
    }

    @Test fun trendDirectionFromAngle() {
        assertEquals(1, trendDirection(-45f))
        assertEquals(-1, trendDirection(45f))
        assertEquals(0, trendDirection(5f))
    }
}
