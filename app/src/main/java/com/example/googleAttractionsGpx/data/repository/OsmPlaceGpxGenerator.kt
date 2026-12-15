package com.example.googleAttractionsGpx.data.repository

import com.example.googleAttractionsGpx.domain.models.Coordinates
import com.example.googleAttractionsGpx.domain.models.PointData
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class OsmPlaceGpxGenerator : GpxGeneratorBase() {

    override fun getData(coordinates: Coordinates, radiusMeters: Int): List<PointData> {
        val osmPlaces = fetchOverpassAttractions(
            coordinates.latitude,
            coordinates.longitude,
            radiusMeters
        )
        
        return osmPlaces.map { it.toPointData() }
    }

    private fun fetchOverpassAttractions(lat: Double, lon: Double, radius: Int): List<OsmPlace> {
        // Build the Overpass QL query
        val query = """
            [out:json];
            (node["tourism"="attraction"](around:$radius,$lat,$lon);
            way["tourism"="attraction"](around:$radius,$lat,$lon);
            relation["tourism"="attraction"](around:$radius,$lat,$lon);
            nwr["leisure"="park"][~"^name"~"."](around:$radius,$lat,$lon);
            nwr["amenity"="feeding place"](around:$radius,$lat,$lon);
            nwr["landuse"="village_green"](around:$radius,$lat,$lon);
            nwr["man_made"="lighthouse"](around:$radius,$lat,$lon);
            nwr[natural=anthill](around:$radius,$lat,$lon);
            nwr[natural=sinkhole](around:$radius,$lat,$lon);
            nwr[natural=arch](around:$radius,$lat,$lon);
            nwr[natural=bay](around:$radius,$lat,$lon);
            nwr[natural=cape](around:$radius,$lat,$lon);
            nwr[natural=couloir](around:$radius,$lat,$lon);
            nwr[natural=crater](around:$radius,$lat,$lon);
            nwr[natural=dune](around:$radius,$lat,$lon);
            nwr[natural=fumarole](around:$radius,$lat,$lon);
            nwr[natural=geyser](around:$radius,$lat,$lon);
            nwr[natural=glacier](around:$radius,$lat,$lon);
            nwr[natural=hot_spring](around:$radius,$lat,$lon);
            nwr[leisure=nature_reserve](around:$radius,$lat,$lon);
            nwr[boundary=protected_area](around:$radius,$lat,$lon);
            nwr[natural=reef](around:$radius,$lat,$lon);
            nwr[natural=stone](around:$radius,$lat,$lon);
            nwr[natural=termite_mound](around:$radius,$lat,$lon);
            nwr[natural=valley](around:$radius,$lat,$lon);
            nwr[natural=volcano](around:$radius,$lat,$lon);
            nwr[waterway=waterfall](around:$radius,$lat,$lon);
            nwr[tourism=attraction](around:$radius,$lat,$lon);
            nwr[route=foot](around:$radius,$lat,$lon);
            nwr[route=hiking](around:$radius,$lat,$lon);
            nwr[tourism=aquarium](around:$radius,$lat,$lon);
            nwr[attraction=animal](around:$radius,$lat,$lon);
            nwr[historic=archaeological_site](around:$radius,$lat,$lon);
            nwr[historic=battlefield](around:$radius,$lat,$lon);
            nwr[historic=boundary_stone](around:$radius,$lat,$lon);
            nwr[historic=castle](around:$radius,$lat,$lon);
            nwr[historic=city_gate](around:$radius,$lat,$lon);
            nwr[barrier=city_wall](around:$radius,$lat,$lon);
            nwr["abandoned:amenity"="prison_camp"](around:$radius,$lat,$lon);
            nwr[man_made=geoglyph](around:$radius,$lat,$lon);
            nwr[tourism=hanami](around:$radius,$lat,$lon);
            nwr["historic"]
               ["historic"!="memorial"]
               ["historic"!="wayside_shrine"]
               ["historic"!="wayside_cross"](around:$radius,$lat,$lon);
            nwr[attraction=maze](around:$radius,$lat,$lon);
            nwr[geological=outcrop](around:$radius,$lat,$lon);
            nwr[geological=palaeontological_site](around:$radius,$lat,$lon);
            nwr[leisure=bird_hide](around:$radius,$lat,$lon);
            nwr[highway=trailhead](around:$radius,$lat,$lon);
            nwr[tourism=viewpoint](around:$radius,$lat,$lon);
            nwr[tourism=zoo](around:$radius,$lat,$lon);
            nwr["aerialway"]
               ["aerialway"!="pylon"](around:$radius,$lat,$lon);
            nwr[railway=funicular](around:$radius,$lat,$lon);
            nwr[tourism=artwork]
               ["artwork_type"!="statue"]
               ["artwork_type"!="bust"](around:$radius,$lat,$lon);
            );
            out center;
        """.trimIndent()

        val url = URL(OVERPASS_ENDPOINT)

        // Overpass is frequently overloaded and answers with 429/504; retry those requests
        var lastError: Exception? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            try {
                return executeOverpassQuery(url, query)
            } catch (e: Exception) {
                lastError = e
                if (attempt == MAX_ATTEMPTS - 1 || !isRetryable(e)) throw e
                e.printStackTrace()
                Thread.sleep(RETRY_DELAY_MS)
            }
        }
        throw lastError ?: IllegalStateException("Overpass API request failed")
    }

    private fun executeOverpassQuery(url: URL, query: String): List<OsmPlace> {
        // Do a POST request with the query in the request body
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        // Overpass rejects requests with default client User-Agents (e.g. Android's "Dalvik/...")
        // with HTTP 406, so an identifiable app User-Agent is required.
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        // Overpass queries can take up to a minute under load
        connection.readTimeout = READ_TIMEOUT_MS
        connection.connect()

        connection.getOutputStream().use { output ->
            // Overpass interprets "data" param as the query
            val postData = "data=" + URLEncoder.encode(query, "UTF-8")
            output.write(postData.toByteArray(Charsets.UTF_8))
        }

        val responseCode = connection.responseCode
        val response = (if (responseCode == HttpURLConnection.HTTP_OK) connection.inputStream else connection.errorStream)
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
            .orEmpty()

        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw OverpassHttpException(responseCode)
        }

        return parseOverpassJson(response)
    }

    /** Overpass returns 429/5xx when it is too busy; such requests are worth retrying. */
    private fun isRetryable(e: Exception): Boolean = when (e) {
        is OverpassHttpException -> e.responseCode == 429 || e.responseCode in 500..599
        else -> e is IOException
    }

    private class OverpassHttpException(val responseCode: Int) :
        IOException("Overpass API returned HTTP $responseCode")

    /** Parse the JSON response from Overpass to a list of OsmPlace */
    private fun parseOverpassJson(jsonResponse: String): List<OsmPlace> {
        val result = mutableListOf<OsmPlace>()
        val obj = JSONObject(jsonResponse)
        val elements = obj.optJSONArray("elements") ?: return emptyList()

        for (i in 0 until elements.length()) {
            val el = elements.getJSONObject(i)
            val type = el.optString("type") // node, way, relation
            val tags = el.optJSONObject("tags") ?: JSONObject()

            // lat/lon might be "lat","lon" for nodes
            // or "center.lat","center.lon" for ways/relations
            val lat = if (el.has("lat")) el.optDouble("lat", 0.0)
            else el.optJSONObject("center")?.optDouble("lat", 0.0) ?: 0.0
            val lon = if (el.has("lon")) el.optDouble("lon", 0.0)
            else el.optJSONObject("center")?.optDouble("lon", 0.0) ?: 0.0

            val nameRu = tags.optString("name:ru", "")
            val nameEn = tags.optString("name:en", "")
            val nameDefault = tags.optString("name", "")

            // Place type parts are used both in the description and as the name fallback
            val typeParts = PLACE_TYPE_TAGS.mapNotNull { (tag, label) ->
                tags.optString(tag, "")
                    .takeIf { it.isNotBlank() }
                    ?.let { "$label: $it" }
            }

            // Build description from available tags
            val descriptionParts = typeParts.toMutableList()
            val descriptionTag = tags.optString("description", "")
            if (descriptionTag.isNotBlank()) {
                descriptionParts.add(descriptionTag)
            }

            val finalDescription = if (descriptionParts.isNotEmpty()) {
                descriptionParts.joinToString("; ")
            } else {
                "OSM Place"
            }

            // Priority: Russian, then English, then default, then place type
            val name = when {
                nameRu.isNotBlank() -> nameRu
                nameEn.isNotBlank() -> nameEn
                nameDefault.isNotBlank() -> nameDefault
                typeParts.isNotEmpty() -> typeParts.first()
                else -> finalDescription
            }

            if (lat != 0.0 && lon != 0.0 && name.isNotBlank()) {
                result.add(OsmPlace(name, lat, lon, finalDescription))
            }
        }

        return result
    }

    private fun OsmPlace.toPointData() = PointData(
        coordinates = Coordinates(lat, lon),
        name = name,
        description = description,
    )

    private data class OsmPlace(
        val name: String,
        val lat: Double,
        val lon: Double,
        val description: String
    )

    companion object {
        // Order defines which type is used as the name when the place has no name
        val PLACE_TYPE_TAGS = listOf(
            "tourism" to "Tourism",
            "leisure" to "Leisure",
            "historic" to "Historic",
            "natural" to "Natural",
            "amenity" to "Amenity",
            "landuse" to "Land use",
            "man_made" to "Man made",
            "boundary" to "Boundary",
            "waterway" to "Waterway",
            "route" to "Route",
            "attraction" to "Attraction",
            "barrier" to "Barrier",
            "abandoned:amenity" to "Abandoned amenity",
            "geological" to "Geological",
            "aerialway" to "Aerialway",
            "railway" to "Railway",
            "highway" to "Highway",
        )

        internal fun parseOverpassJsonForTest(jsonResponse: String): List<PointData> {
            val generator = OsmPlaceGpxGenerator()
            return generator.parseOverpassJson(jsonResponse).map { point ->
                PointData(
                    coordinates = Coordinates(point.lat, point.lon),
                    name = point.name,
                    description = point.description,
                )
            }
        }

        const val OVERPASS_ENDPOINT = "https://overpass-api.de/api/interpreter"
        const val USER_AGENT = "GoogleAttractionsGpx/1.0 (OSM Overpass)"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 120_000
        const val MAX_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 15_000L
    }
}
