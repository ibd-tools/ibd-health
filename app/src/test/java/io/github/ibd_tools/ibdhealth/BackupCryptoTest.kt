package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class BackupCryptoTest {
    private val pw = "Grüße-an-2 Äpfel"
    private fun enc(b: ByteArray, p: String = pw) = ByteArrayOutputStream().also { o -> BackupCrypto.encrypt(o, p, 1000).use { it.write(b) } }.toByteArray()
    private fun dec(b: ByteArray, p: String = pw) = BackupCrypto.decrypt(b.inputStream(), p).use { it.readBytes() }
    private fun data(n: Int) = ByteArray(n) { (it * 31 + it / 7).toByte() }
    private val header = 16 + 4 + 16 + 7
    private val chunk = (1 shl 20) + 16

    @Test fun roundTripAroundTheChunkSize() {
        for (n in listOf(0, 1, (1 shl 20) - 1, 1 shl 20, (1 shl 20) + 1, 2 shl 20)) assertArrayEquals("$n", data(n), dec(enc(data(n))))
    }

    @Test fun nothingReadableAndNeverTheSameFileTwice() {
        val plain = "Ferritin 55 ng/ml".repeat(50).toByteArray(); val a = enc(plain)
        assertTrue(BackupCrypto.isEncrypted(a)); assertFalse(BackupCrypto.isEncrypted(plain)); assertFalse(BackupCrypto.isEncrypted(ByteArray(3)))
        assertFalse(String(a, Charsets.ISO_8859_1).contains("Ferritin"))
        assertFalse(a.contentEquals(enc(plain)))
    }

    @Test fun composedAndDecomposedUmlautsAreTheSamePassword() =
        assertArrayEquals(data(9), dec(enc(data(9)), java.text.Normalizer.normalize(pw, java.text.Normalizer.Form.NFD)))

    @Test fun wrongPassword() { assertThrows(BackupCrypto.WrongPassword::class.java) { dec(enc(data(100)), pw + "x") } }

    @Test fun changedShortenedOrSwappedFilesAreRejected() {
        val e = enc(data((2 shl 20) + 500))   // three chunks
        fun damaged(b: ByteArray) { assertThrows(BackupCrypto.Damaged::class.java) { dec(b) } }
        damaged(e.copyOf().also { it[header + chunk + 5] = (it[header + chunk + 5] + 1).toByte() })
        damaged(e.copyOf(e.size - 1))
        damaged(e.copyOf(header + 2 * chunk))           // last chunk missing exactly at the border
        damaged(e + byteArrayOf(0))
        damaged(e.copyOf(header - 1))
        val swapped = e.copyOfRange(0, header) + e.copyOfRange(header + chunk, header + 2 * chunk) + e.copyOfRange(header, header + chunk) + e.copyOfRange(header + 2 * chunk, e.size)
        assertThrows(BackupCrypto.WrongPassword::class.java) { dec(swapped) }
        assertThrows(BackupCrypto.WrongPassword::class.java) { dec(e.copyOf().also { it[25] = (it[25] + 1).toByte() }) }   // salt
    }

    @Test fun absurdIterationCountIsRefusedInsteadOfHanging() {
        val e = enc(data(5)).also { it[16] = 0x7f }
        assertThrows(BackupCrypto.Damaged::class.java) { dec(e) }
    }

    @Test fun archiveKeepsCoreAndFilesAndIgnoresForeignPaths() {
        val core = Backup.encode(Backup.Data(mapping = "a;b"), "app", 5)
        val name = DocumentFiles.newName("pdf"); val file = data(3000)
        val out = ByteArrayOutputStream()
        BackupArchive.write(BackupCrypto.encrypt(out, pw, 1000), core, "[1]", "[2]",
            listOf(BackupArchive.FileEntry(name) { file.inputStream() }, BackupArchive.FileEntry("../../databases/x.db") { file.inputStream() }))
        val seen = HashMap<String, ByteArray>()
        val c = BackupArchive.read(BackupCrypto.decrypt(out.toByteArray().inputStream(), pw)) { n, i -> seen[n] = i.readBytes() }
        assertEquals("a;b", Backup.decode(c.core).data.mapping)
        assertEquals("[1]", c.therapies); assertEquals("[2]", c.documents)
        assertEquals(setOf(name), c.files); assertEquals(setOf(name), seen.keys); assertArrayEquals(file, seen[name])
    }

    @Test fun plainFilesOfOlderVersionsStillOpen() {
        val c = BackupArchive.read(Backup.encode(Backup.Data(mapping = "m"), "old", 5).inputStream())
        assertEquals("m", Backup.decode(c.core).data.mapping); assertEquals(null, c.documents)
        assertEquals(Backup.Reason.NOT_A_BACKUP, assertThrows(Backup.BackupException::class.java) { BackupArchive.read("hello".byteInputStream()) }.reason)
    }
}
