package com.hikejournal.app.data

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.Locale

enum class CelebrationKind { Identification, Discovery, Rediscovery, Milestone }

data class CelebrationHighlight(
    val value: String,
    val label: String,
)

data class FieldCelebration(
    val id: String,
    val kind: CelebrationKind,
    val eyebrow: String,
    val title: String,
    val detail: String,
    val imageUrls: List<String> = emptyList(),
    val highlights: List<CelebrationHighlight> = emptyList(),
    val badgeTitle: String? = null,
    val badgeProgress: String? = null,
    val actionLabel: String = "Continue",
    val earnedBadgeId: String? = null,
)

internal fun speciesIdentity(taxonId: Long?, scientificName: String, commonName: String): String =
    taxonId?.let { "taxon:$it" }
        ?: scientificName.trim().takeIf(String::isNotBlank)?.lowercase(Locale.US)?.let { "scientific:$it" }
        ?: "common:${commonName.trim().lowercase(Locale.US)}"

private fun SpeciesRecord.identity(): String = speciesIdentity(taxonId, scientificName, commonName)
private fun ReviewCandidate.identity(): String = speciesIdentity(taxonId, scientificName, commonName)

internal fun List<SpeciesRecord>.identificationIdentities(): Set<String> =
    mapTo(mutableSetOf()) { it.identity() }

