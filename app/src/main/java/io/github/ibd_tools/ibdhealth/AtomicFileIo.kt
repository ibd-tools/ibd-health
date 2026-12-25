package io.github.ibd_tools.ibdhealth

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * File access in the data folder (stool, symptoms, flares): writes to `<name>.tmp` and then renames, so that a
 * half-written target file never results. [read] throws on I/O errors (null = file missing), so that callers
 * can tell "missing" from "unreadable" and do not overwrite anything.
 */
class AtomicFileIo(private val dir: File) : StoolIo {
    override fun read(name: String): String? {
        val f = File(dir, name)
        return if (f.exists()) f.readText(Charsets.UTF_8) else null
    }

    override fun write(name: String, text: String) = writeText(File(dir, name), text)

    companion object {
        /** Write tmp (best-effort fsync), then atomically rename over the target file. The target is never deleted beforehand. */
        fun writeText(target: File, text: String) {
            target.absoluteFile.parentFile?.mkdirs()
            val tmp = File(target.absoluteFile.parentFile, target.name + ".tmp")
            try {
                FileOutputStream(tmp).use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                    try { out.fd.sync() } catch (e: Exception) { /* best effort */ }
                }
                try {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (e: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
        }
    }
}
