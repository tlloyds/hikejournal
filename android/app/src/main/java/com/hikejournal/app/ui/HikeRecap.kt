package com.hikejournal.app.ui

import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.Photo
import com.hikejournal.app.data.RoutePoint
import com.hikejournal.app.data.isVideo
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToInt

internal const val MAX_RECAP_SIGHTINGS = 6
internal const val RECAP_INTRO_MS = 2_500
internal const val RECAP_STOP_MS = 4_500
internal const val RECAP_WEATHER_MS = 4_500
internal const val RECAP_SPECIES_MS = 4_500
internal const val RECAP_FINISH_MS = 4_500
private const val TRAVEL_MS = 12_000

internal data class RecapSighting(
    val photo: Photo,
    val name: String,
    val scientificName: String,
    val progress: Float?,
)

internal data class RecapFrame(
    val progress: Float,
    val stop: RecapSighting? = null,
    val stopMillis: Int = 0,
    val weatherMillis: Int = -1,
    val speciesMillis: Int = -1,
    val finishMillis: Int = -1,
)

/** One clock for seeking, playback and export. Unlocated photos play after the track. */
internal data class HikeRecap(
    val hike: Hike,
    val path: RouteReplayPath,
    val sightings: List<RecapSighting>,
    val showMapAndTitle: Boolean = true,
    val weather: RecapWeather? = hike.weather?.recapWeather(),
    val miles: Double = hike.distanceMiles?.takeIf { it.isFinite() && it > 0 } ?: path.totalDistanceMiles,
    val stats: HikeRecapStats = hikeRecapStats(hike, miles),
) {
    val mapped = showMapAndTitle && path.isPlayable
    val title = if (showMapAndTitle) hike.title.ifBlank { "A day on the trail" } else "A day on the trail"
    val date = storyDate(hike.hikeDate, "MMMM d, yyyy")
    val totals get() = stats.totals
    val routeAt = RECAP_INTRO_MS + if (weather != null) RECAP_WEATHER_MS else 0
    private val travel = if (mapped) TRAVEL_MS else 0
    val speciesAt = routeAt + travel + sightings.size * RECAP_STOP_MS
    val finishAt = speciesAt + if (stats.speciesCount > 0) RECAP_SPECIES_MS else 0
    val durationMillis = finishAt + RECAP_FINISH_MS

    fun stopAt(index: Int) = routeAt + (travel * (sightings[index].progress ?: 1f)).roundToInt() +
        index * RECAP_STOP_MS

    fun describeFrame(millis: Int): String {
        val frame = frame(millis)
        return when {
            frame.weatherMillis >= 0 && weather != null ->
                (listOf("Trail weather", weather.condition, weather.temperature) + weather.details)
                    .filter(String::isNotBlank).joinToString(", ")
            frame.speciesMillis >= 0 -> "${stats.speciesCount} species observed"
            frame.finishMillis >= 0 -> (listOf(title) + totals.map { "${it.first} ${it.second}" }).joinToString(", ")
            else -> frame.stop?.name ?: title
        }
    }

    fun frame(millis: Int): RecapFrame {
        if (millis >= finishAt) return RecapFrame(1f, finishMillis = millis - finishAt)
        if (millis >= speciesAt) return RecapFrame(1f, speciesMillis = millis - speciesAt)
        if (millis in RECAP_INTRO_MS until routeAt) return RecapFrame(0f, weatherMillis = millis - RECAP_INTRO_MS)
        var elapsed = millis - routeAt
        for ((index, sighting) in sightings.withIndex()) {
            val offset = millis - stopAt(index)
            if (offset < 0) break
            if (offset < RECAP_STOP_MS) return RecapFrame(sighting.progress ?: 1f, sighting, offset)
            elapsed -= RECAP_STOP_MS
        }
        return RecapFrame((elapsed.toFloat() / TRAVEL_MS).coerceIn(0f, 1f))
    }
}

private fun String?.instant() = this?.let { runCatching { Instant.parse(it) }.getOrNull() }

internal fun buildHikeRecap(hike: Hike): HikeRecap {
    val path = RouteReplayPath(hike.routeSegments)
    val start = hike.routeStartedAt.instant()
    val duration = hike.durationSeconds?.takeIf { it > 0 }
    val candidates = hike.photos.asSequence()
        .filter { !it.isVideo && (it.url.isNotBlank() || it.thumbnailUrl.isNotBlank()) }
        .filter { it.hikeId == null || it.hikeId == hike.id }
        .mapNotNull { photo ->
            val labels = photo.species.filter { it.status == "confirmed" }
            val label = labels.firstOrNull { it.isPrimary } ?: labels.firstOrNull() ?: return@mapNotNull null
            val scientific = validSpeciesName(label.scientificName)
            val name = validSpeciesName(label.commonName).ifBlank { scientific }
            if (name.isBlank()) return@mapNotNull null
            val taken = photo.takenAt.instant()
            val hint = if (start != null && taken != null && duration != null) {
                ((taken.epochSecond - start.epochSecond).toFloat() / duration).takeIf { it in 0f..1f }
            } else null
            val progress = if (photo.latitude != null && photo.longitude != null) {
                path.sightingProgress(RoutePoint(photo.latitude, photo.longitude), hint)
            } else null
            RecapSighting(photo, name, scientific.takeUnless { it.equals(name, true) }.orEmpty(), progress)
        }
        .sortedWith(compareBy({ it.progress ?: 2f }, { it.photo.takenAt }, { it.photo.id }))
        .distinctBy { it.photo.id }
        .distinctBy { it.photo.url.ifBlank { it.photo.thumbnailUrl }.substringBefore('?') }
        .distinctBy { it.name.lowercase(Locale.US) }
        .distinctBy { it.scientificName.ifBlank { it.name }.lowercase(Locale.US) }
        .toList()
    val mapped = candidates.filter { it.progress != null }
    val selected = if (mapped.size >= MAX_RECAP_SIGHTINGS) mapped.spaced(MAX_RECAP_SIGHTINGS)
        else mapped + candidates.drop(mapped.size).spaced(MAX_RECAP_SIGHTINGS - mapped.size)
    return HikeRecap(hike, path, selected)
}
