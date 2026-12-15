package com.example.googleAttractionsGpx

import com.example.googleAttractionsGpx.data.repository.OsmPlaceGpxGenerator
import org.junit.Assert.assertEquals
import org.junit.Test

class OsmPlaceGpxGeneratorTest {

    @Test
    fun unnamedPlaceUsesTypeFromDescriptionAsName() {
        val points = OsmPlaceGpxGenerator.parseOverpassJsonForTest(
            """
            {
              "elements": [
                {
                  "type": "node",
                  "lat": 50.4,
                  "lon": 30.5,
                  "tags": {"tourism": "attraction"}
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals(1, points.size)
        assertEquals("Tourism: attraction", points.first().name)
        assertEquals("Tourism: attraction", points.first().description)
    }

    @Test
    fun unnamedPlaceUsesQueriedTypeTagsBeyondTheOriginalFour() {
        val points = OsmPlaceGpxGenerator.parseOverpassJsonForTest(
            """
            {
              "elements": [
                {
                  "type": "node",
                  "lat": 50.4,
                  "lon": 30.5,
                  "tags": {"man_made": "lighthouse"}
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals(1, points.size)
        assertEquals("Man made: lighthouse", points.first().name)
        assertEquals("Man made: lighthouse", points.first().description)
    }

    @Test
    fun unnamedPlaceUsesFirstTypeInPriorityOrderAsName() {
        val points = OsmPlaceGpxGenerator.parseOverpassJsonForTest(
            """
            {
              "elements": [
                {
                  "type": "node",
                  "lat": 50.4,
                  "lon": 30.5,
                  "tags": {"historic": "castle", "tourism": "attraction"}
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals(1, points.size)
        assertEquals("Tourism: attraction", points.first().name)
        assertEquals("Tourism: attraction; Historic: castle", points.first().description)
    }

    @Test
    fun namedPlaceKeepsNameAndTypeDescription() {
        val points = OsmPlaceGpxGenerator.parseOverpassJsonForTest(
            """
            {
              "elements": [
                {
                  "type": "way",
                  "center": {"lat": 50.4, "lon": 30.5},
                  "tags": {
                    "name": "Default Name",
                    "name:en": "English Name",
                    "name:ru": "Русское название",
                    "natural": "volcano",
                    "description": "Smoking crater"
                  }
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals(1, points.size)
        assertEquals("Русское название", points.first().name)
        assertEquals("Natural: volcano; Smoking crater", points.first().description)
    }
}
