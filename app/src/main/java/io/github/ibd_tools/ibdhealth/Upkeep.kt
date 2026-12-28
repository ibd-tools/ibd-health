package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Housekeeping when the app is opened: expired files and the automatic backup. Every step stands on its own. */
object Upkeep {
    private const val EVERY_MS = 3_600_000L
    private var last = 0L
    /**
     * Creates every process-wide object with observable state. To be called on the main thread before the first screen is composed: if [run]
     * or a reload creates one in the background while a screen is being composed, that screen cannot read it and the app crashes.
     */
    fun createStates(): List<Any> = ExtraLists.all +
        listOf(DocRepo, TherapyRepo, FlareRepo, StoolRepo, CsvMirror, HrvStore, Reminders, AutoBackup, ChartMarks, CheckInPage, AppLock)

    /** Called whenever the app comes to the front: Android may keep the process for days. */
    suspend fun run(ctx: Context) {
        val now = android.os.SystemClock.elapsedRealtime()
        val clean = last == 0L || now - last > EVERY_MS
        if (clean) last = now
        val app = ctx.applicationContext
        withContext(Dispatchers.IO) {
            if (clean) {
                runCatching { CaptureCache.cleanOld(app) }
                runCatching { ImportDraft.cleanOld(app) }
                runCatching { DocRepo.purge(app) }
                runCatching { StoolRepo.core(app).tidy() }
                runCatching { FlareRepo.core(app).tidy() }
                runCatching { TherapyRepo.core(app).tidy() }
                for (l in ExtraLists.all) runCatching { l.core(app).tidy() }
                runCatching { ImportLog.tidy(app) }
                runCatching { ImportTrash.purge(app) }
                runCatching { Trash.purge(app) }
            }
            runCatching { Reminders.update(app) }
            runCatching { BodyCache.dropIfRevoked(app, HealthRepo(app).granted()) }
            AutoBackup.load(app); AutoBackup.start(app)
        }
    }
}

@Composable
fun UpkeepOnResume() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) scope.launch { Upkeep.run(ctx) } }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
}

/** A backup that fails unnoticed is worse than none: say so once per app start. */
@Composable
fun AutoBackupNotice() {
    val e = AutoBackup.notice ?: return
    AlertDialog(onDismissRequest = { AutoBackup.notice = null }, title = { Text(stringResource(R.string.auto_backup_title)) },
        text = { Text(stringResource(R.string.auto_backup_failed, e)) },
        confirmButton = { TextButton({ AutoBackup.notice = null }) { Text(stringResource(R.string.flare_ok)) } })
}
