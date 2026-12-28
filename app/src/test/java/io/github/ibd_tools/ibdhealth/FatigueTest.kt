package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId

/** Fatigue from 0 to 4 next to the older entries from 1 to 3. All values are invented. */
class FatigueTest {
    private val zone = ZoneId.systemDefault(); private val today = LocalDate.of(2030, 1, 20)
    private fun d(back: Int) = today.minusDays(back.toLong())
    private fun ms(back: Int) = d(back).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
    private var n = 0
    private fun st(back: Int, blood: Boolean = false) = StoolEntry("a${n++}", ms(back), zone.id, 4, blood, "", 1)
    private fun sy(back: Int, c: String, i: Int = 1) = SymptomEntry("b${n++}", ms(back), zone.id, c, i, "", 1)
    private fun fa(back: Int, level: Int) = Fatigue.of(d(back), level).copy(modified = 1)
    private class Mem : StoolIo {
        val files = HashMap<String, String>()
        override fun read(name: String) = files[name]
        override fun write(name: String, text: String) { files[name] = text }
    }

    @Test fun storedNamesStay() {
        assertEquals("fatigue.json", Fatigue.LIST.file); assertTrue(Fatigue.LIST in ExtraLists.all)
        assertEquals("Müdigkeit", Fatigue.CATEGORY); assertTrue(Fatigue.CATEGORY in StoolDefaults.SYMPTOM_CATEGORIES)
        assertEquals("fatigue-2030-01-20", Fatigue.id(today))
    }

    @Test fun oneValuePerDayAlsoAfterDeletingAndEmptying() {
        var now = 100L; val c = Fatigue.LIST.core(Mem()) { now }
        c.put(Fatigue.of(today, 2)); c.put(Fatigue.of(today, 3)); assertEquals(listOf(3), c.visible().map { it.level })
        c.delete(Fatigue.id(today)); assertTrue(c.visible().isEmpty())
        c.put(Fatigue.of(today, 0)); assertEquals(listOf(0), c.visible().map { it.level }); assertEquals(1, c.all().size)
        // Deleted so long ago that only the ID is left
        c.delete(Fatigue.id(today)); now += 40L * 86_400_000; c.tidy(); assertTrue(c.all().single().isEmptied); assertFalse(c.undoDelete(Fatigue.id(today)))
        c.put(Fatigue.of(today, 4)); assertEquals(listOf(today to 4), c.visible().map { it.day to it.level })
    }

    @Test fun backupRoundTripAndRestoreOverExistingData() {
        val c = Fatigue.LIST.core(Mem()) { 100 }; c.put(Fatigue.of(d(1), 1)); c.put(Fatigue.of(d(2), 0)); c.put(Fatigue.of(d(3), 4)); c.delete(Fatigue.id(d(3)))
        val out = ByteArrayOutputStream()
        BackupArchive.write(out, Backup.encode(Backup.Data(), "app", 1), "[]", "[]", emptyList(), lists = mapOf(Fatigue.FILE to Fatigue.LIST.toBackup(c.all())))
        val back = ExtraLists.parse(BackupArchive.read(out.toByteArray().inputStream(), known = ExtraLists.names).lists).single().entries.map { it as FatigueEntry }
        assertEquals(c.all().toSet(), back.toSet())
        // Another device: same day recorded later stays, recorded earlier is replaced, and no day appears twice
        var now = 50L; val other = Fatigue.LIST.core(Mem()) { now }
        other.put(Fatigue.of(d(2), 3)); now = 200; other.put(Fatigue.of(d(1), 2)); other.merge(back)
        assertEquals(mapOf(d(1) to 2, d(2) to 0), Fatigue.perDay(other.visible())); assertEquals(2, other.visible().size)
        // Deleted here after the backup: stays deleted and is offered
        now = 300; other.delete(Fatigue.id(d(2))); assertEquals(listOf(Fatigue.id(d(2))), deletedHere(other.all(), back).map { it.id })
    }

    @Test fun oldBackupWithoutTheListAndValuesOutsideTheScale() {
        val out = ByteArrayOutputStream(); BackupArchive.write(out, Backup.encode(Backup.Data(), "app", 1), "[]", "[]", emptyList())
        assertTrue(ExtraLists.parse(BackupArchive.read(out.toByteArray().inputStream()).lists).isEmpty())
        assertThrows(Backup.BackupException::class.java) { Fatigue.LIST.fromBackup("""[{"id":"fatigue-2030-01-20","day":"2030-01-20","l":5,"m":1}]""") }
        assertThrows(IllegalArgumentException::class.java) { Fatigue.of(today, 5) }
    }

