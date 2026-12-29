package io.github.ibd_tools.ibdhealth

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** Which calendar entries to add, change and remove. Pure. */
object CalendarCore {
    /** [key]: the plan or reminder it belongs to; [start] in milliseconds. */
    data class Entry(val key: String, val title: String, val start: Long)
    /** An entry this app has written; the app touches no others. */
    data class Known(val event: Long, val calendar: Long, val entry: Entry)
    class Step(val keep: List<Known>, val change: List<Pair<Known, Entry>>, val add: List<Entry>, val remove: List<Known>)

    /** Entries that have begun stay in the calendar as they are and are forgotten here. [calendar] null: none chosen. */
    fun step(known: List<Known>, wanted: List<Entry>, now: Long, calendar: Long?): Step {
        val (here, elsewhere) = known.filter { it.entry.start > now }.partition { it.calendar == calendar }
        val open = (if (calendar == null) emptyList() else wanted.filter { it.start > now }).toMutableList()
        val (keep, rest) = here.partition { open.remove(it.entry) }
        val change = ArrayList<Pair<Known, Entry>>(); val remove = ArrayList(elsewhere)
        for (k in rest.sortedBy { it.entry.start }) {
            val to = open.filter { it.key == k.entry.key }.minByOrNull { it.start }
            if (to == null) remove += k else { open.remove(to); change += k to to }
        }
        return Step(keep, change, open, remove)
    }

    /** A calendar is chosen, but the permission was withdrawn: nothing is written any more. */
    fun blocked(calendar: Long?, allowed: Boolean): Boolean = calendar != null && !allowed

    fun toJson(l: List<Known>): String = JSONArray(l.map { JSONObject().put("e", it.event).put("c", it.calendar).put("k", it.entry.key).put("t", it.entry.title).put("s", it.entry.start) }).toString()
    fun fromJson(s: String?): List<Known> = if (s == null) emptyList() else JSONArray(s).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        .map { Known(it.getLong("e"), it.getLong("c"), Entry(it.getString("k"), it.getString("t"), it.getLong("s"))) }
}

/** Writes dates to a calendar of the device that the user chose. Titles never name the medication: many calendars are uploaded by their provider. */
object CalendarSync {
    val PERMISSIONS = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    private const val K_CALENDAR = "calendar"; private const val K_NAME = "name"; private const val K_KNOWN = "known"
    private const val HOUR = 3_600_000L
    // Device state, not part of the backup: the IDs mean nothing elsewhere
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("calendar_state", Context.MODE_PRIVATE)

    fun allowed(ctx: Context) = PERMISSIONS.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    fun chosen(ctx: Context): Long? = prefs(ctx).getLong(K_CALENDAR, -1).takeIf { it >= 0 }
    fun blocked(ctx: Context) = CalendarCore.blocked(chosen(ctx), allowed(ctx))
    fun name(ctx: Context): String = prefs(ctx).getString(K_NAME, null).orEmpty()
    fun choose(ctx: Context, c: Target?) {
        prefs(ctx).edit().apply { if (c == null) { remove(K_CALENDAR); remove(K_NAME) } else { putLong(K_CALENDAR, c.id); putString(K_NAME, c.name) } }.apply()
        Reminders.changed(ctx)
    }

    /** [account] null: only on this device. */
    class Target(val id: Long, val name: String, val account: String?)
    fun targets(ctx: Context): List<Target> = ctx.contentResolver.query(Calendars.CONTENT_URI,
        arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE),
        "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}", null, null)?.use { c ->
        buildList { while (c.moveToNext()) add(Target(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).takeIf { c.getString(3) != android.provider.CalendarContract.ACCOUNT_TYPE_LOCAL })) }
    }.orEmpty()

    /** Blocking. */
    @Synchronized fun run(ctx: Context, wanted: List<CalendarCore.Entry>) {
        val p = prefs(ctx); val known = runCatching { CalendarCore.fromJson(p.getString(K_KNOWN, null)) }.getOrDefault(emptyList())
        val calendar = chosen(ctx)
        if (!allowed(ctx) || known.isEmpty() && (calendar == null || wanted.isEmpty())) return
        val s = CalendarCore.step(known, wanted, System.currentTimeMillis(), calendar); val cr = ctx.contentResolver
        val now = s.keep.toMutableList()
        // Whatever fails stays noted as it was and is tried again next time
        fun attempt(old: CalendarCore.Known?, block: () -> CalendarCore.Known?) {
            try { block()?.let { now += it } } catch (e: Exception) { Log.w("CalendarSync", "calendar entry not written", e); old?.let { now += it } }
        }
        fun uri(k: CalendarCore.Known) = ContentUris.withAppendedId(Events.CONTENT_URI, k.event)
        fun values(e: CalendarCore.Entry) = ContentValues().apply { put(Events.TITLE, e.title); put(Events.DTSTART, e.start); put(Events.DTEND, e.start + HOUR) }
        fun add(e: CalendarCore.Entry): CalendarCore.Known? {
            val v = values(e).apply { put(Events.CALENDAR_ID, calendar); put(Events.EVENT_TIMEZONE, java.time.ZoneId.systemDefault().id); put(Events.ACCESS_LEVEL, Events.ACCESS_PRIVATE) }
            return cr.insert(Events.CONTENT_URI, v)?.let { CalendarCore.Known(ContentUris.parseId(it), calendar!!, e) }
        }
        for (k in s.remove) attempt(k) { cr.delete(uri(k), null, null); null }
        for ((k, e) in s.change) attempt(k) { if (cr.update(uri(k), values(e), null, null) > 0) k.copy(entry = e) else add(e) }
        for (e in s.add) attempt(null) { add(e) }
        p.edit().putString(K_KNOWN, CalendarCore.toJson(now)).commit()
    }
}

