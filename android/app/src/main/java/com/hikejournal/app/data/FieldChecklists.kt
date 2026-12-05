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
)

data class FieldChecklist(
    val id: String,
    val title: String,
    val kind: FieldChecklistKind,
    val entries: List<FieldChecklistEntry> = emptyList(),
)

data class FieldChecklistSpeciesResult(
    val taxonId: Long,
    val commonName: String,
    val scientificName: String,
    val rank: String,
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
        return runCatching {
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
                                ),
                            )
                        }
                    }
                    add(FieldChecklist(id, title, kind, entries))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(ownerScope: String, checklists: List<FieldChecklist>) {
        val rows = JSONArray()
        checklists.forEach { checklist ->
            val entries = JSONArray()
            checklist.entries.forEach { entry ->
                entries.put(
                    JSONObject()
                        .put("reference_id", entry.referenceId)
                        .put("name", entry.name)
                        .put("scientific_name", entry.scientificName)
                        .put("taxon_id", entry.taxonId ?: JSONObject.NULL),
                )
            }
            rows.put(
                JSONObject()
                    .put("id", checklist.id)
                    .put("title", checklist.title)
                    .put("kind", checklist.kind.storageValue)
                    .put("entries", entries),
            )
        }
        preferences.edit().putString(storageKey(ownerScope), rows.toString()).apply()
    }

    fun clear(ownerScope: String) {
        preferences.edit().remove(storageKey(ownerScope)).apply()
    }

    private fun storageKey(ownerScope: String): String {
        val scope = ownerScope.ifBlank { "local" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(scope.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { byte -> "%02x".format(byte) }
        return "$ChecklistPrefix$digest"
    }

    private companion object {
        const val PreferencesName = "hikejournal_field_checklists"
        const val ChecklistPrefix = "checklists_"
    }
}
