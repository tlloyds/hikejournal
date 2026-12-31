package com.hikejournal.app.ui

import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.MapRoute
import com.hikejournal.app.data.YearbookMonthSummary
import com.hikejournal.app.data.YearbookOuting
import com.hikejournal.app.data.YearbookPhoto
import com.hikejournal.app.data.YearbookSnapshot
import com.hikejournal.app.data.YearbookSpeciesGroup
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.random.Random

internal sealed interface Chapter {
    data object Cover : Chapter
    data class Distance(val routes: List<MapRoute>) : Chapter
    data class Time(val favoriteDay: String?) : Chapter
    data class Trail(val outing: YearbookOuting, val route: MapRoute?, val longest: Boolean) : Chapter
    data class Peak(val month: YearbookMonthSummary) : Chapter
    data class Place(val name: String, val visits: Int, val routes: List<MapRoute>) : Chapter
    data object Photos : Chapter
    data class Guide(val discovery: YearbookPhoto?) : Chapter
    data class SpeciesGroup(val group: YearbookSpeciesGroup) : Chapter
    data object Recap : Chapter
}

internal data class WrappedPage(
    val chapter: Chapter,
    val frames: List<YearbookPhoto> = emptyList(),
) {
    val durationMillis get() = when (chapter) {
        Chapter.Cover -> 5_500
        Chapter.Photos -> maxOf(6_000, frames.size * 2_100)
        else -> 7_000
    }
}

internal data class WrappedStory(
    val edition: YearbookSnapshot,
    val gallery: List<YearbookPhoto>,
    val pages: List<WrappedPage>,
    val seconds: Long,
    val timedHikes: Int,
    val photoCount: Int,
    val photoLabel: String,
) {
    val title get() = "${periodName(edition.periodType, edition.periodStart)} Hike Recap"
    val cover get() = pages.firstOrNull()?.frames?.firstOrNull()
    val summary get() = edition.summary
    val totals get() = buildList {
        if (summary.miles > 0) add(milesText(summary.miles) to "miles")
        if (seconds > 0) add(trailTime(seconds) to "recorded")
        if (summary.outingCount > 0) add(countText(summary.outingCount) to plural(summary.outingCount, "hike"))
        if (summary.placeCount > 0) add(countText(summary.placeCount) to plural(summary.placeCount, "place"))
        if (photoCount > 0) add(countText(photoCount) to photoLabel)
        if (summary.speciesCount > 0) add(countText(summary.speciesCount) to "species")
    }
}

internal fun countText(value: Int) = String.format(Locale.US, "%,d", value)
internal fun milesText(value: Double) = String.format(Locale.US, if (value in 0.001..0.049) "%,.2f" else "%,.1f", value)
internal fun plural(count: Int, noun: String) = if (count == 1) noun else "${noun}s"
internal fun speciesDisplayName(photo: YearbookPhoto): String =
    validSpeciesName(photo.commonName).ifBlank { validSpeciesName(photo.scientificName) }

internal fun validSpeciesName(name: String) = name.trim().takeUnless {
    it.lowercase(Locale.US) in setOf("null", "unknown", "unknown species", "nearby species", "unidentified", "unidentified species")
}.orEmpty()

internal fun trailTime(seconds: Long): String {
    val minutes = seconds / 60
    return when {
        seconds < 60 -> "${seconds}s"
        minutes < 60 -> "${minutes}m"
        minutes % 60 == 0L -> "${minutes / 60}h"
        else -> "${minutes / 60}h ${minutes % 60}m"
    }
}

internal fun storyDate(raw: String, pattern: String = "MMMM d"): String = runCatching {
    LocalDate.parse(raw.take(10)).format(DateTimeFormatter.ofPattern(pattern, Locale.US))
}.getOrDefault("")

internal fun periodName(type: String, start: String) =
    if (type == "year") start.take(4) else storyDate(start, "MMMM yyyy")

internal fun <T> List<T>.spaced(limit: Int): List<T> = when {
    size <= limit -> this
    limit <= 1 -> take(limit)
    else -> List(limit) { this[it * lastIndex / (limit - 1)] }
}

