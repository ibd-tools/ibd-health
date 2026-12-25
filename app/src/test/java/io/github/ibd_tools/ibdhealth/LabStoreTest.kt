package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabStoreTest {
    private class FakeStore : PrefsStore {
        val m = mutableMapOf<String, String>()
        override fun getString(key: String) = m[key]
        override fun putString(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    @Test fun addNormalisesAndPersists() {
        val s = FakeStore()
        assertTrue(LabCore(s).add("  Labor Test ", listOf("Grüner-Lab", "ab", "X Y Z", "grüner-lab", "eins", "zwei", "drei", "vier")))
        val l = LabCore(s).learned()
        assertEquals(1, l.size)
        assertEquals("Labor Test", l[0].name)
        assertEquals(listOf("grünerlab", "xyz", "eins", "zwei", "drei"), l[0].keywords)
    }

    @Test fun emptyNameAndDuplicateRejected() {
        val c = LabCore(FakeStore())
        assertFalse(c.add("   ", listOf("abc")))
        assertTrue(c.add("Labor X (Dr. Y)", listOf("abc")))
        assertFalse(c.add("labor x", emptyList()))
        assertEquals(1, c.learned().size)
    }

    @Test fun removeAndCorruptJson() {
        val s = FakeStore()
        val c = LabCore(s)
        c.add("A Lab", listOf("aaa")); c.add("B Lab", listOf("bbb"))
        c.remove("a lab")
        assertEquals(listOf("B Lab"), c.learned().map { it.name })
        c.remove("B Lab")
        assertTrue(s.m.isEmpty())
        s.m[LabCore.K_LEARNED] = "{kaputt"
        assertTrue(LabCore(s).learned().isEmpty())
    }

    @Test fun mergeNamesDedupesLongestSorted() {
        val r = mergeLabNames(listOf("Labor Zwei", "Labor Eins"), listOf("Zeta Lab"),
            listOf("labor eins", "Labor Zwei (alt)", "Alpha"))
        assertEquals(listOf("Alpha", "Labor Eins", "Labor Zwei (alt)", "Zeta Lab"), r)
    }
}
