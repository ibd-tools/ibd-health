package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Backup of the whole app as an encrypted file: [Backup] plus therapies and stored documents ([BackupArchive]), wrapped by [BackupCrypto]. */
object FullBackup {
    const val EXT = "ibdbackup"
    /** Stays free when restoring files, so that the app can go on saving. */
    private const val RESERVE = 100_000_000L
    class Exported(val data: Backup.Data, val gaps: Set<BackupExport.Gap>, val therapies: Int, val documents: Int, val missingFiles: Int, val extraError: Boolean,
                   /** No permission for medications: left out on purpose, not an error. */ val withoutMeds: Boolean = false) {
        val complete get() = gaps.isEmpty() && missingFiles == 0 && !extraError
    }
    class Opened(val loaded: Backup.Loaded, val therapies: List<TherapyEntry>, val documents: List<DocEntry>, internal val uri: Uri, internal val password: String?,
                 val gaps: List<String> = emptyList(), /** Listed documents whose files are not in the backup. */ val missing: List<DocEntry> = emptyList(),
                 internal val sizes: Map<String, Long> = emptyMap(), /** See [unexpectedlyPlain]. */ val suspicious: Boolean = false,
                 internal val lists: List<ExtraList<*>.Incoming> = emptyList()) {
        val encrypted get() = password != null
    }

    /** Files with this extension are always written encrypted: a plain one was replaced or changed by someone. An unknown name counts as such. */
    fun unexpectedlyPlain(name: String?, encrypted: Boolean) = !encrypted && (name == null || name.endsWith(".$EXT", ignoreCase = true))

    private fun <T> list(l: List<T>, f: (T) -> JSONObject) = JSONArray().also { a -> l.forEach { a.put(f(it)) } }.toString()
    private fun <T> parse(s: String?, f: (JSONObject) -> T): List<T> = if (s == null) emptyList() else try {
        JSONArray(s).let { a -> (0 until a.length()).map { f(a.getJSONObject(it)) } }
    } catch (e: Exception) { throw Backup.BackupException(Backup.Reason.DAMAGED, e.message.orEmpty()) }

    /** Writes the encrypted file, then reads all of it back, so that “saved” means “can be opened again with this password”. */
    suspend fun export(ctx: Context, uri: Uri, password: String): Exported {
        val app = ctx.applicationContext
        AppLanguagePref.remember(app)
        val r = BackupExport.collect(app, MappingExtra.text(app))
        val th = TherapyRepo.core(app); val docs = DocRepo.core(app)
        val therapies = th.all(); val documents = docs.all()
        val extraError = th.loadError != null || docs.loadError != null || ExtraLists.all.any { it.core(app).loadError != null }
        val files = DocumentFiles.wanted(documents, System.currentTimeMillis()).map { File(DocumentFiles.dir(app), it) }.filter { it.isFile && it.length() <= BackupArchive.MAX_FILE }
        val stored = files.mapTo(HashSet()) { it.name }; val missing = documents.filter { !it.deleted }.flatMap { it.files }.distinct().count { it !in stored }
        val withoutMeds = runCatching { HealthRepo.MEDS !in HealthRepo(app).granted() }.getOrDefault(false)
        val gaps = r.gaps.map { it.name } + listOfNotNull("DOCUMENTS".takeIf { extraError || missing > 0 }, "MEDICATIONS".takeIf { withoutMeds })
        val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("openOutputStream")
        out.use {
            BackupArchive.write(BackupCrypto.encrypt(it, password), Backup.encode(r.data, app.packageName, System.currentTimeMillis()),
                list(therapies, TherapyEntry::toJson), list(documents, DocEntry::toJson), files.map { f -> BackupArchive.FileEntry(f.name) { f.inputStream() } }, gaps,
                ExtraLists.all.associate { it.file to ExtraLists.json(it, app) })
        }
        val sizes = HashMap<String, Long>()
        val back = stream(app, uri, password).use { s -> BackupArchive.read(s, known = ExtraLists.names) { n, i -> sizes[n] = i.copyTo(java.io.OutputStream.nullOutputStream()) } }
        Backup.decode(back.core); ExtraLists.parse(back.lists)
        if (files.any { sizes[it.name] != it.length() }) throw IOException("read-back differs")
        return Exported(r.data, r.gaps, therapies.count { !it.deleted }, documents.count { !it.deleted }, missing, extraError, withoutMeds)
    }