/** Returns the function to call after something with a reminder or a calendar entry was saved: asks for what is still missing. */
@Composable
fun rememberPlanSetup(): (remind: Boolean, calendar: Boolean) -> Unit {
    val ctx = LocalContext.current
    var choose by remember { mutableStateOf(false) }; var wanted by remember { mutableStateOf(false) }
    fun calendar() { if (CalendarSync.chosen(ctx) == null) choose = true else Reminders.changed(ctx) }
    // One request for everything: Android drops a second one while the first is open
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (wanted) { if (CalendarSync.allowed(ctx)) calendar() else Toast.makeText(ctx, R.string.calendar_denied, Toast.LENGTH_LONG).show() }
    }
    if (choose) CalendarDialog(canClear = false) { choose = false }
    return { remind, cal ->
        wanted = cal
        val missing = (if (remind && !Reminders.permitted(ctx)) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()) + (if (cal && !CalendarSync.allowed(ctx)) CalendarSync.PERMISSIONS else emptyList())
        if (missing.isNotEmpty()) ask.launch(missing.toTypedArray()) else if (cal) calendar()
    }
}

@Composable
private fun CalendarDialog(canClear: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val all = remember { runCatching { CalendarSync.targets(ctx) }.getOrDefault(emptyList()) }
    AlertDialog(onClose, title = { Text(stringResource(R.string.calendar_choose)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (all.isEmpty()) R.string.calendar_none else R.string.calendar_hint), style = MaterialTheme.typography.bodyMedium)
            for (c in all) Column(Modifier.fillMaxWidth().selectable(c.id == CalendarSync.chosen(ctx), role = Role.RadioButton) { CalendarSync.choose(ctx, c); onClose() }.tapHeight().padding(vertical = 6.dp)) {
                Text(c.name, style = MaterialTheme.typography.titleMedium, color = if (c.id == CalendarSync.chosen(ctx)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                Text(c.account ?: stringResource(R.string.calendar_local), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (canClear) TextButton({ CalendarSync.choose(ctx, null); onClose() }) { Text(stringResource(R.string.calendar_off)) }
        }
    }, confirmButton = { TextButton(onClose) { Text(stringResource(R.string.flare_cancel)) } })
}

/** Says that the permission for the chosen calendar is gone; [otherwise] if all is well or none was chosen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalendarCard(modifier: Modifier = Modifier, otherwise: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    var blocked by remember { mutableStateOf(CalendarSync.blocked(ctx)) }
    fun check() { val b = CalendarSync.blocked(ctx); if (blocked && !b) Reminders.changed(ctx); blocked = b }
    OnResume(::check)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { check() }
    if (!blocked) { otherwise(); return }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.reminder_calendar_blocked), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            FlowRow {
                TextButton({ ask.launch(CalendarSync.PERMISSIONS.toTypedArray()) }) { Text(stringResource(R.string.reminder_notify_allow)) }
                // Android no longer asks after two refusals
                TextButton({ ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }) { Text(stringResource(R.string.reminder_notify_settings)) }
                TextButton({ CalendarSync.choose(ctx, null); check() }) { Text(stringResource(R.string.calendar_off)) }
            }
        }
    }
}

/** Change or switch off the calendar; nothing as long as none was chosen. */
@Composable
fun CalendarSetting() = CalendarCard(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
    val ctx = LocalContext.current; var open by remember { mutableStateOf(false) }
    if (CalendarSync.chosen(ctx) != null) OutlinedButton({ open = true }, Modifier.padding(start = 16.dp, bottom = 16.dp)) { Text(stringResource(R.string.calendar_setting, CalendarSync.name(ctx))) }
    if (open) CalendarDialog(canClear = true) { open = false }
}
