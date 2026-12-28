package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.text.input.VisualTransformation
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private fun gapText(g: BackupExport.Gap) = UiText(when (g) {
    BackupExport.Gap.DIARY -> R.string.backup_gap_diary
    BackupExport.Gap.HRV -> R.string.backup_gap_hrv
    BackupExport.Gap.IMPORT_LOG -> R.string.backup_gap_log
    BackupExport.Gap.HEALTH_CONNECT -> R.string.backup_gap_hc
})

/** Section “Backup” in the settings: write a file with all data, or merge one (also from another installation) into this app. */
/** Export and import run here, independent of the screen: leaving it must neither stop them nor hide the result. */
private object BackupJob {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    var busy by mutableStateOf(false)
    var msg by mutableStateOf<String?>(null)
    var opened by mutableStateOf<FullBackup.Opened?>(null)
    var done by mutableStateOf<BackupRestore.Result?>(null)
    var askImport by mutableStateOf<Uri?>(null)
    var wrong by mutableStateOf(false)
    var follow by mutableStateOf<List<UiText>>(emptyList())
    /** Language of the backup, if its settings were taken over. */
    var language: String? = null
    /** Entries left out of Health Connect although it does not hold them. */
    var leftOut by mutableStateOf(0)

    private fun work(block: suspend () -> Unit) { if (busy) return; busy = true; scope.launch { try { block() } finally { busy = false } } }

    fun export(ctx: Context, uri: Uri, pw: String) = work {
        msg = try {
            withContext(Dispatchers.IO) {
                val r = FullBackup.export(ctx, uri, pw)
                (listOf(ctx.getString(R.string.backup_saved, summary(ctx, r.data) + " " + ctx.getString(R.string.backup_summary_extra, r.therapies, r.documents))) +
                    r.gaps.map { gapText(it).resolve(ctx) } + listOfNotNull(ctx.getString(R.string.backup_without_meds).takeIf { r.withoutMeds },
                        ctx.getString(R.string.backup_gap_documents).takeIf { r.extraError || r.missingFiles > 0 })).joinToString("\n")
            }
        } catch (e: Throwable) {
            // Do not leave a file that looks like a backup
            withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) } }
            if (e is CancellationException) throw e
            ctx.getString(R.string.backup_save_failed, e.message ?: e.javaClass.simpleName)
        }
    }

    fun load(ctx: Context, uri: Uri, password: String?) = work {
        msg = null; wrong = false
        try {
            val o = withContext(Dispatchers.IO) { if (password == null && FullBackup.isEncrypted(ctx, uri)) null else FullBackup.open(ctx, uri, password) }
            if (o == null) askImport = uri else { opened = o; askImport = null }
        } catch (e: CancellationException) { throw e }
        catch (e: BackupCrypto.WrongPassword) { wrong = true }
        catch (e: Backup.BackupException) {
            askImport = null
            msg = ctx.getString(when (e.reason) {
                Backup.Reason.NOT_A_BACKUP -> R.string.backup_not_a_backup
                Backup.Reason.NEWER_VERSION -> R.string.backup_newer
                Backup.Reason.DAMAGED -> R.string.backup_damaged
            })
        } catch (e: Exception) { askImport = null; msg = ctx.getString(R.string.backup_open_failed, e.message ?: e.javaClass.simpleName) }
    }

    fun restore(ctx: Context, o: FullBackup.Opened, settings: Boolean, hc: Boolean, missing: Int) = work {
        leftOut = if (hc) 0 else missing; language = if (settings) o.loaded.data.prefs["ui"]?.get(AppLanguagePref.K) as? String else null
        done = withContext(Dispatchers.IO) { FullBackup.restore(ctx, o, settings, hc) }
    }

    fun then(block: suspend () -> List<UiText>) = work {
        follow = try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { listOf(UiText(R.string.deleted_text, e.message ?: e.javaClass.simpleName)) }
    }
}

