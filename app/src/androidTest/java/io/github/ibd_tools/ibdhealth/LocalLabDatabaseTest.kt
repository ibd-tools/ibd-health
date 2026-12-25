package io.github.ibd_tools.ibdhealth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalLabDatabaseTest {
    @Test fun reviewedRowsAreStoredIdempotentlyAndChangedContentKeepsEarlierReport() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(LocalLabDatabase.DATABASE_NAME)
        val matcher = ParamMatcher(emptyList(), emptyMap())
        val first = BefundRow(1, "CRP", "2.4", "", "< 5", "mg/l", labor = "Labor A")
        val database = LocalLabDatabase(context)
        try {
            val saved = database.saveReviewedImport(
                "Labor A", "05.03.2026", "befund.csv", listOf(first), matcher, emptyMap(),
            )
            assertTrue(saved is LocalLabDatabase.SaveResult.Stored)
            assertEquals(1, (saved as LocalLabDatabase.SaveResult.Stored).rowCount)

            val duplicate = database.saveReviewedImport(
                "Labor A", "05.03.2026", "befund_2.csv", listOf(first.copy()), matcher, emptyMap(),
            )
            assertTrue(duplicate is LocalLabDatabase.SaveResult.AlreadyStored)
            assertEquals(1, (duplicate as LocalLabDatabase.SaveResult.AlreadyStored).rowCount)

            val revised = database.saveReviewedImport(
                "Labor A", "05.03.2026", "befund_3.csv", listOf(first.copy(wert = "2.5")), matcher, emptyMap(),
            )
            assertTrue(revised is LocalLabDatabase.SaveResult.Stored)
            assertTrue((revised as LocalLabDatabase.SaveResult.Stored).retainedEarlierReport)

            database.readableDatabase.rawQuery(
                "SELECT reference_text FROM measurement ORDER BY id",
                null,
            ).use { cursor ->
                assertEquals(2, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals("< 5", cursor.getString(0))
            }
        } finally {
            database.close()
            context.deleteDatabase(LocalLabDatabase.DATABASE_NAME)
        }
    }
}
