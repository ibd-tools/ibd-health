package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PackageStoreTest {
    private class FakeStore : PrefsStore {
        val m = mutableMapOf<String, String>()
        override fun getString(key: String) = m[key]
        override fun putString(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    private val defaults = listOf(
        Preset("a", "Alpha", listOf("X1", "X2")),
        Preset("b", "Beta", listOf("@a", "X3")),
    )

    private fun core(s: FakeStore = FakeStore()) = PackageCore(s, defaults)

    private fun series(name: String, cat: String = "Kat") = LabSeries(
        name, name, null, "u", listOf(cat),
        listOf(LabPoint(LocalDate.of(2030, 1, 1), 1.0, null, "1", null, null, null)),
    )

    @Test fun defaultsUnchanged() {
        val c = core()
        assertEquals(defaults, c.packages())
        assertFalse(c.isModified("a")); assertFalse(c.isCustom("a"))
    }

    @Test fun overrideAndReset() {
        val s = FakeStore()
        core(s).save(Preset("a", "Alpha neu", listOf("X2", "X1", "X1")))
        val c = core(s)   // fresh from the store
        assertEquals(Preset("a", "Alpha neu", listOf("X2", "X1")), c.get("a"))
        assertTrue(c.isModified("a"))
        assertEquals(listOf("a", "b"), c.packages().map { it.id })
        c.resetToDefault("a")
        assertEquals(defaults[0], c.get("a"))
        assertFalse(c.isModified("a"))
    }

    @Test fun savingUnchangedDefaultRemovesOverride() {
        val c = core()
        c.save(Preset("a", "Alpha neu", listOf("X1")))
        c.save(defaults[0])
        assertFalse(c.isModified("a"))
    }

    @Test fun customPackages() {
        val s = FakeStore()
        val c = core(s)
        val id = c.newId("Mein Paket")
        assertEquals("mein_paket", id)
        c.save(Preset(id, "Mein Paket", listOf("Q", "@b")))
        assertEquals("mein_paket_2", c.newId("Mein Paket"))
        val again = core(s)
        assertEquals(listOf("a", "b", id), again.packages().map { it.id })   // custom ones at the end
        assertTrue(again.isCustom(id)); assertFalse(again.isModified(id))
        again.delete(id)
        assertNull(again.get(id))
        assertFalse(again.isCustom(id))
        assertNull(s.m[PackageCore.K_PACKAGES])
    }

    @Test fun deleteDefaultAndRestore() {
        val c = core()
        c.delete("a")
        assertEquals(listOf("b"), c.packages().map { it.id })
        assertEquals(listOf("a"), c.deletedDefaults().map { it.id })
        assertTrue(c.isModified("a"))
        assertNotNull(c.newId("Alpha").takeIf { it != "a" })   // deleted ID stays taken
        c.resetToDefault("a")
        assertEquals(listOf("a", "b"), c.packages().map { it.id })
        c.delete("b"); c.save(Preset("z", "Z", listOf("Q")))
        c.resetAll()
        assertEquals(defaults, c.packages())
    }

    @Test fun corruptJsonFallsBackToDefaults() {
        val s = FakeStore(); s.m[PackageCore.K_PACKAGES] = "{kaputt"
        assertEquals(defaults, core(s).packages())
    }

    @Test fun resolveUsesMergedPackages() {
        val all = listOf(series("X1"), series("X2"), series("X3"), series("Q"))
        val c = core()
        c.save(Preset("a", "Alpha", listOf("Q")))
        val merged = c.packages()
        val b = merged.first { it.id == "b" }
        assertEquals(listOf("Q", "X3"), Presets.resolve(b, all, merged).map { it.name })
        // without package list: default references
        assertEquals(listOf("X1", "X2", "X3"), Presets.resolve(defaults[1], all, defaults).map { it.name })
    }

    @Test fun unresolvableEntryNotes() {
        val vis = listOf(series("X1"))
        val raw = vis + series("Hidden")
        val pk = defaults
        assertNull(entryNote("X1", vis, raw, pk))
        assertEquals(R.string.package_editor_hidden, entryNote("Hidden", vis, raw, pk))
        assertEquals(R.string.package_editor_not_in_data, entryNote("Nope", vis, raw, pk))
        assertNull(entryNote("@a", vis, raw, pk))
        assertNull(entryNote("@kat", vis, raw, pk))
        assertEquals(R.string.package_editor_ref_not_found, entryNote("@zzz", vis, raw, pk))
    }
}