@Composable
fun BackupSettings() {
    val ctx = LocalContext.current; val app = ctx.applicationContext
    val busy = BackupJob.busy; val msg = BackupJob.msg
    var askExport by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = exportPassword; exportPassword = ""
        if (uri != null && pw.isNotEmpty()) BackupJob.export(app, uri, pw)
        else if (uri != null) runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) BackupJob.load(app, uri, null) }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.backup_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ askExport = true }, enabled = !busy) { Text(stringResource(R.string.backup_export)) }
            OutlinedButton({ open.launch(arrayOf("*/*")) }, enabled = !busy) { Text(stringResource(R.string.backup_import)) }
        }
        if (busy) Text(stringResource(R.string.backup_busy), style = MaterialTheme.typography.bodySmall)
        msg?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
    HorizontalDivider()
    AutoBackupSettings()
    HorizontalDivider()

    if (askExport) PasswordDialog(repeat = true, onDismiss = { askExport = false }) { pw ->
        askExport = false; exportPassword = pw; create.launch("ibd-health-${LocalDate.now()}.${FullBackup.EXT}")
    }
    BackupJob.askImport?.let { uri -> PasswordDialog(repeat = false, wrong = BackupJob.wrong, busy = busy, onDismiss = { BackupJob.askImport = null; BackupJob.wrong = false }) { BackupJob.load(app, uri, it) } }
    BackupJob.opened?.let { o -> if (BackupJob.done == null) ImportDialog(o, busy, onCancel = { BackupJob.opened = null }) { settings, hc, missing -> BackupJob.restore(app, o, settings, hc, missing) } }
    BackupJob.done?.let { r ->
        var brought by remember { mutableStateOf(false) }; var replaced by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.backup_done_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BackupJob.opened?.let { o -> Text(stringResource(R.string.backup_done_content, summary(ctx, o.loaded.data) + " " +
                        stringResource(R.string.backup_summary_extra, o.therapies.count { !it.deleted }, o.documents.count { !it.deleted }))) }
                    Text(stringResource(R.string.backup_done_text, r.reports, r.hcWritten))
                    Text(stringResource(R.string.backup_done_folder), style = MaterialTheme.typography.bodySmall)
                    if (BackupJob.leftOut > 0) Text(stringResource(R.string.backup_left_out, BackupJob.leftOut), color = MaterialTheme.colorScheme.error)
                    for (p in r.problems + BackupJob.follow) Text(p.text(), color = MaterialTheme.colorScheme.error)
                    if (r.held.deleted > 0) {
                        Text(stringResource(if (brought) R.string.backup_held_restored else R.string.backup_held_deleted, r.held.deleted))
                        if (!brought) TextButton({ brought = true; BackupJob.then { BackupRestore.bringBack(app, r.held) } }, enabled = !busy) { Text(stringResource(R.string.deleted_restore)) }
                    }
                    if (r.held.differing.isNotEmpty()) {
                        Text(stringResource(if (replaced) R.string.backup_differing_replaced else R.string.backup_differing, r.held.differing.size))
                        if (!replaced) TextButton({ replaced = true; BackupJob.then { BackupRestore.useBackupValues(app, r.held) } }, enabled = !busy) { Text(stringResource(R.string.backup_differing_use)) }
                    }
                    if (busy) Text(stringResource(R.string.backup_busy))
                }
            },
            // Settings and caches are held in memory in many places: only a fresh start shows the imported state everywhere
            confirmButton = { TextButton({ restart(ctx) }, enabled = !busy) { Text(stringResource(R.string.backup_restart)) } },
        )
    }
}

