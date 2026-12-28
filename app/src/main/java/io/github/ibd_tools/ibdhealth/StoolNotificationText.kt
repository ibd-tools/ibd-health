package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

/** Texts of the quick confirmation (pure functions, JVM-testable). */
object StoolNotificationText {
    private val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun time(time: Long, zoneId: String): String =
        HHMM.format(Instant.ofEpochMilli(time).atZone(zoneOrDefault(zoneId)))

    /** With the app lock on ([locked]) the confirmation does not say what was logged, like the reminders. */
    fun title(bristol: Int, withBlood: Boolean = false, withMucus: Boolean = false, locked: Boolean = false): UiText = if (locked) PUBLIC else UiText(
        when {
            withBlood && withMucus -> R.string.stool_notification_saved_blood_mucus
            withBlood -> R.string.stool_notification_saved_blood
            withMucus -> R.string.stool_notification_saved_mucus
            else -> R.string.stool_notification_saved
        },
        bristol,
    )

    /** For the lock screen when the device hides sensitive content there: neither what was logged nor details. */
    val PUBLIC: UiText = UiText(R.string.stool_notification_public)

    /** Second line, e.g. „um 08:15 Uhr“. */
    fun detail(time: Long, zoneId: String): UiText = UiText(R.string.stool_notification_detail, time(time, zoneId))

    /** Single-line text for toast/notification: „BM 6 gespeichert · 08:15“. */
    fun line(bristol: Int, time: Long, zoneId: String, withBlood: Boolean = false, withMucus: Boolean = false): UiText =
        UiText(R.string.stool_notification_line, title(bristol, withBlood, withMucus), time(time, zoneId))

    /** Notice when a tap was discarded during the cooldown. */
    @StringRes val COOLDOWN_TOAST: Int = R.string.stool_notification_cooldown

    /** Accessibility text of the widget button. */
    fun buttonDescription(bristol: Int): UiText = UiText(R.string.stool_notification_button, bristol)
}

/**
 * Atomic cooldown against double taps: process-wide timestamp via compare-and-set, plus the
 * persisted timestamp (survives process death). Two simultaneous taps cannot both get through.
 */
object StoolTapGate {
    private val last = AtomicLong(0L)

    /** true if this tap counts (then [now] is noted as the last tap; the caller persists it). */
    fun tryAcquire(now: Long, persistedLast: Long, cooldownMs: Long): Boolean {
        while (true) {
            val seen = last.get()
            val ref = maxOf(seen, persistedLast)
            if (now - ref in 0 until cooldownMs) return false
            if (last.compareAndSet(seen, now)) return true
        }
    }

    internal fun resetForTest() { last.set(0L) }
}
