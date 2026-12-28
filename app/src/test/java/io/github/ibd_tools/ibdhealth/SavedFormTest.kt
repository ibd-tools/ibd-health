package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/** What an open form keeps must survive the saved state of Android, which writes it as bytes. */
class SavedFormTest {
    private fun back(x: Any): Any = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(x) }.let { ObjectInputStream(ByteArrayInputStream(it.toByteArray())).readObject() }
    private val day = LocalDate.of(2030, 1, 2)

    @Test fun entriesSurvive() {
        for (x in listOf(
            StoolEntry("a", 1, "UTC", 5, true, "note", 2, mucus = true, extras = StoolExtras(night = true, urgent = false)),
            SymptomEntry("b", 1, "UTC", "Müdigkeit", 2, "", 3),
            TherapyEntry("c", "Example", "10 mg", day, null, 4, longTerm = true, form = Route.SC),
            Reminder("d", "Check-up", day, LocalTime.of(8, 30), Repeat(3, RepeatUnit.MONTHS), calendar = true),
            Flare("e", day, null, 2, setOf(FlareKind.SYMPTOMATISCH), "", 5),
            Dose("g", "p", day, Route.SC, 2, extra = true),
            Question("f", "Text?", 1, false, 6),
            Fatigue.of(day, 3), Answers(mapOf("Bauchschmerz" to 2) + ("Blut" to 1) - "Blut", 0, false), Answers(),
            LabPoint(day, 1.5, null, "1.5", 0.5, 2.0, "N", "Lab", HcRef("r", "s"), true),
        )) assertEquals(x, back(x))
    }

    @Test fun germanDecimalCommaIsForDisplayOnly() {
        for ((s, de) in listOf("1.5" to "1,5", "<0.5" to "<0,5", "≥ 12.75" to "≥ 12,75", "7" to "7", "01.02.2030" to "01.02.2030", "1:80" to "1:80", "negativ" to "negativ", "HLA 1.5" to "HLA 1.5")) {
            assertEquals(de, shownNumber(s, Locale.GERMAN)); assertEquals(s, shownNumber(s, Locale.UK))
        }
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMAN)
            val p = LabPoint(day, 1.5, null, "1.5", null, null, null)
            assertEquals("1,5", p.shown); assertEquals("k|2030-01-02|1.5", ValueEdit.legacyPointKey("k", p)); assertEquals("1.5", fmt(1.5))
            assertEquals("6,5", sig(6.5)); assertEquals("−0,71", sig(-0.71)); assertEquals("38,0 ± 0,5", plusMinus(38.0, 0.5)); assertEquals("< 0,001", pFmt(0.0001))
        } finally { Locale.setDefault(old) }
    }
}
