package io.github.ibd_tools.ibdhealth

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.concurrent.thread

/** Doses and their plans. A plan is never deleted by the app, so that a dose always finds its medication. */
object DoseLog {
    val plans: ExtraList<DosePlan> = ExtraList(DosePlan.FILE, R.string.dose_plan_title, DosePlan::fromJson, DosePlan::toJson, { 0L }, { e, m, d -> e.copy(modified = m, deleted = d) },
        { c, e -> e.name to c.getString(R.string.dose_plan_title) }) { Reminders.changed(it) }
    val doses: ExtraList<Dose> = ExtraList(Dose.FILE, R.string.dose_title, Dose::fromJson, Dose::toJson, { it.date.toEpochDay() }, { e, m, d -> e.copy(modified = m, deleted = d) },
        { c, e -> c.getString(R.string.dose_of, name(c, e.plan)) to DATE_LONG.format(e.date) }) { Reminders.changed(it) }

    fun name(ctx: Context, plan: String): String = plans.entries(ctx).firstOrNull { it.id == plan }?.name?.ifBlank { null } ?: "?"
    fun log(ctx: Context, m: Med, meds: List<Med>) = DoseCore.log(m, meds, plans.entries(ctx), doses.entries(ctx))

    /** Saves the plan of a medication after [edit]. Should there be several, the doses move to the one that stays in use. */
    fun savePlan(ctx: Context, m: Med, meds: List<Med>, edit: (DosePlan) -> DosePlan = { it }): Pair<DosePlan, UiText?> {
        val log = log(ctx, m, meds)
        val old = log.plan ?: DoseCore.newPlan(m, plans.core(ctx).all())
        val new = edit(old).copy(refs = (m.refs + old.refs).distinct(), name = m.name)
        if (log.plan == null || new != old) plans.put(ctx, new)?.let { return new to it }
        for (p in log.plans) if (p.id != new.id) {
            move(ctx, log.doses.filter { it.plan == p.id }, new.id)?.let { return new to it }
            if (p.scheduled || p.remind) plans.put(ctx, p.copy(every = Repeat(), days = emptySet(), induction = null, remind = false))?.let { return new to it }
        }
        return new to null
    }
    private fun move(ctx: Context, l: List<Dose>, plan: String): UiText? = l.firstNotNullOfOrNull { doses.put(ctx, it.copy(plan = plan)) }

    /** Assigns doses whose medication is gone to another one. */
    fun assign(ctx: Context, planId: String, m: Med, meds: List<Med>): UiText? {
        val (p, e) = savePlan(ctx, m, meds)
        return e ?: move(ctx, doses.entries(ctx).filter { it.plan == planId && it.plan != p.id }, p.id)
    }

    /** Records a dose; route and point come from the plan. [extra]: outside the plan. Returns it, or what went wrong. */
    fun give(ctx: Context, m: Med, meds: List<Med>, date: LocalDate, extra: Boolean = false): Pair<Dose?, UiText?> {
        val (p, e) = savePlan(ctx, m, meds); if (e != null) return null to e
        val d = log(ctx, m, meds).dated(Dose(UUID.randomUUID().toString(), p.id, date, extra = extra), date)
        return doses.put(ctx, d).let { (if (it == null) d else null) to it }
    }

    /** Records doses that were given as planned. */
    fun givePlanned(ctx: Context, m: Med, meds: List<Med>, l: List<DoseCore.Next>): Pair<List<Dose>, UiText?> {
        val (p, e) = savePlan(ctx, m, meds); if (e != null) return emptyList<Dose>() to e
        val new = l.map { Dose(UUID.randomUUID().toString(), p.id, it.date, p.routeAt(it.point), it.point) }
        return doses.putAll(ctx, new).let { (if (it == null) new else emptyList()) to it }
    }
}

