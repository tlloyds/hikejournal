package com.hikejournal.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class FieldChecklistKind(val storageValue: String, val label: String) {
    Places("places", "Places"),
    Species("species", "Species"),
    ;

    companion object {
        fun fromStorageValue(value: String?): FieldChecklistKind? =
            entries.firstOrNull { it.storageValue == value }
    }
}

data class FieldChecklistEntry(
    /** Place library ID for place lists, species library key for species lists. */
    val referenceId: String,
    val name: String,
    val scientificName: String = "",
    val taxonId: Long? = null,
    val id: String = "",
    val revision: Long = 0,
)

data class FieldChecklist(
    val id: String,
    val title: String,
    val kind: FieldChecklistKind,
    val entries: List<FieldChecklistEntry> = emptyList(),
    val revision: Long = 0,
)

data class FieldChecklistSpeciesResult(
    val taxonId: Long,
    val commonName: String,
    val scientificName: String,
    val rank: String,
)

data class FieldChecklistSyncResult(
    val checklists: List<FieldChecklist>,
    val notice: String? = null,
)

internal class FieldChecklistSpeciesSearchClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun search(query: String): List<FieldChecklistSpeciesResult> = withContext(Dispatchers.IO) {
        val normalizedQuery = query.trim()
        if (normalizedQuery.length < MinimumQueryLength) return@withContext emptyList()
        val encodedQuery = URLEncoder.encode(normalizedQuery, StandardCharsets.UTF_8.toString())
        val request = Request.Builder()
            .url("$AutocompleteUrl?q=$encodedQuery")
            .header("User-Agent", UserAgent)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("iNaturalist species search returned ${response.code}.")
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@use emptyList()
            val results = runCatching { JSONObject(body).optJSONArray("results") }
                .getOrNull()
                ?: runCatching { JSONArray(body) }.getOrNull()
                ?: return@use emptyList()
            buildList {
                repeat(results.length()) { index ->
                    val item = results.optJSONObject(index) ?: return@repeat
                    val taxonId = item.optLong("id").takeIf { it > 0 } ?: return@repeat
                    val scientificName = item.optString("name").trim()
                    if (scientificName.isBlank()) return@repeat
                    val rank = item.optString("rank").trim().lowercase()
                    val commonName = item.optString("preferred_common_name")
                        .takeIf(String::isNotBlank)
                        ?: item.optString("english_common_name").takeIf(String::isNotBlank)
                        ?: scientificName
                    add(FieldChecklistSpeciesResult(taxonId, commonName, scientificName, rank))
                }
            }
        }
    }

    private companion object {
        const val MinimumQueryLength = 2
        const val AutocompleteUrl = "https://api.inaturalist.org/v1/taxa/autocomplete"
        const val UserAgent = "HikeJournal/Android"
    }
}

internal fun FieldChecklistEntry.isComplete(
    kind: FieldChecklistKind,
    hikes: List<Hike>,
    species: List<SpeciesRecord>,
): Boolean = when (kind) {
    FieldChecklistKind.Places -> hikes.any { hike ->
        hike.primaryLocationId == referenceId ||
            hike.primaryLocationId.isNullOrBlank() &&
            (hike.primaryLocationName.equals(name, ignoreCase = true) ||
                hike.locationName.equals(name, ignoreCase = true))
    }
    FieldChecklistKind.Species -> {
        val targetTaxonId = taxonId ?: referenceId.removePrefix("inat:").toLongOrNull()
        species.any { record ->
            record.key == referenceId || targetTaxonId != null && (
                record.taxonId == targetTaxonId ||
                    record.key == "taxon:$targetTaxonId" ||
                    record.assignmentTaxa.any { it.taxonId == targetTaxonId }
                )
        }
    }
}

