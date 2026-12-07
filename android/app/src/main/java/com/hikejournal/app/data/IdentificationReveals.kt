package com.hikejournal.app.data

import android.content.Context
import com.hikejournal.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Save only what the reveal needs. The live review queue can change before the
 * user returns, and WorkManager's 10 KiB Data limit cannot hold a large batch. */
internal data class IdentificationSuggestion(
    val identity: String,
    val group: String,
    val photoUrl: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("identity", identity)
        .put("group", group)
        .put("photo_url", photoUrl)

    companion object {
        fun fromJson(json: JSONObject): IdentificationSuggestion = IdentificationSuggestion(
            json.getString("identity"), json.getString("group"), json.getString("photo_url"),
        )
    }
}

internal fun List<IdentificationSuggestion>.toSuggestionJson(): JSONArray =
    JSONArray().apply { this@toSuggestionJson.forEach { put(it.toJson()) } }

internal fun JSONArray.identificationSuggestions(): List<IdentificationSuggestion> =
    List(length()) { IdentificationSuggestion.fromJson(getJSONObject(it)) }

internal data class IdentificationReveal(
    val id: String,
    val isBatch: Boolean,
    val processedCount: Int,
    val suggestions: List<IdentificationSuggestion>,
    val warning: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val knownAtRequest: Set<String>? = null,
) {
    fun encode(): String = JSONObject()
        .put("batch", isBatch)
        .put("count", processedCount)
        .put("suggestions", suggestions.toSuggestionJson())
        .put("warning", warning ?: JSONObject.NULL)
        .put("created_at", createdAt)
        .put("known_at_request", knownAtRequest?.let { JSONArray(it) } ?: JSONObject.NULL)
        .toString()

    companion object {
        fun decode(id: String, value: String): IdentificationReveal {
            val json = JSONObject(value)
            return IdentificationReveal(
                id, json.getBoolean("batch"), json.getInt("count"),
                json.getJSONArray("suggestions").identificationSuggestions(),
                json.optString("warning").takeUnless { json.isNull("warning") }, json.getLong("created_at"),
                json.optJSONArray("known_at_request")?.stringSet(),
            )
        }
    }
}

internal fun identificationRevealOwner(repository: HikeJournalRepository): String? {
    val subject = repository.authAccount?.subject
    if (BuildConfig.GOOGLE_AUTH_ENABLED && subject.isNullOrBlank()) return null
    val ownerKey = subject ?: repository.pairingKey
    return MessageDigest.getInstance("SHA-256")
        .digest("${repository.serverUrl}\n$ownerKey".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

internal class IdentificationRevealInbox(context: Context) {
    private val preferences = context.getSharedPreferences("identification-reveals", Context.MODE_PRIVATE)

    // Presence is a dedupe fence; an empty value means the user already saw it
    // or it was a single recommendation for a known species.
    suspend fun record(owner: String, reveal: IdentificationReveal): Boolean = withContext(Dispatchers.IO) {
        synchronized(Lock) {
            val key = "$owner:${reveal.id}"
            preferences.contains(key) || preferences.edit().putString(key, reveal.encode()).commit()
        }
    }

    suspend fun pending(owner: String): List<IdentificationReveal> = withContext(Dispatchers.IO) {
        val prefix = "$owner:"
        preferences.all.mapNotNull { (key, value) ->
            if (!key.startsWith(prefix) || value !is String || value.isEmpty()) return@mapNotNull null
            runCatching { IdentificationReveal.decode(key.removePrefix(prefix), value) }.getOrNull()
        }.sortedBy { it.createdAt }
    }

    suspend fun acknowledge(owner: String, id: String) = withContext(Dispatchers.IO) {
        synchronized(Lock) {
            preferences.edit().putString("$owner:$id", "").commit()
        }
    }

    private companion object {
        val Lock = Any()
    }
}

internal fun SpeciesReviewBatchCheckpoint.withCompletedChunk(status: ReviewBatchStatus): SpeciesReviewBatchCheckpoint =
    copy(
        chunkIndex = chunkIndex + 1,
        processedCount = processedCount + status.processedCount,
        groupedCount = groupedCount + status.groupedCount,
        individualCount = individualCount + status.individualCount,
        warning = warning ?: status.warnings.firstOrNull(),
        suggestions = (suggestions + status.items.mapNotNull(ReviewItem::identificationSuggestion))
            .distinctBy { it.identity },
    )

internal fun SpeciesReviewBatchCheckpoint.toReveal(requestId: String): IdentificationReveal =
    IdentificationReveal("batch:$requestId", true, processedCount, suggestions, warning)

internal fun JSONArray.stringSet(): Set<String> = (0 until length()).mapTo(mutableSetOf(), ::getString)

internal suspend fun HikeJournalRepository.captureIdentificationBaseline(): Set<String>? = try {
    (loadCachedSpecies() ?: loadSpecies()).value.identificationIdentities()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal fun IdentificationReveal.withKnownSpecies(known: Set<String>?): IdentificationReveal =
    copy(knownAtRequest = known?.let { baseline -> suggestions.map { it.identity }.filterTo(mutableSetOf()) {
        it in baseline
    } })
