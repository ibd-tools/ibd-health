package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ExamHistoryTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun doc(id: String, date: String, vararg scores: Pair<String, String>, c: DocCategory = DocCategory.ENDOSCOPY, m: Long = 1) =
        DocEntry(id, d(date), c, "", "", emptyList(), m, text = "t", result = ExamResult(scores = mapOf(*scores)))
    private val ses4 = ExamText.Suggestion(ExamScore.SES_CD, "4", "SES-CD 4")

    @Test fun oneKindNewestFirst() {
        val l = listOf(doc("a", "2028-01-01"), doc("b", "2030-01-01"), doc("c", "2030-01-01", m = 2), doc("x", "2031-01-01", c = DocCategory.MRI), doc("gone", "2032-01-01").copy(deleted = true))
        assertEquals(listOf("c", "b", "a"), ExamHistory.of(l, DocCategory.ENDOSCOPY).map { it.id })
    }

    @Test fun chartOnlyForOneScoreWithTwoValues() {
        val l = listOf(doc("a", "2030-01-01", "ses_cd" to "4", "rutgeerts" to "i2a", "geboes" to "3.1"), doc("b", "2028-01-01", "ses_cd" to "12", "cdeis" to "8.5", "rutgeerts" to "i3"),
            doc("c", "2029-01-01", "uceis" to "3", "neuer_score" to "7", "rutgeerts" to "3"))
        assertEquals(listOf(ExamScore.SES_CD), ExamHistory.charted(l))
        assertEquals(listOf(d("2028-01-01") to 12.0, d("2030-01-01") to 4.0), ExamHistory.points(l, ExamScore.SES_CD))
        assertTrue(ExamHistory.charted(l.take(1)).isEmpty())
        assertTrue(ExamHistory.charted(listOf(doc("a", "2030-01-01", "ses_cd" to "4"), doc("b", "2030-01-01", "ses_cd" to "6"))).isEmpty())   // one day is no course
        val h = listOf("2028-01-01", "2029-01-01").map { doc(it, it, "geboes" to "3.1", "nancy" to "1", c = DocCategory.HISTOLOGY) }
        assertEquals(listOf(ExamScore.NANCY), ExamHistory.charted(h))
    }

    @Test fun acceptNeverOverwritesAndCanBeUndone() {
        val e = doc("a", "2030-01-01"); val yes = ExamHistory.accept(e, ses4)
        assertEquals(mapOf("ses_cd" to "4"), yes.result.scores); assertNull(yes.result.assessment); assertEquals(e, ExamHistory.undoAccept(yes, ses4))
        val own = doc("a", "2030-01-01", "ses_cd" to "6")
        assertEquals(own, ExamHistory.accept(own, ses4)); assertEquals(own, ExamHistory.undoAccept(own, ses4))
        val mri = doc("a", "2030-01-01", c = DocCategory.MRI); assertEquals(mri, ExamHistory.accept(mri, ses4))
    }

    @Test fun rejectedAndEnteredOnesDoNotComeBack() {
        val e = ExamHistory.reject(doc("a", "2030-01-01"), ses4)
        assertTrue(ExamHistory.open(listOf(ses4), e.result.scores, e.rejected).isEmpty())
        assertEquals(1, ExamHistory.open(listOf(ses4.copy(value = "6")), e.result.scores, e.rejected).size)   // another value is another suggestion
        assertEquals(1, ExamHistory.open(listOf(ses4), ExamHistory.undoReject(e, ses4).result.scores, emptySet()).size)
        assertTrue(ExamHistory.open(listOf(ses4), mapOf("ses_cd" to "9"), emptySet()).isEmpty())
        assertEquals(1, ExamHistory.open(listOf(ses4), mapOf("ses_cd" to ""), emptySet()).size)   // field opened, still empty
    }

    @Test fun rejectionIsStoredWithTheReport() {
        val e = ExamHistory.reject(doc("a", "2030-01-01", "cdeis" to "3"), ses4); val o = JSONObject(DocEntry.toJson(e).toString())
        assertEquals(e, DocEntry.fromJson(o)); assertTrue(e.emptied().rejected.isEmpty())
        o.remove("rx"); assertEquals(e.copy(rejected = emptySet()), DocEntry.fromJson(o))   // written by an older version
        assertFalse(DocEntry.toJson(doc("a", "2030-01-01")).has("rx"))   // unchanged for everybody else
    }
}