internal class FieldChecklistPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PreferencesName,
        Context.MODE_PRIVATE,
    )

    fun load(ownerScope: String): List<FieldChecklist> {
        val value = preferences.getString(storageKey(ownerScope), null) ?: return emptyList()
        return parseChecklists(value)
    }

    fun loadUnassignedLocal(): List<FieldChecklist> =
        if (preferences.getBoolean(LocalScopeAdoptedKey, false)) emptyList() else load("local")

    fun unassignedLocalHasMalformedData(): Boolean = runCatching {
        val raw = preferences.getString(storageKey("local"), "[]") ?: "[]"
        val rows = JSONArray(raw)
        repeat(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: return@runCatching true
            if (row.optString("id").isBlank() || row.optString("title").isBlank() ||
                FieldChecklistKind.fromStorageValue(row.optString("kind")) == null
            ) return@runCatching true
            val entries = row.optJSONArray("entries") ?: return@runCatching true
            repeat(entries.length()) { entryIndex ->
                val entry = entries.optJSONObject(entryIndex) ?: return@runCatching true
                if (entry.optString("reference_id").isBlank() || entry.optString("name").isBlank()) {
                    return@runCatching true
                }
            }
        }
        false
    }.getOrDefault(true)

    fun beginLocalAdoption(ownerScope: String, adoptedLists: List<FieldChecklist>) {
        val key = localAdoptionSnapshotKey(ownerScope)
        if (preferences.getString(key, null) != null) return
        if (!preferences.edit().putString(key, encodeChecklists(adoptedLists).toString()).commit()) {
            throw IOException("Could not preserve the unassigned checklist copy before moving it.")
        }
    }

    fun pendingLocalAdoption(ownerScope: String): List<FieldChecklist>? =
        preferences.getString(localAdoptionSnapshotKey(ownerScope), null)?.let(::parseChecklists)

    fun finishLocalAdoption(ownerScope: String) {
        if (!preferences.edit()
                .putBoolean(LocalScopeAdoptedKey, true)
                .putBoolean(localAdoptionCompleteKey(ownerScope), true)
                .commit()
        ) throw IOException("Could not record the verified local checklist import.")
    }

    fun loadMigrationSnapshot(ownerScope: String): List<FieldChecklist> = parseChecklists(
        preferences.getString(migrationBackupKey(ownerScope), "[]") ?: "[]",
    )

    fun migrationSnapshotHasMalformedData(ownerScope: String): Boolean = runCatching {
        val raw = JSONArray(preferences.getString(migrationBackupKey(ownerScope), "[]") ?: "[]")
        repeat(raw.length()) { index ->
            val list = raw.optJSONObject(index) ?: return@runCatching true
            if (list.optString("id").isBlank() || list.optString("title").isBlank() ||
                FieldChecklistKind.fromStorageValue(list.optString("kind")) == null
            ) return@runCatching true
            val entries = list.optJSONArray("entries") ?: return@runCatching true
            repeat(entries.length()) { entryIndex ->
                val entry = entries.optJSONObject(entryIndex) ?: return@runCatching true
                if (entry.optString("reference_id").isBlank() || entry.optString("name").isBlank()) {
                    return@runCatching true
                }
            }
        }
        false
    }.getOrDefault(true)

    private fun parseChecklists(value: String): List<FieldChecklist> =
        runCatching {
            val rows = JSONArray(value)
            buildList {
                repeat(rows.length()) rowLoop@{ index ->
                    val row = rows.optJSONObject(index) ?: return@rowLoop
                    val kind = FieldChecklistKind.fromStorageValue(row.optString("kind")) ?: return@rowLoop
                    val id = row.optString("id").trim()
                    val title = row.optString("title").trim()
                    if (id.isBlank() || title.isBlank()) return@rowLoop
                    val rawEntries = row.optJSONArray("entries") ?: JSONArray()
                    val entries = buildList {
                        repeat(rawEntries.length()) entryLoop@{ entryIndex ->
                            val item = rawEntries.optJSONObject(entryIndex) ?: return@entryLoop
                            val referenceId = item.optString("reference_id").trim()
                            val name = item.optString("name").trim()
                            if (referenceId.isBlank() || name.isBlank()) return@entryLoop
                            add(
                                FieldChecklistEntry(
                                    referenceId = referenceId,
                                    name = name,
                                    scientificName = item.optString("scientific_name"),
                                    taxonId = item.optLong("taxon_id").takeIf { item.has("taxon_id") && it > 0 },
                                    id = item.optString("id").trim().ifBlank { legacyEntryId(id, referenceId) },
                                    revision = item.optLong("revision", 0),
                                ),
                            )
                        }
                    }
                    add(FieldChecklist(id, title, kind, entries, row.optLong("revision", 0)))
                }
            }
        }.getOrDefault(emptyList())

    fun save(ownerScope: String, checklists: List<FieldChecklist>): List<FieldChecklist> {
        val previous = load(ownerScope)
        val oldById = previous.associateBy { it.id }
        val normalized = checklists.map { checklist ->
            val old = oldById[checklist.id]
            val entries = checklist.entries.map { entry ->
                val stableId = entry.id.ifBlank { UUID.randomUUID().toString() }
                val oldEntry = old?.entries?.firstOrNull { it.id == stableId }
                entry.copy(
                    id = stableId,
                    revision = when {
                        oldEntry == null -> entry.revision.coerceAtLeast(1)
                        sameEntry(oldEntry, entry) -> oldEntry.revision
                        else -> oldEntry.revision + 1
                    },
                )
            }
            checklist.copy(
                revision = when {
                    old == null -> checklist.revision.coerceAtLeast(1)
                    old.title == checklist.title -> old.revision
                    else -> old.revision + 1
                },
                entries = entries,
            )
        }
        preserveMigrationSnapshot(ownerScope)
        val operations = buildOperations(previous, normalized)
        val pending = pendingOperations(ownerScope)
        repeat(operations.length()) { pending.put(operations.getJSONObject(it)) }
        val editor = preferences.edit().putString(storageKey(ownerScope), encodeChecklists(normalized).toString())
        if (pending.length() > 0) editor.putString(pendingKey(ownerScope), pending.toString())
        if (!editor.commit()) throw IOException("Could not safely save checklist changes on this device.")
        return normalized
    }

    fun saveSynced(ownerScope: String, checklists: List<FieldChecklist>) {
        if (!preferences.edit().putString(storageKey(ownerScope), encodeChecklists(checklists).toString()).commit()) {
            throw IOException("Could not update the local checklist copy after sync.")
        }
    }

    fun pendingOperations(ownerScope: String): JSONArray = runCatching {
        JSONArray(preferences.getString(pendingKey(ownerScope), "[]"))
    }.getOrDefault(JSONArray())

    fun acknowledgeOperations(ownerScope: String, operationIds: Set<String>) {
        if (operationIds.isEmpty()) return
        val pending = pendingOperations(ownerScope)
        val remaining = JSONArray()
        repeat(pending.length()) { index ->
            val operation = pending.optJSONObject(index) ?: return@repeat
            if (operation.optString("operation_id") !in operationIds) remaining.put(operation)
        }
        preferences.edit().putString(pendingKey(ownerScope), remaining.toString()).commit()
    }

    fun preserveMigrationSnapshot(ownerScope: String): String {
        val key = migrationBackupKey(ownerScope)
        val raw = preferences.getString(storageKey(ownerScope), "[]") ?: "[]"
        if (preferences.getString(key, null) == null) preferences.edit().putString(key, raw).commit()
        return preferences.getString(key, raw) ?: raw
    }

    fun preserveConflictSnapshot(ownerScope: String, checklists: List<FieldChecklist>) {
        val key = conflictBackupKey(ownerScope)
        val value = encodeChecklists(checklists).toString()
        if (!preferences.edit().putString(key, value).commit()) {
            throw IOException("Could not preserve a conflicting checklist edit on this phone.")
        }
    }

    fun queueInitialImport(ownerScope: String, source: List<FieldChecklist>) {
        if (migrationComplete(ownerScope)) return
        preserveMigrationSnapshot(ownerScope)
        val normalized = source.map { checklist ->
            checklist.copy(
                revision = checklist.revision.coerceAtLeast(1),
                entries = checklist.entries.map { entry ->
                    entry.copy(
                        id = entry.id.ifBlank { legacyEntryId(checklist.id, entry.referenceId) },
                        revision = entry.revision.coerceAtLeast(1),
                    )
                },
            )
        }
        saveSynced(ownerScope, normalized)
        val pending = pendingOperations(ownerScope)
        val existingIds = buildSet {
            repeat(pending.length()) { add(pending.optJSONObject(it)?.optString("operation_id").orEmpty()) }
        }
        val pendingListIDs = buildSet {
            repeat(pending.length()) {
                pending.optJSONObject(it)?.takeIf { operation -> operation.optString("type") == "create_list" }
                    ?.optJSONObject("list")?.optString("id")?.takeIf(String::isNotBlank)?.let(::add)
            }
        }
        val pendingEntryIDs = buildSet {
            repeat(pending.length()) {
                pending.optJSONObject(it)?.optJSONObject("entry")?.optString("id")
                    ?.takeIf(String::isNotBlank)?.let(::add)
            }
        }
        val imports = JSONArray()
        normalized.forEach { checklist ->
            val createId = stableOperationId("import-list:${checklist.id}")
            if (createId !in existingIds && checklist.id !in pendingListIDs) {
                imports.put(createListOperation(checklist, createId))
            }
            checklist.entries.forEachIndexed { index, entry ->
                val operationId = stableOperationId("import-entry:${checklist.id}:${entry.id}")
                if (operationId !in existingIds && entry.id !in pendingEntryIDs) {
                    imports.put(entryOperation("put_entry", checklist.id, entry, 0, index, operationId))
                }
            }
        }
        val combined = JSONArray()
        repeat(imports.length()) { combined.put(imports.getJSONObject(it)) }
        repeat(pending.length()) { index -> combined.put(pending.getJSONObject(index)) }
        if (combined.length() > 0) preferences.edit().putString(pendingKey(ownerScope), combined.toString()).commit()
    }

    fun migrationComplete(ownerScope: String): Boolean = preferences.getBoolean(migrationCompleteKey(ownerScope), false)

    fun markMigrationComplete(ownerScope: String) {
        preferences.edit().putBoolean(migrationCompleteKey(ownerScope), true).commit()
    }

    fun clear(ownerScope: String) {
        val key = storageKey(ownerScope)
        val editor = preferences.edit()
            .remove(key)
            .remove("${key}_pending")
            .remove("${key}_migration_backup")
            .remove("${key}_migration_complete")
            .remove("${key}_conflict_backup")
            .remove(localAdoptionSnapshotKey(ownerScope))
            .remove(localAdoptionCompleteKey(ownerScope))
        if (preferences.getBoolean(localAdoptionCompleteKey(ownerScope), false)) {
            editor.remove(storageKey("local")).remove(LocalScopeAdoptedKey)
        }
        editor.commit()
    }

    private fun storageKey(ownerScope: String): String {
        val scope = ownerScope.ifBlank { "local" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(scope.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { byte -> "%02x".format(byte) }
        return "$ChecklistPrefix$digest"
    }

    private fun encodeChecklists(checklists: List<FieldChecklist>): JSONArray = JSONArray().apply {
        checklists.forEach { checklist ->
            val entries = JSONArray()
            checklist.entries.forEach { entry ->
                entries.put(
                    JSONObject()
                        .put("id", entry.id)
                        .put("reference_id", entry.referenceId)
                        .put("name", entry.name)
                        .put("scientific_name", entry.scientificName)
                        .put("taxon_id", entry.taxonId ?: JSONObject.NULL)
                        .put("revision", entry.revision),
                )
            }
            put(
                JSONObject()
                    .put("id", checklist.id)
                    .put("title", checklist.title)
                    .put("kind", checklist.kind.storageValue)
                    .put("revision", checklist.revision)
                    .put("entries", entries),
            )
        }
    }

    private fun buildOperations(previous: List<FieldChecklist>, current: List<FieldChecklist>): JSONArray {
        val result = JSONArray()
        val oldById = previous.associateBy { it.id }
        val currentById = current.associateBy { it.id }
        current.forEach { checklist ->
            val old = oldById[checklist.id]
            if (old == null) {
                result.put(createListOperation(checklist))
                checklist.entries.forEachIndexed { index, entry ->
                    result.put(entryOperation("put_entry", checklist.id, entry, 0, index))
                }
                return@forEach
            }
            if (old.title != checklist.title) {
                result.put(
                    JSONObject()
                        .put("operation_id", UUID.randomUUID().toString())
                        .put("type", "rename_list")
                        .put("id", checklist.id)
                        .put("expected_revision", old.revision)
                        .put("title", checklist.title),
                )
            }
            val oldEntries = old.entries.associateBy { it.id }
            val currentEntries = checklist.entries.associateBy { it.id }
            old.entries.filterNot { it.id in currentEntries }.forEach { entry ->
                result.put(entryOperation("delete_entry", checklist.id, entry, entry.revision, 0))
            }
            checklist.entries.forEachIndexed { index, entry ->
                val oldEntry = oldEntries[entry.id]
                when {
                    oldEntry == null -> result.put(entryOperation("put_entry", checklist.id, entry, 0, index))
                    !sameEntry(oldEntry, entry) -> result.put(
                        entryOperation("put_entry", checklist.id, entry, oldEntry.revision, index),
                    )
                }
            }
        }
        previous.filterNot { it.id in currentById }.forEach { checklist ->
            result.put(
                JSONObject()
                    .put("operation_id", UUID.randomUUID().toString())
                    .put("type", "delete_list")
                    .put("id", checklist.id)
                    .put("expected_revision", checklist.revision),
            )
        }
        return result
    }

    private fun createListOperation(checklist: FieldChecklist, operationId: String = UUID.randomUUID().toString()) =
        JSONObject()
            .put("operation_id", operationId)
            .put("type", "create_list")
            .put("list", JSONObject()
                .put("id", checklist.id)
                .put("title", checklist.title)
                .put("kind", checklist.kind.storageValue))

    private fun entryOperation(
        type: String,
        checklistId: String,
        entry: FieldChecklistEntry,
        expectedRevision: Long,
        position: Int,
        operationId: String = UUID.randomUUID().toString(),
    ) = JSONObject()
        .put("operation_id", operationId)
        .put("type", type)
        .put("expected_revision", expectedRevision)
        .put("entry", JSONObject()
            .put("id", entry.id)
            .put("checklist_id", checklistId)
            .put("reference_id", entry.referenceId)
            .put("name", entry.name)
            .put("scientific_name", entry.scientificName)
            .put("taxon_id", entry.taxonId ?: JSONObject.NULL)
            .put("position", position))

    private fun sameEntry(first: FieldChecklistEntry, second: FieldChecklistEntry): Boolean =
        first.referenceId == second.referenceId && first.name == second.name &&
            first.scientificName == second.scientificName && first.taxonId == second.taxonId

    private fun stableOperationId(value: String): String =
        UUID.nameUUIDFromBytes(value.toByteArray(Charsets.UTF_8)).toString()

    private fun legacyEntryId(checklistId: String, referenceId: String): String =
        UUID.nameUUIDFromBytes("$checklistId\u001f$referenceId".toByteArray(Charsets.UTF_8)).toString()

    private fun pendingKey(ownerScope: String) = "${storageKey(ownerScope)}_pending"
    private fun migrationBackupKey(ownerScope: String) = "${storageKey(ownerScope)}_migration_backup"
    private fun migrationCompleteKey(ownerScope: String) = "${storageKey(ownerScope)}_migration_complete"
    private fun conflictBackupKey(ownerScope: String) = "${storageKey(ownerScope)}_conflict_backup"
    private fun localAdoptionSnapshotKey(ownerScope: String) = "${storageKey(ownerScope)}_local_adoption_backup"
    private fun localAdoptionCompleteKey(ownerScope: String) = "${storageKey(ownerScope)}_local_adoption_complete"

    private companion object {
        const val PreferencesName = "hikejournal_field_checklists"
        const val ChecklistPrefix = "checklists_"
        const val LocalScopeAdoptedKey = "local_checklists_adopted"
    }
}