    @Test fun onlyFatigueEndsASymptomFreeDay() {
        val marks = (1..3).map { DayMark("m$it", d(it), DayMark.SYMPTOM_FREE, 1) }
        assertEquals(setOf(d(1), d(3)), DayMarks.of(marks, emptyList(), emptyList(), listOf(fa(1, 0), fa(2, 1), fa(3, 4).copy(deleted = true))).symptomFree)
    }

    @Test fun fatigueSaysNothingAboutPain() {
        val stools = (1..7).map { st(it) }; val tired = (1..7).map { fa(it, 2) }
        assertNull(SymptomGoal.of(stools, emptyList(), DayMarks.of(emptyList(), stools, emptyList(), tired), today).pain)
        val daily = buildDaily(null, stools, emptyList(), 6, emptyList(), today, fatigue = tired)
        assertFalse(TrendMetric.SYMPTOMS in daily)
        val w = WeekSummary.week(stools, emptyList(), DayMarks.NONE, d(1), tired)
        assertEquals(0, w.symptomDays); assertEquals(listOf(0, 0, 7, 0, 0), w.fatigueDays)
    }

    @Test fun trackKeepsTheScalesApart() {
        val old = listOf(sy(2, Fatigue.CATEGORY, 3)); val marks = DayMarks(symptomFree = setOf(d(4), d(9)))
        val daily = buildDaily(null, emptyList(), old, 6, emptyList(), today, marks, listOf(fa(1, 4), fa(5, 1), fa(0, 2)))
        // Symptom-free counts as 0 from the first value on, not before; the old entry stays in the strongest symptom only
        assertEquals(mapOf(d(5) to 1.0, d(4) to 0.0, d(1) to 4.0, d(0) to 2.0), daily.getValue(TrendMetric.FATIGUE))
        assertEquals(3.0, daily.getValue(TrendMetric.SYMPTOMS).getValue(d(2)), 0.0); assertFalse(d(1) in daily.getValue(TrendMetric.SYMPTOMS))
        assertFalse(TrendMetric.FATIGUE in buildDaily(null, emptyList(), old, 6, emptyList(), today, marks))
    }

    @Test fun trackWithoutSignalOrComparison() {
        // A year with little, then two months with much fatigue
        val l = (1..420).map { fa(it, if (it <= 60) 4 else it % 2) }
        val m = buildModel(null, emptyList(), emptyList(), 6, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), today, fatigue = l)
        assertTrue(TrendMetric.FATIGUE.name in m.specs); assertTrue(detectTrendChanges(m.specs.getValue(TrendMetric.FATIGUE.name)).isNotEmpty())
        assertTrue(m.signals.isEmpty()); assertTrue(m.changes.isEmpty()); assertFalse(TrendMetric.FATIGUE in m.weekly); assertTrue(m.statuses.none { it.metric == TrendMetric.FATIGUE })
    }

    @Test fun symptomFreeDaysCountTheSameEverywhere() {
        // From the first value on; a value of the day itself outweighs the mark, and days without either stay open
        val l = listOf(fa(1, 4), fa(5, 2)); val free = setOf(d(1), d(3), d(9)); val marks = DayMarks(symptomFree = free)
        val expected = mapOf(d(1) to 4, d(3) to 0, d(5) to 2)
        assertEquals(expected, Fatigue.counted(l, free)); assertTrue(Fatigue.counted(emptyList(), free).isEmpty())
        assertEquals(expected.mapValues { it.value.toDouble() }, buildDaily(null, emptyList(), emptyList(), 6, emptyList(), today, marks, l).getValue(TrendMetric.FATIGUE).toMap())
        assertEquals(Fatigue.Summary(3, 1, 2.0, 4), Fatigue.summary(l, d(30), today, free))
        assertEquals(listOf(1, 0, 1, 0, 1), WeekSummary.week(emptyList(), emptyList(), marks, d(1), l).fatigueDays)
        assertEquals(listOf(null, 2, null, 0, null, 4, null), StoolStats.aggregate(emptyList(), emptyList(), StoolPeriod.DAY, today, 6, 7, marks = marks, fatigue = l).map { it.fatigue })
    }

    @Test fun figuresOfThePeriods() {
        val l = listOf(fa(1, 0), fa(2, 3), fa(3, 1), fa(40, 4))
        assertEquals(Fatigue.Summary(3, 1, 4.0 / 3, 3), Fatigue.summary(l, d(30), today, emptySet())); assertNull(Fatigue.summary(l, d(39), d(30), emptySet()))
        val s = StoolStats.aggregate(emptyList(), emptyList(), StoolPeriod.DAY, today, 6, 4, fatigue = l)
        assertEquals(listOf(1, 3, 0, null), s.map { it.fatigue }); assertTrue(s.all { it.symptomDays == 0 && it.symptoms.isEmpty() && it.recordedDays == 0 })
    }
}
