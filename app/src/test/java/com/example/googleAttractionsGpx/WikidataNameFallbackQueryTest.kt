package com.example.googleAttractionsGpx

import com.example.googleAttractionsGpx.data.repository.WikidataAttractionsGpxGenerator
import com.example.googleAttractionsGpx.data.repository.WikipediaArticlesGpxGenerator
import com.example.googleAttractionsGpx.domain.models.Coordinates
import org.junit.Assert.assertTrue
import org.junit.Test

class WikidataNameFallbackQueryTest {

    private val coordinates = Coordinates(52.52, 13.405)

    @Test
    fun wikipediaQuery_selectsAnyLanguageLabelFallback() {
        val query = WikipediaArticlesGpxGenerator.buildSparqlQueryForTest(
            coordinates = coordinates,
            radiusKm = 1.0,
            language = "ru",
        )

        assertFallbackPresent(query)
    }

    @Test
    fun wikidataQuery_selectsAnyLanguageLabelFallback() {
        val query = WikidataAttractionsGpxGenerator.buildSparqlQueryForTest(
            coordinates = coordinates,
            radiusKm = 1.0,
            language = "ru",
        )

        assertFallbackPresent(query)
    }

    private fun assertFallbackPresent(query: String) {
        assertTrue(query.contains("(MIN(?anyLabel) AS ?fallbackLabel)"))
        assertTrue(query.contains("?item rdfs:label ?anyLabel"))
        assertTrue(query.contains("""REGEX(STR(?anyLabel), "^Q[0-9]+$")"""))
        assertTrue(query.contains("wikibase:language \"ru,en,[AUTO_LANGUAGE]\""))
    }
}