    private fun raw(ctx: Context, uri: Uri) = ctx.contentResolver.openInputStream(uri) ?: throw IOException("openInputStream")
    private fun stream(ctx: Context, uri: Uri, password: String?) = raw(ctx, uri).buffered().let { if (password == null) it else BackupCrypto.decrypt(it, password) }

    fun isEncrypted(ctx: Context, uri: Uri): Boolean = raw(ctx, uri).use { s -> BackupCrypto.isEncrypted(s.readNBytes(BackupCrypto.MAGIC.size)) }

    /** Reads and checks everything without changing anything. [password] null for unencrypted files (older app versions). */
    fun open(ctx: Context, uri: Uri, password: String?): Opened {
        val c = try { stream(ctx, uri, password).use { BackupArchive.read(it, known = ExtraLists.names) } }
            catch (e: BackupCrypto.Damaged) { throw Backup.BackupException(Backup.Reason.DAMAGED, e.message.orEmpty()) }
            catch (e: java.util.zip.ZipException) { throw Backup.BackupException(Backup.Reason.DAMAGED, e.message.orEmpty()) }
        val documents = parse(c.documents, DocEntry::fromJson)
        return Opened(Backup.decode(c.core), parse(c.therapies, TherapyEntry::fromJson), documents, uri, password,
            c.gaps, documents.filter { d -> !d.deleted && d.files.any { it !in c.files } },
            c.sizes, unexpectedlyPlain(runCatching { DocumentFile.fromSingleUri(ctx, uri)?.name }.getOrNull(), password != null), ExtraLists.parse(c.lists))
    }

    suspend fun restore(ctx: Context, o: Opened, settings: Boolean, healthConnect: Boolean): BackupRestore.Result {
        val app = ctx.applicationContext
        val r = BackupRestore.restore(app, o.loaded.data, o.loaded.createdMillis, settings, healthConnect)
        val problems = r.problems.toMutableList()
        val heldTherapies = deletedHere(TherapyRepo.core(app).all(), o.therapies); val heldDocs = deletedHere(DocRepo.core(app).all(), o.documents)
        val heldLists = o.lists.map { it.held(app) }.filter { it.entries.isNotEmpty() }
        fun step(name: Int, block: () -> Unit) {
            try { block() } catch (e: Exception) { problems += UiText(R.string.backup_step_failed, UiText(name), e.message ?: e.javaClass.simpleName) }
        }
        step(R.string.therapy_title) { TherapyRepo.core(app).run { merge(o.therapies); lastError?.let { problems += it } }; TherapyRepo.refresh(app) }
        step(R.string.doc_title) {
            // Files first: the list must never point to a file that is not there yet
            val dir = DocumentFiles.dir(app).apply { mkdirs() }
            val wanted = DocumentFiles.wanted(o.documents, System.currentTimeMillis())
            val need = BackupArchive.bytesToWrite(o.sizes, wanted) { File(dir, it).exists() }
            if (need > 0 && need + RESERVE > dir.usableSpace) throw IOException(app.getString(R.string.backup_no_space, (need + RESERVE) / 1_000_000))
            if (wanted.isNotEmpty()) stream(app, o.uri, o.password).use { s ->
                BackupArchive.read(s, known = ExtraLists.names) { n, i ->
                    val f = File(dir, n)
                    if (n in wanted && !f.exists()) { val tmp = File(dir, "$n.tmp"); try { tmp.outputStream().use { i.copyTo(it) }; if (!tmp.renameTo(f)) throw IOException(n) } finally { tmp.delete() } }
                }
            }
            DocRepo.core(app).run { merge(o.documents); lastError?.let { problems += it } }; DocRepo.refresh(app)
        }
        for (l in o.lists) step(l.title) { l.merge(app)?.let { problems += it } }
        Reminders.changed(app)   // the settings of the daily check-in may have changed
        return BackupRestore.Result(r.reports, r.hcWritten, problems, r.held.with(heldTherapies, heldDocs, heldLists))
    }
}

/** Keeps the password for the automatic backup, encrypted with a key that never leaves the Android keystore. */
private object PasswordVault {
    private const val ALIAS = "auto_backup"
    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    fun seal(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }
    fun open(s: String): String? = try {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(false)!!, GCMParameterSpec(128, b, 0, 12)) }
        String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    } catch (e: Exception) { null }
}

