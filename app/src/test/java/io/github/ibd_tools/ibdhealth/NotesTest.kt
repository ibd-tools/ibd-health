package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NotesTest {
    private val day = LocalDate.of(2030, 1, 2)

    @Test fun profileKeepsOnlyFilledFieldsAndSurvivesTheBackup() {
        val p = Profile.of(mapOf(ProfileField.DIAGNOSIS to " invented ", ProfileField.EXTENT to "  "), day)
        assertEquals(mapOf(ProfileField.DIAGNOSIS to "invented"), p.values)
        assertEquals(listOf(p), Profile.list.fromBackup(Profile.list.toBackup(listOf(p))).entries)
        assertTrue(p.copy(deleted = true).emptied().isEmptied)
    }

    @Test fun missingFieldsReadAsNotRecorded() {
        val l = Profile.of(mapOf(ProfileField.ALLERGIES to "dust"), day).lines("not recorded") { it.key }
        assertEquals(ProfileField.entries.size, l.size)
        assertTrue("allergies: dust" in l); assertTrue("surgeries: not recorded" in l)
    }

    @Test fun missingJsonFieldsGetDefaults() {
        assertEquals(Profile(Profile.ID, emptyMap(), LocalDate.EPOCH, 5), Profile.fromJson(JSONObject("""{"id":"steckbrief","m":5}""")))
        assertEquals(Question("a", "", 0, false, 5), Question.fromJson(JSONObject("""{"id":"a","m":5}""")))
    }

    @Test fun openQuestionsInTheOrderTheyWereWritten() {
        val l = listOf(Question("b", "second", 2, false, 1), Question("a", "first", 1, false, 1), Question("c", "answered", 3, true, 1),
            Question("d", "gone", 0, false, 1, true))
        assertEquals(listOf("first", "second"), Question.open(l).map { it.text })
        assertEquals(listOf("answered"), Question.done(l).map { it.text })
        assertEquals(l, Question.list.fromBackup(Question.list.toBackup(l)).entries)
    }

    @Test fun bothListsAreRegistered() = assertTrue(ExtraLists.all.map { it.file }.containsAll(listOf("fragen.json", "steckbrief.json")))

    @Test fun newReportNeedsDateAndCategory() {
        assertEquals(R.string.doc_need_both, NewDoc.missing(null, null))
        assertEquals(R.string.doc_need_date, NewDoc.missing(null, DocCategory.MRI))
        assertEquals(R.string.doc_need_category, NewDoc.missing(day, null))
        assertNull(NewDoc.missing(day, DocCategory.MRI))
    }
}
