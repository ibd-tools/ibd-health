package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Report photos and debug zips in the cache (cacheDir/fotos and cacheDir/debug). They show complete lab reports, so they must
 * not stay behind: used photos are deleted after saving, everything else after [MAX_AGE_MS] at the next app start.
 */
object CaptureCache {
    const val MAX_AGE_MS = 24 * 60 * 60_000L
    private val DIRS = listOf("fotos", "debug")

    /** Files in [dir] last changed more than [MAX_AGE_MS] before [now] (a photo being taken right now must survive a restart of the activity). */
    fun stale(dir: File, now: Long): List<File> = dir.listFiles().orEmpty().filter { it.isFile && now - it.lastModified() > MAX_AGE_MS }

    fun cleanOld(ctx: Context, now: Long = System.currentTimeMillis()) {
        for (d in DIRS) stale(File(ctx.cacheDir, d), now).forEach { it.delete() }
    }

    /** Name of the app's own photo behind [scheme]/[authority]/[path], or null for a file picked by the user (never deleted). */
    fun ownPhotoName(scheme: String?, authority: String?, path: String?, photoDir: String, packageName: String): String? {
        val p = path ?: return null
        val name = p.substringAfterLast('/')
        if (name.isEmpty() || name == "..") return null
        val own = when (scheme) {
            "file" -> p == "$photoDir/$name"
            "content" -> authority == "$packageName.fileprovider" && p == "/fotos/$name"
            else -> false
        }
        return name.takeIf { own }
    }

    /** Deletes the photos taken by the app among [uris]. */
    fun delete(ctx: Context, uris: Collection<Uri>) {
        val dir = File(ctx.cacheDir, "fotos")
        for (u in uris) ownPhotoName(u.scheme, u.authority, u.path, dir.path, ctx.packageName)?.let { File(dir, it).delete() }
    }
}
