package com.hikejournal.app.ui

import com.hikejournal.app.data.SpeciesAssignmentTaxon
import com.hikejournal.app.data.SpeciesRecord
import com.hikejournal.app.data.parseSpeciesList
import org.junit.Assert.assertEquals
import org.junit.Test

class KnownSpeciesAssignmentUiTest {
    @Test
    fun `known species search matches common and scientific names`() {
        val species = listOf(
            species("Gopher tortoise", "Gopherus polyphemus"),
            species("Eastern bluebird", "Sialia sialis"),
        )

        assertEquals(
            listOf("Gopher tortoise"),
            filterKnownSpecies(species, "polyphemus").map { it.commonName },
        )
        assertEquals(
            listOf("Eastern bluebird"),
            filterKnownSpecies(species, "BLUEBIRD").map { it.commonName },
        )
    }

    @Test
    fun `grouped subspecies can be found by common partial or scientific name`() {
        val guide = parseSpeciesList(
            """
            [{"key":"taxon:27137","taxon_id":27137,"common_name":"North American Racer",
              "scientific_name":"Coluber constrictor","rank":"species","encounter_count":3,
              "assignment_taxa":[{"taxon_id":27140,"common_name":"Southern Black Racer",
              "scientific_name":"Coluber constrictor priapus","rank":"subspecies"}]}]
            """.trimIndent(),
        )
        assertEquals(1, guide.size)
        assertEquals(listOf(27140L), filterKnownSpecies(guide, "southern black racer").map { it.taxonId })
        assertEquals(listOf(27137L, 27140L), filterKnownSpecies(guide, "racer").map { it.taxonId })
        assertEquals(listOf(27140L), filterKnownSpecies(guide, "Coluber  priapus").map { it.taxonId })
        assertEquals(listOf(27137L), filterKnownSpecies(guide.map { it.copy(assignmentTaxa = emptyList()) }, "racer")
            .map { it.taxonId })
    }

    @Test
    fun `same exact taxon is shown only once and keeps the full guide record`() {
        val parent = species("North American Racer", "Coluber constrictor").copy(
            taxonId = 27137,
            assignmentTaxa = listOf(SpeciesAssignmentTaxon(
                27140, "Southern Black Racer", "Coluber constrictor priapus", "subspecies", "Reptilia",
            )),
        )
        val full = species("Southern Black Racer", "Coluber constrictor priapus").copy(taxonId = 27140)
        assertEquals(listOf(full), filterKnownSpecies(listOf(parent, full), "southern black racer"))
    }

    private fun species(commonName: String, scientificName: String) = SpeciesRecord(
        key = "scientific:$scientificName",
        taxonId = null,
        commonName = commonName,
        scientificName = scientificName,
        rank = "species",
        iconicTaxonName = "Animalia",
        wikipediaUrl = "",
        wikipediaSummary = "",
        encounterCount = 1,
        hikeCount = 1,
        hikeIds = emptyList(),
        hikeEncounterCounts = emptyMap(),
        hikeCoverUrls = emptyMap(),
        hikeLatestSeen = emptyMap(),
        latestSeen = null,
        coverUrl = "",
    )
}