private fun parseObservedInstant(value: String?): Instant? {
    val raw = value?.trim().orEmpty()
    if (raw.isBlank()) return null
    return try {
        Instant.parse(raw)
    } catch (_: DateTimeParseException) {
        try {
            LocalDate.parse(raw.take(10)).atStartOfDay().toInstant(ZoneOffset.UTC)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

internal fun lifeGroupLabel(iconicTaxonName: String): String = when (iconicTaxonName.lowercase(Locale.US)) {
    "plantae", "plant" -> "plants"
    "aves", "bird" -> "birds"
    "mammalia", "mammal" -> "mammals"
    "insecta", "insect" -> "insects"
    "fungi", "fungus" -> "fungi"
    "reptilia" -> "reptiles"
    "amphibia" -> "amphibians"
    "arachnida" -> "arachnids"
    "actinopterygii" -> "fish"
    "mollusca" -> "mollusks"
    else -> "species"
}

private fun lifeGroupSubject(iconicTaxonName: String): String = when (val group = lifeGroupLabel(iconicTaxonName)) {
    "fungi" -> "fungus"
    "fish", "species" -> group
    else -> group.removeSuffix("s")
}

internal fun ReviewItem.identificationSuggestion(): IdentificationSuggestion? =
    candidates.firstOrNull()?.let { candidate ->
        IdentificationSuggestion(candidate.identity(), lifeGroupLabel(candidate.iconicTaxonName), photo.url)
    }

internal fun ReviewItem.singleIdentificationReveal(): IdentificationReveal? =
    identificationSuggestion()?.let { suggestion ->
        IdentificationReveal(
            id = "recommendation:$id:${suggestion.identity}",
            isBatch = false,
            processedCount = 1,
            suggestions = listOf(suggestion),
        )
    }

fun buildReviewBatchCelebration(
    status: ReviewBatchStatus,
    existingSpecies: List<SpeciesRecord>,
): FieldCelebration? = buildIdentificationCelebration(
    IdentificationReveal(
        id = "batch:${status.jobId}",
        isBatch = true,
        processedCount = status.processedCount,
        suggestions = status.items.mapNotNull(ReviewItem::identificationSuggestion),
        warning = status.warnings.firstOrNull(),
    ),
    existingSpecies,
)

internal fun buildIdentificationCelebration(
    reveal: IdentificationReveal,
    existingSpecies: List<SpeciesRecord>,
): FieldCelebration? {
    if (reveal.processedCount <= 0) return null
    val suggestions = reveal.suggestions.distinctBy { it.identity }
    val known = reveal.knownAtRequest ?: existingSpecies.identificationIdentities()
    val possibleNew = suggestions.filter { it.identity !in known }
    if (!reveal.isBatch && possibleNew.isEmpty()) return null
    val typeCounts = possibleNew.groupingBy { it.group }.eachCount().filterKeys { it != "species" }
    val typeDetail = typeCounts.entries
        .sortedByDescending { it.value }
        .take(2)
        .joinToString(" · ") { (name, count) -> "$count $name" }
    val title = when {
        possibleNew.size == 1 -> "A possible new species"
        possibleNew.isNotEmpty() -> "${possibleNew.size} possible new species"
        suggestions.size == 1 -> "An identification is ready"
        suggestions.isNotEmpty() -> "${suggestions.size} identifications are ready"
        else -> "Identification batch complete"
    }
    val detail = buildString {
        append("Review the suggestions to add confirmed finds to your Field Guide.")
        if (reveal.isBatch && typeDetail.isNotBlank()) append(" New possibilities: $typeDetail.")
        reveal.warning?.let { append(" $it") }
    }
    val imageItems = possibleNew.ifEmpty { suggestions }
    return FieldCelebration(
        id = reveal.id,
        kind = CelebrationKind.Identification,
        eyebrow = "THE FIELD NOTES ARE IN",
        title = title,
        detail = detail,
        imageUrls = imageItems.map { it.photoUrl }.filter(String::isNotBlank).distinct().take(3),
        highlights = listOf(
            CelebrationHighlight(reveal.processedCount.toString(), "photos read"),
            CelebrationHighlight(suggestions.size.toString(), "unique IDs"),
            CelebrationHighlight(possibleNew.size.toString(), "possible new"),
        ),
        actionLabel = if (reveal.isBatch) "Review discoveries" else "Review suggestion",
    )
}

private fun nextFieldGuideBadge(total: Int): TrailBadgeDefinition? = TrailBadgeCatalog
    .filter { it.metric == BadgeMetric.SpeciesCount && it.target > total }
    .minByOrNull { it.target }

private fun unlockedFieldGuideBadge(before: Int, after: Int): TrailBadgeDefinition? = TrailBadgeCatalog
    .filter { it.metric == BadgeMetric.SpeciesCount && before < it.target && after >= it.target }
    .maxByOrNull { it.target }

fun buildConfirmedSpeciesCelebration(
    candidate: ReviewCandidate,
    photo: Photo,
    observedOn: String?,
    existingSpecies: List<SpeciesRecord>,
    alreadyConfirmed: Set<String> = emptySet(),
): FieldCelebration? {
    val identity = candidate.identity()
    if (identity in alreadyConfirmed) return null
    val existing = existingSpecies.firstOrNull { it.identity() == identity }
    if (existing == null) {
        val before = (existingSpecies.identificationIdentities() + alreadyConfirmed).size
        return buildNewSpeciesCelebration(candidate, photo.id, photo.url, before)
    }

    val previous = parseObservedInstant(existing.latestSeen)
    val current = parseObservedInstant(observedOn ?: photo.takenAt ?: photo.createdAt)
    val days = if (previous != null && current != null && current.isAfter(previous)) {
        Duration.between(previous, current).toDays()
    } else {
        0
    }
    if (days < 60) return null
    return FieldCelebration(
        id = "return:${existing.identity()}:${photo.id}",
        kind = CelebrationKind.Rediscovery,
        eyebrow = "WELCOME BACK",
        title = existing.commonName.ifBlank { existing.scientificName },
        detail = "Your first confirmed sighting of this species in $days days.",
        imageUrls = listOf(photo.url.ifBlank { existing.coverUrl }).filter(String::isNotBlank),
        highlights = listOf(
            CelebrationHighlight(days.toString(), "days apart"),
            CelebrationHighlight((existing.encounterCount + 1).toString(), "encounters"),
        ),
    )
}

/**
 * A review session needs its own pre-decision Field Guide, independent of the
 * Species tab's disposable UI/cache. Every successful local decision advances
 * this snapshot immediately, even while the server is still syncing.
 */
internal class ReviewConfirmationCelebrations(
    existingSpecies: List<SpeciesRecord>,
    pendingTaxonIds: Set<Long> = emptySet(),
) {
    private var guide = existingSpecies
    private val confirmed = pendingTaxonIds.filter { it > 0 }.mapTo(mutableSetOf()) { "taxon:$it" }

    fun updateGuide(existingSpecies: List<SpeciesRecord>) {
        guide = existingSpecies
    }

    fun onConfirmed(candidate: ReviewCandidate, item: ReviewItem): FieldCelebration? {
        val celebration = buildConfirmedSpeciesCelebration(
            candidate, item.photo, item.photo.takenAt ?: item.hikeDate, guide, confirmed,
        )
        confirmed.add(candidate.identity())
        return celebration
    }
}

private fun buildNewSpeciesCelebration(
    candidate: ReviewCandidate,
    photoId: String,
    photoUrl: String,
    before: Int,
): FieldCelebration {
    val after = before + 1
    val unlocked = unlockedFieldGuideBadge(before, after)
    val next = nextFieldGuideBadge(after)
    val group = lifeGroupLabel(candidate.iconicTaxonName)
    return FieldCelebration(
        id = "species:${candidate.identity()}:$photoId",
        kind = CelebrationKind.Discovery,
        eyebrow = "NEW TO YOUR FIELD GUIDE",
        title = candidate.commonName.ifBlank { candidate.scientificName.ifBlank { "New species" } },
        detail = "You haven't previously logged this ${lifeGroupSubject(candidate.iconicTaxonName)}. This is its first entry in your Field Guide.",
        imageUrls = listOf(photoUrl).filter(String::isNotBlank),
        highlights = listOf(
            CelebrationHighlight(after.toString(), "species logged"),
            *if (group == "species") emptyArray() else arrayOf(
                CelebrationHighlight(group.replaceFirstChar(Char::titlecase), "life group"),
            ),
        ),
        badgeTitle = unlocked?.title,
        earnedBadgeId = unlocked?.id,
        badgeProgress = when {
            unlocked != null -> unlocked.requirement
            next != null -> "$after / ${next.target.toInt()} · ${next.title}"
            else -> "$after species in your Field Guide"
        },
    )
}

internal fun buildInatUpdateDiscoveryCelebration(
    item: InatUpdateItem,
    existingSpecies: List<SpeciesRecord>,
    accepted: List<InatUpdateTaxon>,
): FieldCelebration? {
    val taxon = item.inat ?: return null
    if (taxon.taxonId <= 0 || taxon.rank.lowercase(Locale.US) !in setOf("species", "subspecies", "variety", "form")) return null
    fun matches(id: Long?, name: String, otherId: Long?, otherName: String): Boolean =
        if (id != null && otherId != null) id == otherId
        else name.isNotBlank() && name.trim().equals(otherName.trim(), ignoreCase = true)
    if (matches(taxon.taxonId, taxon.scientificName, item.local.taxonId, item.local.scientificName)) return null
    if (existingSpecies.any { matches(taxon.taxonId, taxon.scientificName, it.taxonId, it.scientificName) }) return null
    if (accepted.any { matches(taxon.taxonId, taxon.scientificName, it.taxonId, it.scientificName) }) return null
    val extraCount = accepted.distinctBy { it.taxonId }.count { previous ->
        existingSpecies.none { matches(previous.taxonId, previous.scientificName, it.taxonId, it.scientificName) }
    }
    return buildNewSpeciesCelebration(
        ReviewCandidate(taxon.taxonId, taxon.commonName, taxon.scientificName, null),
        item.photoId, item.photoUrl, existingSpecies.distinctBy { it.identity() }.size + extraCount,
    )
}

fun buildKnownSpeciesRediscoveryCelebration(
    species: SpeciesRecord,
    photo: Photo,
): FieldCelebration? = buildConfirmedSpeciesCelebration(
    candidate = ReviewCandidate(
        taxonId = species.taxonId,
        commonName = species.commonName,
        scientificName = species.scientificName,
        confidence = null,
        iconicTaxonName = species.iconicTaxonName,
    ),
    photo = photo,
    observedOn = photo.takenAt ?: photo.createdAt,
    existingSpecies = listOf(species),
)

private fun ordinal(value: Int): String {
    val suffix = if (value % 100 in 11..13) "th" else when (value % 10) {
        1 -> "st"
        2 -> "nd"
        3 -> "rd"
        else -> "th"
    }
    return "$value$suffix"
}

fun buildHikeMilestoneCelebration(
    previousHikes: List<Hike>,
    updatedHikes: List<Hike>,
    savedHike: Hike,
): FieldCelebration? {
    if (savedHike.isStandalone || previousHikes.any { it.id == savedHike.id }) return null
    val before = calculateTrailBadges(previousHikes, emptyList(), emptyList())
    val after = calculateTrailBadges(updatedHikes, emptyList(), emptyList())
    val newlyEarned = after.filter { badge ->
        badge.earned && before.firstOrNull { it.definition.id == badge.definition.id }?.earned != true
    }
    val hikeBadge = newlyEarned
        .filter { it.definition.metric == BadgeMetric.HikeCount }
        .maxByOrNull { it.definition.target }
        ?: return null
    val hikeCount = updatedHikes.count { !it.isStandalone }
    val miles = updatedHikes.filterNot { it.isStandalone }.sumOf { it.distanceMiles ?: 0.0 }
    return FieldCelebration(
        id = "hike:${savedHike.id}:$hikeCount",
        kind = CelebrationKind.Milestone,
        eyebrow = "TRAIL MILESTONE",
        title = if (hikeCount == 1) "First hike logged!" else "${ordinal(hikeCount)} hike logged!",
        detail = "${savedHike.title.ifBlank { "This outing" }} earned a new trail badge.",
        imageUrls = listOf(savedHike.coverUrl).filter(String::isNotBlank),
        highlights = listOf(
            CelebrationHighlight(hikeCount.toString(), "hikes logged"),
            CelebrationHighlight(String.format(Locale.US, "%.1f", miles), "lifetime miles"),
        ),
        badgeTitle = hikeBadge.definition.title,
        earnedBadgeId = hikeBadge.definition.id,
        badgeProgress = hikeBadge.definition.requirement,
    )
}