internal fun buildWrappedStory(edition: YearbookSnapshot, library: List<Hike>): WrappedStory {
    val summary = edition.summary
    val ids = edition.outings.mapTo(hashSetOf()) { it.id }
    val hikes = library.filter { !it.isStandalone && it.id in ids }.associateBy { it.id }
    val outings = edition.outings.map { outing ->
        val time = hikes[outing.id]?.durationSeconds ?: 0L
        if (outing.durationSeconds == 0L && time > 0) outing.copy(durationSeconds = time) else outing
    }
    val seconds = if (summary.timedHikeCount != null) summary.activeSeconds
        else summary.activeSeconds.takeIf { it > 0 } ?: outings.sumOf { it.durationSeconds }
    val timedHikes = summary.timedHikeCount ?: if (outings.sumOf { it.durationSeconds } == seconds) {
        outings.count { it.durationSeconds > 0 }
    } else 0
    // Annual observation totals are distinct counts, not sums of the monthly sequence.
    // Only claim a whole-library hike photo count if all outings are represented.
    val hikePhotos = hikes.values.sumOf { it.photoCount }.takeIf {
        it > 0 && hikes.size == summary.outingCount && hikes.size == outings.size
    }
    val photoCount = hikePhotos ?: summary.photoCount
    val photoLabel = (if (hikePhotos != null) "hike " else "field guide ") + plural(photoCount, "photo")

    val observations = (edition.photos + edition.hiddenPhotos + edition.speciesGroups.flatMap {
        it.photos + listOfNotNull(it.photo)
    }).distinctBy { it.photoId }
    val byUrl = observations.associateBy { it.url.substringBefore('?') }
    val hidden = edition.hiddenPhotoIds.toSet()
    val identified = observations.filter { it.url.isNotBlank() }.mapTo(hashSetOf()) { it.photoId }
    val unknownHidden = hidden.any { it !in identified && !it.startsWith("hike:") }
    val covers = hikes.mapNotNull { (id, hike) ->
        val url = hike.coverUrl.ifBlank { hike.coverThumbnailUrl }
        if (url.isBlank()) return@mapNotNull null
        val match = byUrl[url.substringBefore('?')]
        // An automatic hike cover can have a URL but no ID. Don't reintroduce a
        // hidden photo through an unidentifiable cover.
        val photoId = match?.photoId ?: hike.coverPhotoId
            ?: if (!unknownHidden || "hike:$id" in hidden) "hike:$id" else return@mapNotNull null
        id to YearbookPhoto(photoId, hike.hikeDate, "", "", hike.title, url, hike.locationName)
    }.toMap()
    val gallery = (observations + covers.values).distinctBy { it.photoId }.sortedByDescending { it.date }
    val hiddenUrls = gallery.filter { it.photoId in hidden }.mapTo(hashSetOf()) { it.url.substringBefore('?') }
    val visible = gallery.filter {
        it.photoId !in hidden && it.url.isNotBlank() && it.url.substringBefore('?') !in hiddenUrls
    }.distinctBy { it.url.substringBefore('?') }
    val photos = visible.associateBy { it.photoId }
    val preferredCovers = hikes.values.mapNotNull { it.coverPhotoId }.toSet() + listOfNotNull(edition.coverPhotoId)
    val cover = photos[edition.coverPhotoId] ?: visible.firstOrNull()
    val routes = (edition.routes + hikes.values.map { MapRoute(it.id, it.routeSegments) })
        .filter { it.hikeId in ids }
        .map { route ->
            route.copy(segments = route.segments.filter { points ->
                points.size > 1 && points.all { it.latitude in -85.0..85.0 && it.longitude in -180.0..180.0 } &&
                    points.any { it != points.first() }
            })
        }.filter { it.segments.isNotEmpty() }.distinctBy { it.hikeId }
    val tracks = routes.associateBy { it.hikeId }
    val longest = outings.maxByOrNull { it.distanceMiles }?.takeIf { it.distanceMiles > 0 }
    val mapped = outings.filter { it.id in tracks }.maxByOrNull { it.distanceMiles }
    val featured = mapped ?: longest
    val used = mutableSetOf<String>()
    val pages = buildList {
        if (summary.outingCount == 0 && summary.speciesCount == 0 && photoCount == 0 &&
            summary.miles <= 0 && seconds <= 0 && visible.isEmpty()) return@buildList

        val reserved = mutableSetOf<String>()
        fun addPage(chapter: Chapter, photo: YearbookPhoto? = null) {
            val unique = photo?.takeIf { used.add(it.photoId) }
            add(WrappedPage(chapter, listOfNotNull(unique)))
        }
        fun fresh() = visible.lastOrNull { it.photoId !in used && it.photoId !in reserved }
        fun hikePhoto(id: String) = covers[id]?.let { photos[it.photoId] }?.takeIf { it.photoId !in reserved }
        addPage(Chapter.Cover, cover)
        // Reserve a named image for each group before assigning general-purpose slides.
        val groupImages = edition.speciesGroups.associate { group ->
            val image = (group.photos + listOfNotNull(group.photo)).asSequence()
                .mapNotNull { photos[it.photoId] }
                .firstOrNull { it.photoId !in used && it.photoId !in reserved && speciesDisplayName(it).isNotBlank() }
            image?.let { reserved.add(it.photoId) }
            group.group to image
        }
        if (summary.miles > 0 || summary.outingCount > 0) {
            addPage(Chapter.Distance(routes.spaced(12)), if (routes.isEmpty()) fresh() ?: cover else null)
        }
        if (seconds > 0) {
            val days = outings.mapNotNull { runCatching { LocalDate.parse(it.date.take(10)).dayOfWeek }.getOrNull() }
                .groupingBy { it }.eachCount()
            val favorite = days.maxByOrNull { it.value }?.takeIf { top ->
                top.value > 1 && days.values.count { it == top.value } == 1
            }?.let { "${it.value} hikes on ${it.key.getDisplayName(TextStyle.FULL, Locale.US)}s" }
            addPage(Chapter.Time(favorite), fresh())
        }
        if (featured != null) {
            addPage(Chapter.Trail(featured, tracks[featured.id], featured == longest), hikePhoto(featured.id))
        }
        if (edition.periodType == "year") {
            val months = edition.monthlySequence.filter { it.miles > 0 }
            if (months.size > 1) {
                val peak = months.maxBy { it.miles }
                addPage(Chapter.Peak(peak), visible.firstOrNull {
                    it.photoId !in used && it.photoId !in reserved &&
                        it.date.take(7) == "%04d-%02d".format(Locale.US, peak.year, peak.month)
                })
            }
        }
        summary.places.filter { it.first.isNotBlank() && it.first != "Everyday" }
            .maxByOrNull { it.second }?.takeIf { it.second > 1 }?.let { (place, visits) ->
                val visitsHere = outings.filter { it.locationName == place }
                val images = visitsHere.mapNotNull { hikePhoto(it.id) }
                val traces = visitsHere.mapNotNull { tracks[it.id] }.spaced(6)
                addPage(Chapter.Place(place, visits, traces), images.firstOrNull { it.photoId !in used } ?: images.firstOrNull())
            }
        if (summary.speciesCount > 0) {
            val firsts = edition.firstRecords.mapNotNull { photos[it.photoId] }.filter { speciesDisplayName(it).isNotBlank() }
            val named = observations.mapNotNull { photos[it.photoId] }.filter { speciesDisplayName(it).isNotBlank() }
            val rank = compareByDescending<YearbookPhoto> { it.photoId in preferredCovers }.thenBy { it.photoId in used }
            fun available(photo: YearbookPhoto) = photo.photoId !in used && photo.photoId !in reserved
            val discovery = firsts.filter(::available).sortedWith(rank).firstOrNull()
            addPage(Chapter.Guide(discovery), discovery ?: named.filter(::available).sortedWith(rank).firstOrNull())
            edition.speciesGroups.forEach { group ->
                val image = groupImages[group.group]
                addPage(Chapter.SpeciesGroup(group.copy(photo = image, photos = emptyList())), image)
            }
        }
        if (photoCount > 0 || visible.size > 1) {
            val pool = visible.filter { it.photoId !in used }.sortedWith(compareBy<YearbookPhoto> { it.date }.thenBy { it.photoId })
            val random = Random(edition.periodStart.hashCode())
            val frames = if (pool.size <= 4) pool else (0 until 4).map { bucket ->
                val start = bucket * pool.size / 4
                val end = (bucket + 1) * pool.size / 4
                pool[random.nextInt(start, end)]
            }
            used.addAll(frames.map { it.photoId })
            add(WrappedPage(Chapter.Photos, frames))
        }
        addPage(Chapter.Recap, fresh())
    }
    return WrappedStory(edition, gallery, pages, seconds, timedHikes, photoCount, photoLabel)
}
