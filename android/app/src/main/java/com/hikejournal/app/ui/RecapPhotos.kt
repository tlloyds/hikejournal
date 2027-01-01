package com.hikejournal.app.ui

import kotlin.random.Random

internal const val MAX_RECAP_PHOTOS = 8
private const val DEFAULT_RECAP_PHOTOS = 6

/** Keep the draw fixed until the user changes it. Playback follows the trail regardless of tap order. */
internal class RecapPhotos private constructor(
    private val all: List<RecapSighting>,
    val allowUnidentified: Boolean,
    private val target: Int?,
    val ids: List<String>,
) {
    val eligible = if (allowUnidentified) all else all.filter { it.identified }
    val selected = eligible.filter { it.photo.id in ids }
    val hasUnidentified get() = all.any { !it.identified }
    val limit = minOf(eligible.size, MAX_RECAP_PHOTOS)
    val canShuffle get() = ids.isNotEmpty() && eligible.size > ids.size

    companion object {
        fun initial(all: List<RecapSighting>) =
            RecapPhotos(all, false, DEFAULT_RECAP_PHOTOS, emptyList()).shuffle()
    }

    fun allowWithoutIds(allow: Boolean): RecapPhotos {
        if (allow == allowUnidentified) return this
        if (!hasUnidentified) return RecapPhotos(all, allow, target, ids)
        val pool = RecapPhotos(all, allow, target, emptyList())
        // A manual selection must never silently substitute another photo.
        return if (target == null) pool.choose(ids) else pool.shuffle()
    }

    fun choose(photoIds: List<String>): RecapPhotos {
        val available = eligible.mapTo(hashSetOf()) { it.photo.id }
        return RecapPhotos(all, allowUnidentified, null, photoIds.distinct().filter { it in available }.take(limit))
    }

    fun resize(count: Int): RecapPhotos {
        val size = count.coerceIn(0, limit)
        val kept = ids.take(size)
        val extra = if (size > kept.size) {
            eligible.map { it.photo.id }.filterNot { it in kept }.shuffled().take(size - kept.size)
        } else emptyList()
        return RecapPhotos(all, allowUnidentified, if (target == null) null else size, kept + extra)
    }

    fun shuffle(random: Random = Random.Default): RecapPhotos {
        val count = target ?: ids.size
        val draw = eligible.map { it.photo.id }.shuffled(random).take(count).toMutableList()
        if (canShuffle && draw.all { it in ids }) {
            // Even on a small hike, Shuffle should visibly change the set.
            draw[random.nextInt(draw.size)] = eligible.filterNot { it.photo.id in ids }.random(random).photo.id
        }
        return RecapPhotos(all, allowUnidentified, count, draw)
    }
}
