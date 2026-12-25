package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class ExtraListsTest {
    private data class Note(override val id: String, val text: String, override val modified: Long, override val deleted: Boolean = false) : Stamped {
        override fun emptied() = Note(id, "", modified, true)
    }
    private val list = ExtraList("notes.json", 0, { Note(it.getString("id"), it.getString("t"), it.getLong("m"), it.optBoolean("d")) },
        { org.json.JSONObject().put("id", it.id).put("t", it.text).put("m", it.modified).put("d", it.deleted) }, { 0L },
        { e, m, d -> e.copy(modified = m, deleted = d) }, { _, e -> e.text to "" })

    @Test fun listsTravelInTheBackupAndUnknownOnesAreIgnored() {
        val notes = listOf(Note("a", "one", 1), Note("b", "", 2, true)); val out = ByteArrayOutputStream()
        BackupArchive.write(out, Backup.encode(Backup.Data(), "app", 1), "[]", "[]", emptyList(), lists = mapOf(list.file to list.toBackup(notes), "future.json" to "{"))
        val c = BackupArchive.read(out.toByteArray().inputStream())
        assertEquals(listOf(notes), ExtraLists.parse(c.lists, listOf(list)).map { it.entries })
        // Backups from before the list existed
        assertEquals(0, ExtraLists.parse(emptyMap(), listOf(list)).size)
    }

    @Test fun damagedListIsNoticedBeforeAnythingChanges() {
        assertEquals(Backup.Reason.DAMAGED, assertThrows(Backup.BackupException::class.java) { list.fromBackup("[{\"id\":1}]") }.reason)
    }

    @Test fun fileNamesAreUnique() = assertEquals(ExtraLists.all.size, ExtraLists.all.map { it.file }.toSet().size)
}
