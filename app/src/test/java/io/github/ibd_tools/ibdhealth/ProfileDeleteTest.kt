package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ProfileDeleteTest {
    private class Mem : StoolIo {
        val m = HashMap<String, String>()
        override fun read(name: String) = m[name]
        override fun write(name: String, text: String) { m[name] = text }
    }
    @Test fun anEmptiedProfileCanBeRestoredAndReplaced() {
        val c = Profile.list.core(Mem()) { 1000 }; val day = LocalDate.of(2020, 1, 2)
        val p = Profile.of(mapOf(ProfileField.DIAGNOSIS to "Test"), day)
        c.put(p); assertTrue(c.delete(Profile.ID)); assertEquals(0, c.visible().size)
        assertTrue(c.undoDelete(Profile.ID)); assertEquals(p.values, c.visible().single().values)
        c.delete(Profile.ID); c.put(Profile.of(mapOf(ProfileField.EXTENT to "2001"), day)); assertEquals("2001", c.visible().single().values[ProfileField.EXTENT])
    }
}