/** Reminders, their inexact alarm and the notifications. One alarm is enough: it wakes the app for whatever comes next. */
object Reminders {
    val list: ExtraList<Reminder> = ExtraList(Reminder.FILE, R.string.reminder_title, Reminder::fromJson, Reminder::toJson, { it.date.toEpochDay() },
        { e, m, d -> e.copy(modified = m, deleted = d) }, { c, e -> e.title to c.getString(R.string.reminder_title) + " · " + DATE_LONG.format(e.date) }) { changed(it) }

    const val ACTION_DUE = "io.github.ibd_tools.ibdhealth.REMINDER_DUE"
    private const val CHANNEL = "reminders"
    private const val NOTIFICATION_ID = 7201
    private const val K_CHECKED = "checked"   // days whose check-in was answered
    private const val K_TOLD = "told"; private const val K_ALARM = "alarm"; private const val K_PERIODS = "periods"
    // Device state, not part of the backup: only IDs and dates
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("reminder_state", Context.MODE_PRIVATE)

    /** Dates for the calendar: those of the plans and reminders the user chose. */
    private fun calendar(ctx: Context, today: LocalDate): List<CalendarCore.Entry> {
        val zone = ZoneId.systemDefault(); val doses = DoseLog.doses.entries(ctx); val known = periods(ctx)
        return DoseLog.plans.entries(ctx).flatMap { p ->
            DoseCore.upcoming(p, doses.filter { it.plan == p.id }, known[p.id], today).map { n ->
                val title = when (p.routeAt(n.point)) { Route.IV -> R.string.calendar_infusion; Route.SC -> R.string.calendar_injection; else -> R.string.calendar_medication }
                CalendarCore.Entry("dose:" + p.id, ctx.getString(title), n.date.atTime(n.time ?: p.clock.first()).atZone(zone).toInstant().toEpochMilli())
            }
        } + list.entries(ctx).filter { it.calendar && !it.finished }.map { CalendarCore.Entry("reminder:" + it.id, it.title, it.date.atTime(it.time).atZone(zone).toInstant().toEpochMilli()) }
    }

    private var periods by mutableStateOf<Map<String, Period>?>(null)
    private fun periods(ctx: Context) = periods ?: prefs(ctx).getStringSet(K_PERIODS, null).orEmpty()
        .mapNotNull { s -> runCatching { s.split('|').let { (id, a, b) -> id to Period(LocalDate.parse(a), b.ifEmpty { null }?.let(LocalDate::parse)) } }.getOrNull() }.toMap().also { periods = it }
    /** To be called with the current medications; [hc] null = Health Connect cannot be read. */
    fun medications(ctx: Context, plans: List<DosePlan>, own: List<TherapyEntry>, hc: List<Therapy>?) {
        val old = periods(ctx); val new = DoseCore.periods(plans, own, hc, old)
        if (new == old) return
        periods = new; prefs(ctx).edit().putStringSet(K_PERIODS, new.mapTo(HashSet()) { (id, p) -> "$id|${p.start}|${p.end ?: ""}" }).apply(); changed(ctx)
    }

    /** Observable in Compose. */
    fun dues(ctx: Context, today: LocalDate): List<Due> =
        ReminderCore.dues(list.entries(ctx)) + DoseCore.dues(DoseLog.plans.entries(ctx), DoseLog.doses.entries(ctx), periods(ctx), today)

