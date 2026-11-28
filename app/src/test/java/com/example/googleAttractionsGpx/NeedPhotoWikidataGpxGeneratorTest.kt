package com.example.googleAttractionsGpx

import com.example.googleAttractionsGpx.data.repository.NeedPhotoWikidataGpxGenerator
import com.example.googleAttractionsGpx.domain.models.Coordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeedPhotoWikidataGpxGeneratorTest {

    @Test
    fun excludedCategories_matchIgnoringCaseAndSpaces() {
        assertTrue(
            NeedPhotoWikidataGpxGenerator.isExcludedForTest(
                "Monument, Guest House, Museum",
                listOf(" guest house ", "hotel")
            )
        )
    }

    @Test
    fun excludedCategories_keepNonMatchingObjects() {
        assertFalse(
            NeedPhotoWikidataGpxGenerator.isExcludedForTest(
                "Monument, Museum",
                listOf("hotel", "guest house")
            )
        )
    }

    @Test
    fun excludedCategories_matchParentTypes() {
        assertTrue(
            NeedPhotoWikidataGpxGenerator.isExcludedForTest(
                instanceOfLabels = "literary award",
                exclusions = listOf("award"),
                instanceOfAncestors = "award, planned event",
            )
        )
    }

    @Test
    fun excludedCategories_keepObjectsWhoseParentsAreNotExcluded() {
        assertFalse(
            NeedPhotoWikidataGpxGenerator.isExcludedForTest(
                instanceOfLabels = "literary award",
                exclusions = listOf("hotel", "battle"),
                instanceOfAncestors = "award, planned event",
            )
        )
    }

    @Test
    fun excludedCategories_withoutAncestorsStillMatchDirectTypes() {
        assertTrue(
            NeedPhotoWikidataGpxGenerator.isExcludedForTest(
                instanceOfLabels = "Guest House, Museum",
                exclusions = listOf("guest house"),
            )
        )
    }

    @Test
    fun pointFromRawValues_mapsValidValuesToPointData() {
        val point = NeedPhotoWikidataGpxGenerator.pointFromRawValuesForTest(
            label = "Ancient Gate",
            locationValue = "Point(30.5 50.4)",
            itemUrl = "https://www.wikidata.org/entity/Q1",
            instanceOfLabels = "monument, gate"
        )

        requireNotNull(point)
        assertEquals("Ancient Gate", point.name)
        assertEquals(50.4, point.coordinates.latitude, 0.0)
        assertEquals(30.5, point.coordinates.longitude, 0.0)
        assertTrue(point.description.contains("Needs photo: yes"))
        assertTrue(point.description.contains("monument, gate"))
        assertTrue(point.description.contains("https://www.wikidata.org/entity/Q1"))
    }

    @Test
    fun pointFromRawValues_returnsNullForInvalidCoordinates() {
        val point = NeedPhotoWikidataGpxGenerator.pointFromRawValuesForTest(
            label = "Broken Entry",
            locationValue = "not-a-point",
            itemUrl = "https://www.wikidata.org/entity/Q3",
            instanceOfLabels = "museum"
        )

        assertEquals(null, point)
    }

    @Test
    fun sparqlQuery_filtersDemolishedItemsByEntityUri() {
        val query = NeedPhotoWikidataGpxGenerator.buildSparqlQueryForTest(
            coordinates = Coordinates(39.463333, -0.325833),
            radiusKm = 1.0,
            language = "en"
        )

        assertTrue(query.contains("?status != wd:Q56556915"))
        assertFalse(query.contains("wdt:Q56556915"))
    }

    @Test
    fun sparqlQuery_selectsInstanceOfQidsForAncestorLookup() {
        val query = NeedPhotoWikidataGpxGenerator.buildSparqlQueryForTest(
            coordinates = Coordinates(39.463333, -0.325833),
            radiusKm = 1.0,
            language = "en"
        )

        assertTrue(query.contains("STR(?instanceOf)"))
        assertTrue(query.contains("?instanceOfQids"))
    }

    @Test
    fun sparqlQuery_fallsBackToAnyLanguageLabelWhenPreferredLabelIsEntityId() {
        val query = NeedPhotoWikidataGpxGenerator.buildSparqlQueryForTest(
            coordinates = Coordinates(39.463333, -0.325833),
            radiusKm = 1.0,
            language = "en"
        )

        assertTrue(query.contains("?q rdfs:label ?anyLabel"))
        assertTrue(query.contains("MIN(?anyLabel)"))
        assertTrue(query.contains("""REGEX(STR(?autoLabel), "^Q[0-9]+$")"""))
        assertFalse(query.contains("""STRSTARTS(?autoLabel, "Q")"""))
    }

    @Test
    fun ancestorQuery_walksTwoP279LevelsFromTypeQids() {
        val query = NeedPhotoWikidataGpxGenerator.buildAncestorQueryForTest(
            listOf("Q378427", "Q618779")
        )

        assertTrue(query.contains("VALUES ?type { wd:Q378427 wd:Q618779 }"))
        assertTrue(query.contains("?type wdt:P279/wdt:P279? ?ancestor"))
        assertTrue(query.contains("LANG(?ancestorLabel)"))
    }

    @Test
    fun parseAncestors_groupsLabelsByTypeAndKeepsEmptyEntries() {
        val json = """
            {
              "results": {
                "bindings": [
                  {
                    "type": {"type": "uri", "value": "http://www.wikidata.org/entity/Q378427"},
                    "ancestorLabel": {"type": "literal", "value": "award"}
                  },
                  {
                    "type": {"type": "uri", "value": "http://www.wikidata.org/entity/Q378427"},
                    "ancestorLabel": {"type": "literal", "value": "planned event"}
                  }
                ]
              }
            }
        """.trimIndent()

        val ancestors = NeedPhotoWikidataGpxGenerator.parseAncestorsForTest(
            json,
            listOf("Q378427", "Q618779")
        )

        assertEquals(listOf("award", "planned event"), ancestors["Q378427"])
        assertEquals(emptyList<String>(), ancestors["Q618779"])
    }

    @Test
    fun ancestorLabels_joinDistinctLabelsOfAllTypes() {
        val labels = NeedPhotoWikidataGpxGenerator.joinAncestorLabelsForTest(
            listOf("Q378427", "Q618779"),
            mapOf(
                "Q378427" to listOf("award", "planned event"),
                "Q618779" to listOf("award"),
            )
        )

        assertEquals("award, planned event", labels)
    }

    @Test
    fun typeQids_areExtractedFromEntityUris() {
        val typeQids = NeedPhotoWikidataGpxGenerator.typeQidsFromValueForTest(
            "http://www.wikidata.org/entity/Q12518 http://www.wikidata.org/entity/Q41176"
        )

        assertEquals(listOf("Q12518", "Q41176"), typeQids)
    }
}
