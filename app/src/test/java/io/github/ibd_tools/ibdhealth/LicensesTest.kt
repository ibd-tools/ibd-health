package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class LicensesTest {
    private val root = listOf(File(".."), File(".")).first { File(it, "THIRD_PARTY_NOTICES.md").exists() }
    private val notices = File(root, "THIRD_PARTY_NOTICES.md").readText()

    @Test fun licensePageListsEveryPackagedFile() {
        val packaged = File(root, "LICENSES").list()!!.toSet() + "THIRD_PARTY_NOTICES.md"
        assertEquals(packaged, LICENSE_FILES.map { it.first }.toSet())
    }

    @Test fun noticesNameOnlyExistingLicenseFiles() {
        for (m in Regex("`([\\w.-]+\\.txt)`").findAll(notices)) {
            val name = m.groupValues[1]
            if (name == "latin_dict.txt") continue
            assertTrue(name, File(root, "LICENSES/$name").exists())
        }
    }

    @Test fun ocrModelsMatchDocumentedChecksums() {
        val files = File(root, "app/src/main/assets/paddle").listFiles()!!
        assertEquals(3, files.size)
        for (f in files) {
            val sha = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            assertTrue(f.name, "`${f.name}`" in notices && sha in notices)
        }
    }
}