/** [repeat]: new password, typed twice. Otherwise the password of an existing file. */
@Composable
private fun PasswordDialog(repeat: Boolean, wrong: Boolean = false, busy: Boolean = false, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val ok = if (repeat) a.length >= BackupCrypto.MIN_PASSWORD && a == b else a.isNotEmpty()
    val look = if (visible) VisualTransformation.None else PasswordVisualTransformation()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.backup_password)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (repeat) Text(stringResource(R.string.backup_password_warning, BackupCrypto.MIN_PASSWORD), style = MaterialTheme.typography.bodyMedium)
                val kb = KeyboardOptions(keyboardType = KeyboardType.Password)
                OutlinedTextField(a, { a = it }, label = { Text(stringResource(R.string.backup_password)) }, singleLine = true,
                    visualTransformation = look, keyboardOptions = kb, isError = wrong,
                    supportingText = if (repeat && a.isNotEmpty() && a.length < BackupCrypto.MIN_PASSWORD) ({ Text(stringResource(R.string.backup_password_short, BackupCrypto.MIN_PASSWORD)) }) else null)
                if (repeat) OutlinedTextField(b, { b = it }, label = { Text(stringResource(R.string.backup_password_repeat)) }, singleLine = true,
                    visualTransformation = look, keyboardOptions = kb, isError = b.isNotEmpty() && a != b,
                    supportingText = if (b.isNotEmpty() && a != b) ({ Text(stringResource(R.string.backup_password_differs)) }) else null)
                CheckRow(visible, stringResource(R.string.backup_password_show)) { visible = it }
                if (wrong) Text(stringResource(R.string.backup_password_wrong), color = MaterialTheme.colorScheme.error)
                if (busy) Text(stringResource(R.string.backup_busy), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ onOk(a) }, enabled = ok && !busy) { Text(stringResource(R.string.backup_password_ok)) } },
        dismissButton = { TextButton(onDismiss, enabled = !busy) { Text(stringResource(R.string.backup_cancel)) } },
    )
}

