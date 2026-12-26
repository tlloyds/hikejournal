package com.hikejournal.app.data

import org.json.JSONArray
import org.json.JSONObject

/** The period endpoint returns an unedited edition, even just after a successful PUT. */
internal data class YearbookEdits(val cover: String?, val hidden: List<String>, val note: String) {
    fun encode(): String = JSONObject()
        .put("cover_photo_id", cover ?: JSONObject.NULL)
        .put("hidden_photo_ids", JSONArray(hidden))
        .put("note", note)
        .toString()

    fun applyTo(snapshot: YearbookSnapshot): YearbookSnapshot {
        val photos = (snapshot.photos + snapshot.hiddenPhotos).distinctBy { it.photoId }
        val excluded = hidden.toSet()
        return snapshot.copy(
            coverPhotoId = cover?.takeUnless { it in excluded },
            coverNote = note,
            hiddenPhotoIds = hidden,
            photos = photos.filterNot { it.photoId in excluded },
            hiddenPhotos = photos.filter { it.photoId in excluded },
        )
    }

    // Hike covers outside the API's limited observation gallery are local choices only.
    fun forServer(snapshot: YearbookSnapshot): YearbookEdits {
        val ids = (snapshot.photos + snapshot.hiddenPhotos).mapTo(hashSetOf()) { it.photoId }
        return copy(cover = cover?.takeIf { it in ids }, hidden = hidden.filter { it in ids })
    }

    companion object {
        fun decode(raw: String): YearbookEdits {
            val row = JSONObject(raw)
            val ids = row.optJSONArray("hidden_photo_ids") ?: JSONArray()
            return YearbookEdits(
                row.optString("cover_photo_id").takeUnless { row.isNull("cover_photo_id") || it.isBlank() },
                List(ids.length()) { ids.optString(it) },
                row.optString("note"),
            )
        }
    }
}
