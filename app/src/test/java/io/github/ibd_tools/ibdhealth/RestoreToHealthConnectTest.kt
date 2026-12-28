package io.github.ibd_tools.ibdhealth

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Restoring to Health Connect without the right to read; all entries are invented. */
class RestoreToHealthConnectTest {
    private fun json(id: String) = "{\"id\":\"$id\"}"
    private class Store(val labs: Boolean = true, val meds: Boolean = true, val present: List<String> = emptyList()) : HcStore {
        val written = ArrayList<String>(); var medsRead = false; var medsReadAfterWriting = false
        override suspend fun upsertWithIds(jsons: List<String>, allowOverwrite: Set<String>, compare: Boolean): HealthWriter.UpsertResult {
            if (compare && !labs) throw SecurityException("no labs")
            written += jsons; return HealthWriter.UpsertResult(jsons.size, emptyList(), jsons.map { HcRef(org.json.JSONObject(it).getString("id"), "src") })
        }
        override suspend fun readOwnMedications(): List<String> { medsRead = true; medsReadAfterWriting = written.isNotEmpty(); if (!meds) throw SecurityException("no meds"); return present }
    }
    private fun run(s: Store, labs: List<String>, meds: List<String>) = runBlocking { BackupRestore.toHealthConnect(s, labs, meds) }

    @Test fun withoutTheMedicationPermissionTheLabValuesStillCount() {
        val s = Store(meds = false); val r = run(s, listOf(json("a"), json("b")), listOf(json("m")))
        assertEquals(2, r.written); assertEquals(listOf("a", "b"), r.refs.map { it.resourceId }); assertEquals(1, r.problems.size)
        assertEquals(listOf(json("a"), json("b")), s.written)   // without knowing what is there no medication is overwritten
    }

    @Test fun withoutTheLabPermissionTheMedicationsAreRestored() {
        val s = Store(labs = false, present = listOf(json("m"))); val r = run(s, listOf(json("a")), listOf(json("m"), json("n")))
        assertEquals(listOf(json("n")), s.written); assertEquals(1, r.written); assertEquals(1, r.problems.size)
    }

    @Test fun medicationsAreOnlyReadIfThereAreAnyAndBeforeWriting() {
        val s = Store(meds = false); assertEquals(0, run(s, listOf(json("a")), emptyList()).problems.size); assertFalse(s.medsRead)
        val t = Store(); assertEquals(2, run(t, listOf(json("a")), listOf(json("m"))).written); assertFalse(t.medsReadAfterWriting)
    }
}
