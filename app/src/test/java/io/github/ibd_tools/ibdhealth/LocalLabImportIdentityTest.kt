package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LocalLabImportIdentityTest {
    private val row = BefundRow(
        seite = 1,
        name = "CRP",
        wert = "2.4",
        flag = "",
        referenz = "< 5",
        einheit = "mg/l",
        labor = "Labor A",
    )

    @Test fun identicalReviewedReportHasStableFingerprintIndependentOfCsvFilename() {
        val first = LocalLabImportIdentity.fingerprint("Labor A", "05.03.2026", listOf(row))
        val retry = LocalLabImportIdentity.fingerprint("Labor A", "05.03.2026", listOf(row.copy()))

        assertEquals(first, retry)
    }

    @Test fun contentLaboratoryAndDateChangesProduceDifferentFingerprints() {
        val fingerprint = LocalLabImportIdentity.fingerprint("Labor A", "05.03.2026", listOf(row))

        assertNotEquals(fingerprint, LocalLabImportIdentity.fingerprint("Labor A", "05.03.2026", listOf(row.copy(wert = "2.5"))))
        assertNotEquals(fingerprint, LocalLabImportIdentity.fingerprint("Labor B", "05.03.2026", listOf(row)))
        assertNotEquals(fingerprint, LocalLabImportIdentity.fingerprint("Labor A", "23.04.2024", listOf(row)))
    }

    @Test fun sourcePageAndRowOrderDoNotChangeReviewedReportIdentity() {
        val first = LocalLabImportIdentity.fingerprint(
            "Labor A",
            "05.03.2026",
            listOf(row, row.copy(name = "Hämoglobin", wert = "13.2", seite = 1, quelle = 0)),
        )
        val reimport = LocalLabImportIdentity.fingerprint(
            "Labor A",
            "05.03.2026",
            listOf(
                row.copy(seite = 4, quelle = 2, kopfGeerbt = true, gelesen = "2,4"),
                row.copy(name = "Hämoglobin", wert = "13.2", seite = 3, quelle = 2),
            ).reversed(),
        )

        assertEquals(first, reimport)
    }

    @Test fun validatesAndNormalizesCollectionDate() {
        assertEquals("2026-03-05", LocalLabImportIdentity.dateIso("05.03.2026"))
    }

    @Test fun reportIdentityMatchesPythonUtf16CodeUnitOrdering() {
        val rows = listOf(
            row.copy(name = "🧪", wert = "1", referenz = "", einheit = "", ziel = ""),
            row.copy(name = "\uffffx", wert = "1", referenz = "", einheit = "", ziel = ""),
        )

        assertEquals(
            "221cbcc84cab045317d86cdb0b2e91f3e7040d331ebfa538e4558e50ce136b36",
            LocalLabImportIdentity.fingerprint("Labor A", "05.03.2026", rows),
        )
    }
}
