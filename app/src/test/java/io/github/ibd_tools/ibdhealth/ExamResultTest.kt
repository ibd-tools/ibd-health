package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ExamResultTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val good = ExamResult("remission", mapOf("ses_cd" to "2"))
    private fun doc(id: String, date: String, c: DocCategory, r: ExamResult = good) = DocEntry(id, d(date), c, "", "", emptyList(), 1, result = r)

    @Test fun resultSurvivesStorageAndOldReportsHaveNone() {
        val e = doc("a", "2030-01-05", DocCategory.ENDOSCOPY)
        assertEquals(e, DocEntry.fromJson(JSONObject(DocEntry.toJson(e).toString())))
        val plain = DocEntry.toJson(e.copy(result = ExamResult.NONE))
        assertFalse(plain.has("r")); assertTrue(DocEntry.fromJson(plain).result.blank)
        assertTrue(e.emptied().result.blank)
    }

    @Test fun unknownTokensOfANewerVersionAreKept() {
        val r = ExamResult("neu", mapOf("neuer_score" to "7"))
        assertEquals(r, ExamResult.fromJson(ExamResult.toJson(r)))
        assertEquals(r, ExamResult.of(DocCategory.MRI, r.assessment, r.scores))
    }

    @Test fun valuesAreCheckedPerScore() {
        assertEquals("3.1", ExamScore.GEBOES.clean(" 3,1 ")); assertEquals("4", ExamScore.SES_CD.clean("4"))
        for (t in listOf("", "-1", "abc", "4 5", "1.234", "1234")) assertNull(t, ExamScore.SES_CD.clean(t))
        assertNull(ExamScore.SUS_CD.clean("6")); assertEquals("5", ExamScore.SUS_CD.clean("5"))
        assertEquals("i2a", ExamScore.RUTGEERTS.clean("I2a")); assertEquals("i3", ExamScore.RUTGEERTS.clean("3"))
        for (t in listOf("i5", "i3a", "2.5")) assertNull(t, ExamScore.RUTGEERTS.clean(t))
    }

    @Test fun onlyWhatFitsTheCategoryIsSaved() {
        assertEquals(ExamResult("aktiv", mapOf("ses_cd" to "9")), ExamResult.of(DocCategory.ENDOSCOPY, "aktiv", mapOf("ses_cd" to "9", "buss" to "4", "cdeis" to " ")))
        assertNull(ExamResult.of(DocCategory.ENDOSCOPY, null, mapOf("ses_cd" to "x")))
        assertEquals(ExamResult.NONE, ExamResult.of(DocCategory.DOCTOR, "aktiv", mapOf("ses_cd" to "x")))
        assertEquals(ExamResult("remission"), ExamResult.of(DocCategory.MRI, "remission", emptyMap()))   // a score is never required
    }

    @Test fun scoresFollowTheDisease() {
        val crohn = ExamScore.offered(DocCategory.ENDOSCOPY, IbdKind.CROHN); val uc = ExamScore.offered(DocCategory.ENDOSCOPY, IbdKind.UC)
        assertTrue(ExamScore.SES_CD in crohn && ExamScore.MAYO !in crohn); assertTrue(ExamScore.MAYO in uc && ExamScore.SES_CD !in uc)
        assertTrue(ExamScore.SES_CD in ExamScore.offered(DocCategory.ENDOSCOPY, IbdKind.UC, setOf("ses_cd")))
        for (k in listOf(null, IbdKind.UNCLEAR)) assertEquals(6, ExamScore.offered(DocCategory.ENDOSCOPY, k).size)
        assertTrue(ExamScore.offered(DocCategory.DOCTOR, null).isEmpty())
        assertTrue(ExamScore.entries.filter { it.target != null }.all { it.category == DocCategory.ENDOSCOPY })
        assertEquals(ExamScore.entries.size, ExamScore.entries.map { it.token }.distinct().size)
    }

    @Test fun summaryListsThePeriodAndTheLastOneBefore() {
        val l = listOf(doc("old", "2028-01-01", DocCategory.ENDOSCOPY), doc("before", "2029-01-01", DocCategory.ENDOSCOPY),
            doc("mri1", "2030-02-01", DocCategory.MRI), doc("mri2", "2030-03-01", DocCategory.MRI), doc("mri0", "2029-02-01", DocCategory.MRI),
            doc("none", "2030-04-01", DocCategory.ENDOSCOPY, ExamResult.NONE), doc("future", "2031-01-01", DocCategory.MRI),
            doc("gone", "2030-05-01", DocCategory.ULTRASOUND).copy(deleted = true))
        assertEquals(listOf("mri2", "mri1", "before"), ExamResult.inPeriod(l, d("2030-01-01"), d("2030-06-01")).map { it.id })
        assertEquals(listOf("before", "mri2"), ExamResult.latest(l, d("2030-06-01")).map { it.id })
        // Also without a result: that the examination was done is known
        assertEquals(listOf("none", "mri2"), ExamResult.lastDone(l, d("2030-06-01")).map { it.id })
    }
}
