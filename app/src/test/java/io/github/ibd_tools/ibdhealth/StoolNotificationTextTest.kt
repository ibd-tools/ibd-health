package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class StoolNotificationTextTest {
    private val t = ZonedDateTime.of(2026, 3, 5, 8, 15, 0, 0, ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli()

    @Test fun titles() {
        assertEquals(UiText(R.string.stool_notification_saved, 6), StoolNotificationText.title(6))
        assertEquals(UiText(R.string.stool_notification_saved_blood, 6), StoolNotificationText.title(6, true))
        assertEquals(UiText(R.string.stool_notification_saved_mucus, 6), StoolNotificationText.title(6, withMucus = true))
        assertEquals(UiText(R.string.stool_notification_saved_blood_mucus, 6), StoolNotificationText.title(6, true, true))
    }

    @Test fun appLockHidesWhatWasLogged() {
        for (blood in listOf(false, true)) for (mucus in listOf(false, true))
            assertEquals(UiText(R.string.stool_notification_public), StoolNotificationText.title(6, blood, mucus, locked = true))
    }

    @Test fun timeInEntryZone() {
        assertEquals("08:15", StoolNotificationText.time(t, "Europe/Berlin"))
        assertEquals("02:15", StoolNotificationText.time(t, "America/New_York"))
        assertEquals(UiText(R.string.stool_notification_detail, "08:15"), StoolNotificationText.detail(t, "Europe/Berlin"))
    }

    @Test fun line() {
        assertEquals(UiText(R.string.stool_notification_line, UiText(R.string.stool_notification_saved, 3), "08:15"), StoolNotificationText.line(3, t, "Europe/Berlin"))
        assertEquals(UiText(R.string.stool_notification_line, UiText(R.string.stool_notification_saved_blood, 3), "08:15"), StoolNotificationText.line(3, t, "Europe/Berlin", true))
        assertEquals(UiText(R.string.stool_notification_line, UiText(R.string.stool_notification_saved_blood_mucus, 3), "08:15"), StoolNotificationText.line(3, t, "Europe/Berlin", true, true))
    }

    @Before fun resetGate() = StoolTapGate.resetForTest()

    @Test fun buttonDescription() = assertEquals(UiText(R.string.stool_notification_button, 4), StoolNotificationText.buttonDescription(4))

    @Test fun gateRejectsSecondTapInCooldown() {
        assertTrue(StoolTapGate.tryAcquire(10_000, 0, 3000))
        assertFalse(StoolTapGate.tryAcquire(10_000, 0, 3000))
        assertFalse(StoolTapGate.tryAcquire(12_999, 0, 3000))
        assertTrue(StoolTapGate.tryAcquire(13_000, 0, 3000))
    }

    @Test fun gateHonoursPersistedTimestamp() {
        assertFalse(StoolTapGate.tryAcquire(10_000, 9_000, 3000))
        assertTrue(StoolTapGate.tryAcquire(10_000, 5_000, 3000))
    }

    @Test fun gateIsAtomicUnderContention() {
        val ok = java.util.concurrent.atomic.AtomicInteger()
        val ts = (1..16).map { Thread { if (StoolTapGate.tryAcquire(50_000, 0, 3000)) ok.incrementAndGet() } }
        ts.forEach { it.start() }; ts.forEach { it.join() }
        assertEquals(1, ok.get())
    }

    @Test fun millisUntilMidnight() {
        val z = ZoneId.of("Europe/Berlin")
        assertEquals(3_600_000L, millisUntilMidnight(ZonedDateTime.of(2026, 3, 5, 23, 0, 0, 0, z)))
        assertEquals(1000L, millisUntilMidnight(ZonedDateTime.of(2026, 3, 5, 23, 59, 59, 999_000_000, z)))
    }
}