@Composable
private fun AutoBackupSettings() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { AutoBackup.load(ctx) }
    val st = AutoBackup.status ?: return
    var folder by remember { mutableStateOf<Uri?>(null) }
    var failed by remember { mutableStateOf(false) }; var foreign by remember { mutableStateOf(false) }
    LaunchedEffect(st.folder) { foreign = st.folder != null && withContext(Dispatchers.IO) { AutoBackup.foreignFiles(ctx, Uri.parse(st.folder)) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            folder = uri
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(st.folder != null, stringResource(R.string.auto_backup_title), hint = stringResource(R.string.auto_backup_hint, AutoBackup.KEEP, AutoBackup.MONTHS),
            style = MaterialTheme.typography.titleMedium) { if (it) pick.launch(null) else AutoBackup.disable(ctx) }
        if (st.folder != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (d in AutoBackup.INTERVALS) FilterChip(st.days == d, { AutoBackup.setDays(ctx, d) }, label = {
                    Text(stringResource(when (d) { 1 -> R.string.auto_backup_daily; 7 -> R.string.auto_backup_weekly; else -> R.string.auto_backup_monthly }))
                })
            }
            Text(if (st.lastOk == 0L) stringResource(R.string.auto_backup_never) else stringResource(R.string.auto_backup_last, time(st.lastOk)), style = MaterialTheme.typography.bodySmall)
            if (st.withoutMeds) Text(stringResource(R.string.backup_without_meds), style = MaterialTheme.typography.bodySmall)
            if (foreign) Text(stringResource(R.string.auto_backup_foreign), style = MaterialTheme.typography.bodySmall)
            st.error?.let { Text(stringResource(R.string.auto_backup_failed, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            TextButton({ AutoBackup.start(ctx, force = true) }) { Text(stringResource(R.string.auto_backup_now)) }
        }
        if (failed) Text(stringResource(R.string.auto_backup_password_lost), color = MaterialTheme.colorScheme.error)
    }
    folder?.let { f -> PasswordDialog(repeat = true, onDismiss = { folder = null; FolderAccess.releaseUnused(ctx) }) { pw ->
        folder = null; failed = runCatching { AutoBackup.enable(ctx, f, pw) }.isFailure
    } }
}

private fun time(millis: Long) = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(dateLocale()).format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Composable
private fun ImportDialog(o: FullBackup.Opened, busy: Boolean, onCancel: () -> Unit, onImport: (Boolean, Boolean, Int) -> Unit) {
    val ctx = LocalContext.current
    val l = o.loaded
    // Own parameters, packages and so on would be replaced as a whole: only on request
    var settings by remember(o) { mutableStateOf(OwnData.held(ctx).isEmpty()) }
    val replaced = remember(o) { OwnData.replaced(ctx, l.data.prefs) }
    var hc by remember { mutableStateOf(false) }
    // null while Health Connect is being checked
    var missing by remember(o) { mutableStateOf<Int?>(null) }
    LaunchedEffect(o) {
        val n = withContext(Dispatchers.IO) { BackupRestore.missingInHealthConnect(ctx.applicationContext, l.data) }
        hc = n > 0; missing = n
    }
    var hcDenied by remember { mutableStateOf(false) }
    var trusted by remember { mutableStateOf(!o.suspicious) }
    val scope = rememberCoroutineScope()
    val perm = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { g ->
        if (HealthWriter.WRITE in g) onImport(settings, true, 0) else hcDenied = true
    }
    val hcCount = l.data.hcLabs.size + l.data.hcMeds.size
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text(stringResource(R.string.backup_import_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!o.encrypted) Text(stringResource(R.string.backup_plain), color = MaterialTheme.colorScheme.error)
                if (o.suspicious) {
                    Text(stringResource(R.string.backup_plain_unexpected), color = MaterialTheme.colorScheme.error)
                    Option(trusted, stringResource(R.string.backup_plain_confirm)) { trusted = it }
                }
                Text(stringResource(R.string.backup_created, time(l.createdMillis)))
                Text(summary(ctx, l.data) + " " + stringResource(R.string.backup_summary_extra, o.therapies.count { !it.deleted }, o.documents.count { !it.deleted }))
                for (g in o.gaps) Text(when (g) {
                    "DOCUMENTS" -> stringResource(R.string.backup_gap_documents)
                    "MEDICATIONS" -> stringResource(R.string.backup_without_meds)
                    else -> BackupExport.Gap.entries.firstOrNull { it.name == g }?.let { gapText(it).text() } ?: g
                }, color = MaterialTheme.colorScheme.error)
                if (o.missing.isNotEmpty()) Text(stringResource(R.string.backup_missing_files, o.missing.joinToString { it.title.ifBlank { it.date.toString() } }), color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.backup_merge_note), style = MaterialTheme.typography.bodySmall)
                Option(settings, stringResource(R.string.backup_option_settings) + if (replaced.isEmpty()) "" else
                    "\n" + stringResource(R.string.backup_option_settings_own, replaced.map { stringResource(it.label) }.joinToString())) { settings = it }
                if (hcCount > 0) Option(hc, stringResource(R.string.backup_option_hc, hcCount)) { hc = it; hcDenied = false }
                missing?.let { n -> if (n > 0 && !hc) Text(stringResource(R.string.backup_left_out, n), color = MaterialTheme.colorScheme.error) }
                if (hcDenied) Text(stringResource(R.string.backup_hc_denied), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({
                val n = missing ?: 0
                if (!hc) onImport(settings, false, n) else scope.launch {
                    val w = HealthWriter(ctx)
                    when {
                        !w.available() -> hcDenied = true
                        w.hasPermission() -> w.missingReads(l.data.hcLabs.isNotEmpty(), l.data.hcMeds.isNotEmpty()).let { if (it.isEmpty()) onImport(settings, true, 0) else perm.launch(it + HealthWriter.WRITE) }
                        // Reading in the same question, otherwise Android would ask a second time right after
                        else -> perm.launch(setOfNotNull(HealthWriter.WRITE, HealthRepo.LAB.takeIf { l.data.hcLabs.isNotEmpty() }, HealthRepo.MEDS.takeIf { l.data.hcMeds.isNotEmpty() }))
                    }
                }
            }, enabled = !busy && trusted && missing != null) { Text(stringResource(if (busy) R.string.backup_busy else R.string.backup_import)) }
        },
        dismissButton = { TextButton(onCancel, enabled = !busy) { Text(stringResource(R.string.backup_cancel)) } },
    )
}

@Composable
private fun Option(checked: Boolean, label: String, onChange: (Boolean) -> Unit) = CheckRow(checked, label, onChange = onChange)

private fun summary(ctx: Context, d: Backup.Data): String = ctx.getString(R.string.backup_summary,
    d.stools.count { !it.deleted }, d.symptoms.count { !it.deleted }, d.flares.count { !it.deleted }, d.hrv.size, d.reports.size, d.hcLabs.size, d.hcMeds.size)

private fun restart(ctx: Context) {
    BackupJob.language?.let { AppLanguagePref.apply(ctx, it) }
    val component = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.component ?: return
    ctx.startActivity(Intent.makeRestartActivityTask(component))
    Runtime.getRuntime().exit(0)
}