    /** The questions of the daily check-in; not part of [dues], so they never count as overdue. */
    private fun checkIns(ctx: Context, now: LocalDateTime): List<Due> {
        if (!CheckInPrefs.on(ctx)) return emptyList()
        val diary = StoolRepo.core(ctx)
        val free = DayMarks.of(DayMark.LIST.core(ctx).visible(), diary.stools(), diary.symptoms(), Fatigue.LIST.core(ctx).visible()).symptomFree
        return CheckIn.dues(CheckInPrefs.time(ctx), now, free + checked(ctx))
    }
    private fun checked(ctx: Context): Set<LocalDate> = prefs(ctx).getStringSet(K_CHECKED, null).orEmpty().mapNotNullTo(HashSet()) { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun isChecked(ctx: Context, day: LocalDate) = day in checked(ctx)
    /** The check-in of [day] was answered, or its answer was taken back: the notification goes and does not come again. */
    fun setChecked(ctx: Context, day: LocalDate, on: Boolean) {
        val l = checked(ctx).filter { it.isAfter(LocalDate.now().minusDays(7)) && it != day } + listOfNotNull(day.takeIf { on })
        prefs(ctx).edit().putStringSet(K_CHECKED, l.mapTo(HashSet()) { it.toString() }).apply(); changed(ctx)
    }

    fun changed(ctx: Context) { val app = ctx.applicationContext; thread(name = "reminders") { runCatching { update(app, quiet = true) } } }

    /** Announces what is due and sets the alarm for what comes next. Blocking. */
    @Synchronized fun update(ctx: Context, quiet: Boolean = false) {
        val p = prefs(ctx); val zone = ZoneId.systemDefault()
        val complete = listOf(list, DoseLog.plans, DoseLog.doses).all { it.core(ctx).loadError == null }
        val now = System.currentTimeMillis(); val local = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val s = ReminderCore.step(dues(ctx, local.toLocalDate()) + checkIns(ctx, local), now, zone, p.getStringSet(K_TOLD, null).orEmpty(), p.getLong(K_ALARM, 0), quiet, complete)
        // Before notifying: rather one reminder lost than the same one again and again
        p.edit().putStringSet(K_TOLD, s.told).putLong(K_ALARM, s.alarm).commit()
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_DUE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (s.alarm == 0L) am.cancel(pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.alarm, pi)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        for (n in nm.activeNotifications) if (n.id == NOTIFICATION_ID && n.tag !in s.past) nm.cancel(n.tag, n.id)
        if (s.notify.isNotEmpty() && canNotify(ctx)) for (d in s.notify) nm.notify(d.id, NOTIFICATION_ID, notification(ctx, d, d.millis(zone)))
        if (complete) CalendarSync.run(ctx, calendar(ctx, LocalDate.now(zone)))
    }

    fun permitted(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    /** Also false if the user switched off the app's notifications or this kind of them. */
    fun canNotify(ctx: Context): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.reminder_title), NotificationManager.IMPORTANCE_DEFAULT))
        return permitted(ctx) && nm.areNotificationsEnabled() && nm.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /**
     * Goes to the open app if there is one, so that nothing entered there is lost; the lock screen comes back by itself. Otherwise like a start
     * from the launcher: with another action, a later tap on the app icon would open the app a second time.
     */
    private fun checkInIntent(ctx: Context, day: LocalDate) = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
        it.putExtra(CheckIn.EXTRA_DAY, day.toEpochDay()).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        PendingIntent.getActivity(ctx, day.toEpochDay().toInt(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun notification(ctx: Context, d: Due, time: Long) = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_reminder_notify)
        .setContentTitle(ctx.getString(R.string.reminder_public)).setContentText(ReminderCore.shownTitle(d, AppLock.enabled(ctx))?.let {
            if (d.day != null) ctx.getString(R.string.checkin_notification, DATE_LONG.format(d.day)) else if (d.dose) ctx.getString(R.string.dose_of, it) else it })
        // The check-in stays until it is answered, also if the form was closed again
        .setWhen(time).setShowWhen(true).setAutoCancel(d.day == null).setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setContentIntent(if (d.day != null) checkInIntent(ctx, d.day) else ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let { PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) })
        // Lock screen: neither the title nor that it is about a medication
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_reminder_notify).setContentTitle(ctx.getString(R.string.reminder_public)).build())
        .build()
}

/** Own alarm, and the system events after which alarms are gone or wrong: restart, app update, new time or time zone. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val app = context.applicationContext; val pending = goAsync()
        thread(name = "reminders") { try { runCatching { Reminders.update(app) } } finally { pending.finish() } }
    }
    private companion object {
        val ACTIONS = setOf(Reminders.ACTION_DUE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
    }
}
