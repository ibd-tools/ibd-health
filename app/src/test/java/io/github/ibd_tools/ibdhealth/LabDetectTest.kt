package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LabDetectTest {
    private fun w(vararg t: String) = t.mapIndexed { i, s -> OcrWord(s, i * 10f, 0f, i * 10f + 8f, 5f) }

    @Test fun builtinUnchanged() {
        assertEquals("synlab", LabDetect.detect(w("SYNLAB", "MVZ", "Musterstadt")))
        assertEquals("", LabDetect.detect(w("Nichts", "Bekanntes")))
        assertTrue(LabDetect.BUILTIN_NAMES.contains("LADR"))
        assertEquals(LabDetect.BUILTIN_NAMES.distinct(), LabDetect.BUILTIN_NAMES)
    }

    @Test fun learnedMatchesWhenAllKeywords() {
        val l = listOf(LearnedLab("Praxis Muster", listOf("musterstadt", "labormed")))
        assertEquals("Praxis Muster", LabDetect.detect(w("LaborMed", "Musterstadt", "Befund"), l))
        assertEquals("", LabDetect.detect(w("LaborMed", "Befund"), l))
        assertEquals("", LabDetect.detect(w("LaborMed", "Musterstadt")))
    }

    @Test fun builtinWinsTies() {
        val l = listOf(LearnedLab("Eigenes Labor", listOf("synlab")))
        assertEquals("synlab", LabDetect.detect(w("synlab"), l))
    }

    @Test fun emptyKeywordsNeverMatch() {
        assertEquals("", LabDetect.detect(w("irgendwas"), listOf(LearnedLab("Leer", emptyList()))))
    }
}
