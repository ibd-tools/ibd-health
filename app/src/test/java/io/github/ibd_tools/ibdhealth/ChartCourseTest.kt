package io.github.ibd_tools.ibdhealth

import io.github.ibd_tools.ibdhealth.ChartCourse.Step.DOWN
import io.github.ibd_tools.ibdhealth.ChartCourse.Step.LEVEL
import io.github.ibd_tools.ibdhealth.ChartCourse.Step.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ChartCourseTest {
    private fun steps(vararg v: Double) = ChartCourse.of(v.toList())?.steps

    @Test fun fewValuesHaveNoCourse() { assertNull(steps(1.0, 2.0, 3.0, 4.0, 5.0)) }

    @Test fun steadyChangeIsOneStep() {
        assertEquals(listOf(UP), steps(1.0, 2.0, 3.0, 4.0, 5.0, 6.0))
        assertEquals(listOf(DOWN), steps(6.0, 5.0, 4.0, 3.0, 2.0, 1.0, 0.0))
    }

    @Test fun turnIsTwoSteps() {
        assertEquals(listOf(UP, DOWN), steps(1.0, 1.0, 9.0, 9.0, 2.0, 1.0))
        assertEquals(listOf(DOWN, LEVEL), steps(9.0, 9.0, 1.0, 1.0, 1.0, 2.0))
    }

    @Test fun singleOutlierIsNotACourse() { assertEquals(listOf(LEVEL), steps(2.0, 2.1, 2.0, 2.1, 90.0, 2.0, 2.0, 2.1, 2.0)) }

    @Test fun equalValuesAreLevel() { assertEquals(listOf(LEVEL), steps(3.0, 3.0, 3.0, 3.0, 3.0, 3.0)) }

    @Test fun mediansOfTheThirds() { assertEquals(listOf(1.5, 3.5, 5.5), ChartCourse.of(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0))!!.medians) }

    @Test fun outsideIsSaidInWords() {
        fun p(v: Double, flag: String? = null) = LabPoint(LocalDate.of(2026, 1, 2), v, null, "$v", 2.0, 5.0, flag)
        assertNull(outsideWord(p(3.0))); assertEquals(R.string.a11y_above, outsideWord(p(6.0))); assertEquals(R.string.a11y_below, outsideWord(p(1.0)))
        assertEquals(R.string.a11y_above, outsideWord(p(6.0, "H"))); assertEquals(R.string.screens_outside_reference, outsideWord(p(3.0, "A")))
    }
}
