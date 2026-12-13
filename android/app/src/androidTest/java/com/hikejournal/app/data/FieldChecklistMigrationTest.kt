package com.hikejournal.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FieldChecklistMigrationTest {
    @Test
    fun localListsStaySeparateUntilExplicitAdoptionAndVerifiedCompletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("hikejournal_field_checklists", 0)
        preferences.edit().clear().commit()
        val storage = FieldChecklistPreferences(context)
        val local = listOf(
            FieldChecklist(
                id = "legacy-list",
                title = "Unassigned orchids",
                kind = FieldChecklistKind.Species,
                entries = listOf(FieldChecklistEntry("inat:42", "Orchid", taxonId = 42)),
            ),
        )
        storage.save("local", local)

        assertEquals(local.single().id, storage.loadUnassignedLocal().single().id)
        assertFalse(storage.migrationComplete("account-a"))

        val adopted = local.map { list -> list.copy(entries = list.entries.map { it.copy(id = "entry-1") }) }
        storage.beginLocalAdoption("account-a", adopted)
        assertEquals(adopted, storage.pendingLocalAdoption("account-a"))
        assertEquals(local.single().id, storage.load("local").single().id)

        storage.finishLocalAdoption("account-a")
        assertTrue(storage.loadUnassignedLocal().isEmpty())
        assertEquals(local.single().id, storage.load("local").single().id)

        preferences.edit().clear().commit()
    }

    @Test
    fun repeatedInitialImportKeepsTheSameOperationIDs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("hikejournal_field_checklists", 0)
        preferences.edit().clear().commit()
        val storage = FieldChecklistPreferences(context)
        val local = listOf(
            FieldChecklist(
                id = "stable-list",
                title = "Spring places",
                kind = FieldChecklistKind.Places,
                entries = listOf(FieldChecklistEntry("place-1", "River Preserve")),
            ),
        )

        storage.queueInitialImport("account-a", local)
        val firstIDs = storage.pendingOperations("account-a").let { array ->
            (0 until array.length()).map { array.getJSONObject(it).getString("operation_id") }
        }
        storage.queueInitialImport("account-a", local)
        val second = storage.pendingOperations("account-a")
        val secondIDs = (0 until second.length()).map { second.getJSONObject(it).getString("operation_id") }

        assertEquals(firstIDs, secondIDs)
        assertEquals(2, second.length())
        assertTrue(second.getJSONObject(0).getString("type") == "create_list")
        assertTrue(second.getJSONObject(1).getString("type") == "put_entry")

        preferences.edit().clear().commit()
    }
}
