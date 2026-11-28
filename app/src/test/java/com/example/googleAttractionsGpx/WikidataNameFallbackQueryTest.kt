package com.example.googleAttractionsGpx

import com.example.googleAttractionsGpx.data.repository.WikidataAttractionsGpxGenerator
import com.example.googleAttractionsGpx.data.repository.WikidataLabelService
import com.example.googleAttractionsGpx.data.repository.WikipediaArticlesGpxGenerator
import com.example.googleAttractionsGpx.domain.models.Coordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WikidataNameFallbackQueryTest {

    private val coordinates = Coordinates(52.52, 13.405)

    @Test
    fun wikipediaMainQuery_doesNotFetchEveryLabel() {
        val query = WikipediaArticlesGpxGenerator.buildSparqlQueryForTest(
            coordinates = coordinates,
            radiusKm = 3.0,
            language = "ru",
        )

        assertFalse(query.contains("?anyLabel"))
        assertTrue(query.contains("SERVICE wikibase:label"))
    }

    @Test
    fun wikidataMainQuery_doesNotFetchEveryLabel() {
        val query = WikidataAttractionsGpxGenerator.buildSparqlQueryForTest(
            coordinates = coordinates,
            radiusKm = 3.0,
            language = "ru",
        )

        assertFalse(query.contains("?anyLabel"))
        assertTrue(query.contains("SERVICE wikibase:label"))
    }

    @Test
    fun fallbackQuery_asksLabelsOnlyForItemsThatNeedThem() {
        val query = WikidataLabelService.buildFallbackQueryForTest(
            listOf(
                "http://www.wikidata.org/entity/Q1",
                "http://www.wikidata.org/entity/Q2",
            )
        )

        assertTrue(
            query.contains(
                "VALUES ?item { <http://www.wikidata.org/entity/Q1> <http://www.wikidata.org/entity/Q2> }"
            )
        )
        assertTrue(query.contains("(MIN(?label) AS ?fallbackLabel)"))
        assertTrue(query.contains("""REGEX(STR(?label), "^Q[0-9]+$")"""))
        assertTrue(query.contains("GROUP BY ?item"))
    }

    @Test
    fun fallbackResponse_mapsItemsToTheirAnyLanguageLabels() {
        val body = """
            {
              "results": {
                "bindings": [
                  {
                    "item": {"type": "uri", "value": "http://www.wikidata.org/entity/Q1"},
                    "fallbackLabel": {"type": "literal", "value": "Estació de la Cadena"}
                  },
                  {
                    "item": {"type": "uri", "value": "http://www.wikidata.org/entity/Q2"},
                    "fallbackLabel": {"type": "literal", "value": "Port America's Cup"}
                  }
                ]
              }
            }
        """.trimIndent()

        val labels = WikidataLabelService.parseFallbackLabelsForTest(body)

        assertEquals("Estació de la Cadena", labels["http://www.wikidata.org/entity/Q1"])
        assertEquals("Port America's Cup", labels["http://www.wikidata.org/entity/Q2"])
    }
}