/** One job at a time. An ordinary request is dropped while one runs; a forced one waits for it, several waiting ones count as one. */
class RunQueue {
    private val mutex = Mutex()
    private val waiting = AtomicBoolean()
    suspend fun run(force: Boolean, job: suspend () -> Unit) {
        if (force) {
            if (!waiting.compareAndSet(false, true)) return
            try { mutex.lock() } finally { waiting.set(false) }
        } else if (!mutex.tryLock()) return
        try { job() } finally { mutex.unlock() }
    }
}

/** Gives back lasting folder permissions that neither the sync folder nor the automatic backup uses any more. */
object FolderAccess {
    fun unused(granted: Collection<String>, inUse: Collection<String?>): List<String> = granted.filter { it !in inUse }

    fun releaseUnused(ctx: Context) {
        val r = ctx.contentResolver
        val held = r.persistedUriPermissions.filter { DocumentsContract.isTreeUri(it.uri) }.associateBy { it.uri.toString() }
        val inUse = listOf(CsvMirror.treeUri(ctx)?.toString(), AutoBackup.folder(ctx))
        for (u in unused(held.keys, inUse)) runCatching {
            val p = held.getValue(u)
            r.releasePersistableUriPermission(p.uri, (if (p.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or (if (p.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
        }
    }
}

/**
 * Optional automatic backup into a chosen folder. Runs when the app is opened and the interval has passed: Health Connect
 * may only be read while the app is in front, so a background job would write incomplete files.
 */
object AutoBackup {
    const val KEEP = 5
    val INTERVALS = listOf(1, 7, 30)
    /** Besides the newest [KEEP], the last one of each of this many months stays. */
    const val MONTHS = 6
    private const val PART = "-unvollstaendig"
    private const val KEEP_PART = 2
    private const val TMP = ".teil"
    private fun pattern(id: String) = Regex("ibd-health-auto-$id-(\\d{4}-\\d{2}-\\d{2})(?:_(\\d+))?($PART)?\\.${FullBackup.EXT}")
    private const val DAY_MS = 86_400_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = RunQueue()

    data class Status(val folder: String?, val days: Int, val lastOk: Long, val error: String?, val withoutMeds: Boolean = false)
    var status by mutableStateOf<Status?>(null); private set
    /** Error of a run in this process, not yet seen; said once per app start. The settings always show the last one. */
    var notice by mutableStateOf<String?>(null)
    private var told = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("auto_backup", Context.MODE_PRIVATE)
    internal fun folder(ctx: Context): String? = prefs(ctx).getString("folder", null)
    fun load(ctx: Context) {
        val p = prefs(ctx); val f = p.getString("folder", null)
        status = Status(if (p.contains("password")) f else null, p.getInt("days", 7), p.getLong("ok", 0), p.getString("error", null), p.getBoolean("without_meds", false))
    }
    fun enable(ctx: Context, folder: Uri, password: String) {
        prefs(ctx).edit().putString("folder", folder.toString()).putString("password", PasswordVault.seal(password)).putLong("ok", 0).putLong("tried", 0).remove("error").apply()
        load(ctx); FolderAccess.releaseUnused(ctx); start(ctx, force = true)
    }
    fun disable(ctx: Context) { prefs(ctx).edit().remove("folder").remove("password").remove("error").apply(); notice = null; load(ctx); FolderAccess.releaseUnused(ctx) }
    fun setDays(ctx: Context, d: Int) { prefs(ctx).edit().putInt("days", d).apply(); load(ctx); start(ctx) }

    fun due(lastOk: Long, days: Int, now: Long): Boolean = now < lastOk || now - lastOk >= days * DAY_MS - DAY_MS / 4
    /**
     * Automatic files of this installation [id] that may go: beyond the newest [KEEP] and the last of each of the newest [MONTHS]
     * months; incomplete ones are counted separately. [current] and files of other installations or with other names are never touched.
     */
    fun surplus(names: List<String>, id: String, current: String): List<String> {
        class F(val name: String, val day: String, val n: Int, val part: Boolean)
        val re = pattern(id)
        val (part, full) = names.mapNotNull { x -> re.matchEntire(x)?.groupValues?.let { F(x, it[1], it[2].toIntOrNull() ?: 1, it[3].isNotEmpty()) } }
            .sortedWith(compareByDescending<F> { it.day }.thenByDescending { it.n }).partition { it.part }
        val keep = (full.take(KEEP) + full.distinctBy { it.day.take(7) }.take(MONTHS) + part.take(KEEP_PART)).mapTo(HashSet()) { it.name } + current
        return (full + part).map { it.name }.filter { it !in keep }
    }

    fun start(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        scope.launch {
            queue.run(force) {
                val p = prefs(app)
                val folder = p.getString("folder", null) ?: return@run; val sealed = p.getString("password", null) ?: return@run
                if (!force && !due(maxOf(p.getLong("ok", 0), p.getLong("tried", 0)), p.getInt("days", 7), System.currentTimeMillis())) return@run
                val error = try { run(app, Uri.parse(folder), PasswordVault.open(sealed) ?: throw IOException(app.getString(R.string.auto_backup_password_lost))) }
                    catch (e: Exception) { e.message ?: e.javaClass.simpleName }
                // Folder or password changed or switched off meanwhile: this result says nothing about the new setting
                if (p.getString("folder", null) != folder || p.getString("password", null) != sealed) return@run
                val ed = p.edit()
                if (error == null) ed.putLong("ok", System.currentTimeMillis()).remove("error") else ed.putString("error", error)
                ed.apply(); load(app)
                if (error == null) notice = null else if (!told) { told = true; notice = error }
            }
        }
    }

    /**
     * null = complete backup written. Written under a preliminary name and renamed after checking, so that an interrupted one is
     * never mistaken for a backup and never displaces one.
     */
    private suspend fun run(ctx: Context, folder: Uri, password: String): String? {
        val dir = DocumentFile.fromTreeUri(ctx, folder)?.takeIf { it.canWrite() } ?: throw IOException(ctx.getString(R.string.auto_backup_folder_lost))
        val p = prefs(ctx)
        val id = p.getString("id", null) ?: "%06x".format(java.security.SecureRandom().nextInt(0x1000000)).also { p.edit().putString("id", it).commit() }
        val own = "ibd-health-auto-$id-"
        for (x in dir.listFiles()) x.name?.let { if (it.startsWith(own) && it.endsWith(TMP)) x.delete() }
        val tmp = dir.createFile("application/octet-stream", "$own${LocalDate.now()}$TMP") ?: throw IOException(ctx.getString(R.string.auto_backup_folder_lost))
        val r = try { FullBackup.export(ctx, tmp.uri, password) } catch (e: Throwable) { tmp.delete(); throw e }
        val names = dir.listFiles().mapNotNull { it.name }.toSet()
        val end = (if (r.complete) "" else PART) + "." + FullBackup.EXT
        var n = "$own${LocalDate.now()}$end"; var k = 2
        while (n in names) n = "$own${LocalDate.now()}_${k++}$end"
        if (!(try { tmp.renameTo(n) } catch (e: Exception) { false })) {
            // Not every provider can rename: copy the checked file
            val f = dir.createFile("application/octet-stream", n) ?: throw IOException(ctx.getString(R.string.auto_backup_folder_lost))
            try {
                val size = ctx.contentResolver.openInputStream(tmp.uri)!!.use { i -> ctx.contentResolver.openOutputStream(f.uri, "wt")!!.use { i.copyTo(it) } }
                if (ctx.contentResolver.openInputStream(f.uri)!!.use { it.copyTo(java.io.OutputStream.nullOutputStream()) } != size) throw IOException("read-back differs")
            } catch (e: Exception) { f.delete(); throw e } finally { tmp.delete() }
        }
        p.edit().putLong("tried", System.currentTimeMillis()).putBoolean("without_meds", r.withoutMeds).commit()
        val old = surplus(dir.listFiles().mapNotNull { it.name }, id, n).toSet()
        for (x in dir.listFiles()) if (x.name in old) x.delete()
        return if (r.complete) null else ctx.getString(R.string.auto_backup_incomplete)
    }

    /** Other backups in the folder, e.g. of the previous phone: worth importing first. */
    fun foreignFiles(ctx: Context, folder: Uri): Boolean = runCatching {
        val id = prefs(ctx).getString("id", null)
        DocumentFile.fromTreeUri(ctx, folder)?.listFiles().orEmpty().any { f -> f.name?.let { it.endsWith("." + FullBackup.EXT) && (id == null || !it.startsWith("ibd-health-auto-$id-")) } == true }
    }.getOrDefault(false)
}
