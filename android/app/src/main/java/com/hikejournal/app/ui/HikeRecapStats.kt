package com.hikejournal.app.ui

import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.WeatherSnapshot
import com.hikejournal.app.data.isVideo
import com.hikejournal.app.data.lifeGroupLabel
import com.hikejournal.app.data.speciesIdentity
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class RecapWeather(
    val condition: String,
    val temperature: String,
    val details: List<String>,
    val credit: String,
)

internal fun WeatherSnapshot.recapWeather(): RecapWeather? {
    fun Double?.fahrenheit() = this?.takeIf { it.isFinite() }?.let { (it * 1.8 + 32).roundToInt() }
    val low = temperatureMinC.fahrenheit()
    val high = temperatureMaxC.fahrenheit()
    val average = temperatureMeanC.fahrenheit()
    val temperature = when {
        low != null && high != null && low < high -> "$low–$high°F"
        average != null -> "$average°F"
        low != null && low == high -> "$low°F"
        low != null && high == null -> "Low $low°F"
        high != null && low == null -> "High $high°F"
        else -> ""
    }
    val condition = conditionLabel.trim().takeUnless {
        it.equals("Conditions recorded", true) || it.equals("null", true) || it.equals("unknown", true)
    }.orEmpty()
    val details = buildList {
        apparentTemperatureMeanC.fahrenheit()?.let { add("Feels like $it°F") }
        relativeHumidityMeanPercent?.takeIf { it in 0.0..100.0 }?.let { add("${it.roundToInt()}% humidity") }
        windSpeedMeanKph?.takeIf { it.isFinite() && it >= 0 }?.let { add("${(it / 1.609344).roundToInt()} mph wind") }
        precipitationTotalMm?.takeIf { it.isFinite() && it > 0 }?.let {
            val inches = if (it < .254) "<0.01" else String.format(Locale.US, "%.2f", it / 25.4)
            add("$inches in precip.")
        }
        cloudCoverMeanPercent?.takeIf { it in 0.0..100.0 }?.let { add("${it.roundToInt()}% cloud cover") }
    }.take(4)
    if (condition.isEmpty() && temperature.isEmpty() && details.isEmpty()) return null
    val credit = when (provider.lowercase(Locale.US)) {
        "open-meteo", "open_meteo" -> "Weather data from Open-Meteo · CC BY 4.0"
        else -> provider.takeUnless { it.equals("null", true) }.orEmpty()
    }
    return RecapWeather(condition, temperature, details, credit)
}

/** The whole journal entry supplies the numbers, independent of the six selected photo stops. */
internal data class HikeRecapStats(
    val speciesCount: Int,
    val identifiedPhotos: Int,
    val groups: List<Pair<String, Int>>,
    val totals: List<Pair<String, String>>,
)

internal fun hikeRecapStats(hike: Hike, miles: Double): HikeRecapStats {
    val media = hike.photos.filter { it.hikeId == null || it.hikeId == hike.id }.distinctBy { it.id }
    val confirmed = media.filterNot { it.isVideo }.map { photo ->
        photo.species.filter { label ->
            label.status == "confirmed" &&
                (validSpeciesName(label.commonName).isNotEmpty() || validSpeciesName(label.scientificName).isNotEmpty())
        }
    }.filter { it.isNotEmpty() }
    val taxa = confirmed.flatten().groupBy {
        speciesIdentity(it.taxonId, validSpeciesName(it.scientificName), validSpeciesName(it.commonName))
    }

    // The server can roll subspecies into their parent and count non-photo records.
    // Local/paged entries may only have the actual identification labels.
    val speciesCount = hike.speciesCount.takeIf { it > 0 } ?: taxa.size
    val identifiedPhotos = confirmed.size.takeIf { media.size >= hike.photoCount } ?: 0
    val groups: List<Pair<String, Int>> = run {
        if (speciesCount != taxa.size) return@run emptyList()
        val counts = taxa.values.mapNotNull { records ->
            records.firstNotNullOfOrNull { label ->
                lifeGroupLabel(label.iconicTaxonName.trim()).takeUnless { it == "species" }
            }
        }.groupingBy { it }.eachCount()
        if (counts.isEmpty()) return@run emptyList()
        val ordered = counts.toList().sortedByDescending { it.second }
        val visible = if (ordered.size > 4 || counts.values.sum() < speciesCount) ordered.take(3) else ordered
        val remaining = speciesCount - visible.sumOf { it.second }
        if (remaining > 0) visible + ("other species" to remaining) else visible
    }

    val totals = buildList {
        if (miles > 0.0) add(String.format(Locale.US, "%.2f", miles) to "miles")
        hike.durationSeconds?.takeIf { it > 0 }?.let { seconds ->
            add(trailTime(seconds) to "active time")
            if (miles >= .01) {
                val pace = (seconds / miles).roundToLong()
                if (pace > 0) add(String.format(Locale.US, "%d:%02d", pace / 60, pace % 60) to "avg min/mi")
            }
        }
        if (speciesCount > 0) add(countText(speciesCount) to "species")
        val mediaCount = maxOf(hike.photoCount, media.size)
        if (mediaCount > 0) {
            val label = when (media.count { it.isVideo }) {
                0 -> plural(mediaCount, "photo")
                mediaCount -> plural(mediaCount, "video")
                else -> "photos & videos"
            }
            add(countText(mediaCount) to label)
        }
        val marks = hike.fieldMarks.filter { it.hikeId.isBlank() || it.hikeId == hike.id }.distinctBy { it.id }.size
        if (marks > 0) add(countText(marks) to plural(marks, "field mark"))
    }
    return HikeRecapStats(speciesCount, identifiedPhotos, groups, totals)
}
