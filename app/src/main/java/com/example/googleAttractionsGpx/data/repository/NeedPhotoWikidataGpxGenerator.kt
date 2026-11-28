package com.example.googleAttractionsGpx.data.repository

import com.example.googleAttractionsGpx.domain.models.Coordinates
import com.example.googleAttractionsGpx.domain.models.PointData
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class NeedPhotoWikidataGpxGenerator(
    exclusions: List<String>,
) : GpxGeneratorBase() {

    private val normalizedExclusions = exclusions
        .map(NeedPhotoSettings::normalizeExclusion)
        .filter { it.isNotEmpty() }
        .toSet()

    private val systemLanguage = Locale.getDefault().language

    override fun getData(coordinates: Coordinates, radiusMeters: Int): List<PointData> {
        val response = queryNeedPhotoPlaces(coordinates, radiusMeters / 1000.0) ?: return emptyList()
        return parseNeedPhotoPlaces(response, normalizedExclusions)
    }

    private fun queryNeedPhotoPlaces(coordinates: Coordinates, radiusKm: Double): String? {
        val query = buildSparqlQuery(coordinates, radiusKm, systemLanguage)

        return try {
            sparqlRequest(query, REQUEST_TIMEOUT_MS)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun sparqlRequest(query: String, timeoutMs: Int): String {
        val encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8.toString())
        val url = "https://query.wikidata.org/bigdata/namespace/wdq/sparql?query=$encodedQuery&format=json"

        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "GoogleAttractionsGpx/1.0")
        connection.setRequestProperty("Accept", "application/json")
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        return connection.inputStream.bufferedReader().use { it.readText() }
    }

    private fun parseNeedPhotoPlaces(response: String, exclusions: Set<String>): List<PointData> {
        val bindings = JSONObject(response)
            .optJSONObject("results")
            ?.optJSONArray("bindings")
            ?: return emptyList()

        val places = mutableListOf<NeedPhotoPlace>()
        for (i in 0 until bindings.length()) {
            val binding = bindings.optJSONObject(i) ?: continue
            parsePlace(binding)?.let(places::add)
        }

        // Ancestors are only needed when something can be excluded by them.
        val filtered = if (exclusions.isEmpty()) places else withAncestorTypes(places)
        return filtered
            .filterNot { isExcluded(it.instanceOfLabels, it.instanceOfAncestors, exclusions) }
            .map { it.toPointData() }
    }

    private fun parsePlace(binding: JSONObject): NeedPhotoPlace? {
        val label = binding.optJSONObject("qLabel")?.optString("value").orEmpty().ifBlank { "Unknown" }
        val location = binding.optJSONObject("location")?.optString("value").orEmpty()
        val itemUrl = binding.optJSONObject("q")?.optString("value").orEmpty()
        val instanceOfLabels = binding.optJSONObject("instanceOfLabels")?.optString("value").orEmpty()
        val typeQids = typeQidsFromValue(
            binding.optJSONObject("instanceOfQids")?.optString("value").orEmpty()
        )
        val coordinates = parseWikidataPoint(location) ?: return null

        return NeedPhotoPlace(
            label = label,
            latitude = coordinates.first,
            longitude = coordinates.second,
            itemUrl = itemUrl,
            instanceOfLabels = instanceOfLabels,
            instanceOfAncestors = "",
            typeQids = typeQids,
        )
    }

    private fun parseWikidataPoint(locationValue: String): Pair<Double, Double>? {
        val match = POINT_REGEX.matchEntire(locationValue.trim()) ?: return null
        val longitude = match.groupValues[1].toDoubleOrNull() ?: return null
        val latitude = match.groupValues[2].toDoubleOrNull() ?: return null
        return latitude to longitude
    }

    /**
     * Adds the direct `P279` parents and grandparents of every distinct `P31`
     * type in [places], in one extra request. Two levels cover the usual
     * exclusion hierarchy (`literary award` -> `award`); the full `P279+`
     * closure returns tens of thousands of rows for a dense city and does not
     * finish inside the timeout, which would silently disable the filter.
     *
     * Best effort: when the request fails the places keep their direct types
     * and are filtered by those only.
     */
    private fun withAncestorTypes(places: List<NeedPhotoPlace>): List<NeedPhotoPlace> {
        val types = places.asSequence()
            .flatMap { it.typeQids.asSequence() }
            .distinct()
            .toList()
        if (types.isEmpty()) return places

        val unknown = types.filterNot(ancestorCache::containsKey)
        for (chunk in unknown.chunked(MAX_TYPES_PER_ANCESTOR_REQUEST)) {
            try {
                ancestorCache.putAll(
                    parseAncestors(
                        sparqlRequest(buildAncestorQuery(chunk), ANCESTOR_TIMEOUT_MS),
                        chunk,
                    )
                )
            } catch (e: Exception) {
                e.printStackTrace()
                // Keep the direct types; the filter still works without ancestors.
            }
        }

        return places.map { place ->
            val ancestors = ancestorLabels(place.typeQids)
            if (ancestors.isEmpty()) place else place.copy(instanceOfAncestors = ancestors)
        }
    }

    private fun ancestorLabels(typeQids: List<String>): String {
        return joinAncestorLabels(typeQids) { ancestorCache[it].orEmpty() }
    }

    private fun isExcluded(
        instanceOfLabels: String,
        instanceOfAncestors: String,
        exclusions: Set<String>,
    ): Boolean {
        if (exclusions.isEmpty()) return false
        return matches(instanceOfLabels, exclusions) || matches(instanceOfAncestors, exclusions)
    }

    private fun matches(labels: String, exclusions: Set<String>): Boolean {
        if (labels.isBlank()) return false
        return labels
            .split(",")
            .map(NeedPhotoSettings::normalizeExclusion)
            .any(exclusions::contains)
    }

    private fun NeedPhotoPlace.toPointData(): PointData {
        return toPointData(
            label = label,
            latitude = latitude,
            longitude = longitude,
            itemUrl = itemUrl,
            instanceOfLabels = instanceOfLabels,
        )
    }

    private fun toPointData(
        label: String,
        latitude: Double,
        longitude: Double,
        itemUrl: String,
        instanceOfLabels: String,
    ): PointData {
        val description = buildString {
            append("Needs photo: yes")
            if (instanceOfLabels.isNotBlank()) {
                append("\nInstance of: ")
                append(instanceOfLabels)
            }
            if (itemUrl.isNotBlank()) {
                append("\nWikidata item: ")
                append(itemUrl)
            }
        }

        return PointData(
            coordinates = Coordinates(latitude, longitude),
            name = label,
            description = description,
        )
    }

    private data class NeedPhotoPlace(
        val label: String,
        val latitude: Double,
        val longitude: Double,
        val itemUrl: String,
        val instanceOfLabels: String,
        val instanceOfAncestors: String = "",
        val typeQids: List<String> = emptyList(),
    )

    companion object {
        private val POINT_REGEX = Regex("""Point\(([-\d.]+)\s+([-\d.]+)\)""")

        private const val DEMOLISHED_OR_DESTROYED = "Q56556915"

        private const val REQUEST_TIMEOUT_MS = 15000

        /**
         * Ancestors are an enhancement, so their request is capped instead of
         * sharing the main query's 15 s timeout: a slow WDQS must not turn a
         * nearby search into a minute-long wait. A timeout falls back to the
         * direct types.
         */
        private const val ANCESTOR_TIMEOUT_MS = 10000

        private const val MAX_TYPES_PER_ANCESTOR_REQUEST = 200

        /**
         * `type QID -> P279 ancestor labels`, shared by all need-photo runs in
         * this process. Wikidata classes change slowly and the same types
         * repeat across nearby searches, so only types that were never seen
         * before are queried.
         */
        private val ancestorCache = ConcurrentHashMap<String, List<String>>()

        private fun joinAncestorLabels(
            typeQids: List<String>,
            ancestorsByType: (String) -> List<String>,
        ): String {
            return typeQids.asSequence()
                .flatMap { ancestorsByType(it).asSequence() }
                .distinct()
                .joinToString(", ")
        }

        private fun typeQidsFromValue(value: String): List<String> {
            return value
                .split(' ')
                .map { it.substringAfterLast('/') }
                .filter { it.isNotBlank() }
                .distinct()
        }

        private fun buildAncestorQuery(typeQids: List<String>): String {
            val types = typeQids.joinToString(" ") { "wd:$it" }
            return """
                SELECT DISTINCT ?type ?ancestorLabel WHERE {
                  VALUES ?type { $types }
                  ?type wdt:P279/wdt:P279? ?ancestor .
                  ?ancestor rdfs:label ?ancestorLabel .
                  FILTER(LANG(?ancestorLabel) = "en")
                }
            """.trimIndent()
        }

        /**
         * Parses a [buildAncestorQuery] response into `type QID -> ancestor labels`.
         * Every requested type gets an entry, even an empty one, so the cache can
         * tell "no ancestors" from "never looked up".
         */
        private fun parseAncestors(body: String, requested: List<String>): Map<String, List<String>> {
            val ancestors = requested.associateWith { LinkedHashSet<String>() }
            val bindings = JSONObject(body)
                .optJSONObject("results")
                ?.optJSONArray("bindings")
                ?: return requested.associateWith { emptyList() }

            for (i in 0 until bindings.length()) {
                val binding = bindings.optJSONObject(i) ?: continue
                val typeUri = binding.optJSONObject("type")?.optString("value").orEmpty()
                val label = binding.optJSONObject("ancestorLabel")?.optString("value").orEmpty()
                if (label.isBlank()) continue
                ancestors[typeUri.substringAfterLast('/')]?.add(label)
            }
            return ancestors.mapValues { it.value.toList() }
        }

        internal fun buildSparqlQueryForTest(
            coordinates: Coordinates,
            radiusKm: Double,
            language: String,
        ): String = buildSparqlQuery(coordinates, radiusKm, language)

        // Only P5816 (state of conservation) = demolished/destroyed is excluded.
        // P5817 (state of use), e.g. "decommissioned" (Q11639308), is intentionally not excluded:
        // the structure may still exist and can be photographed.
        private fun buildSparqlQuery(coordinates: Coordinates, radiusKm: Double, language: String): String = """
            SELECT ?q ?qLabel ?location ?image ?desc
                   (GROUP_CONCAT(DISTINCT ?instanceOfLabel; separator=", ") AS ?instanceOfLabels)
                   (GROUP_CONCAT(DISTINCT STR(?instanceOf); separator=" ") AS ?instanceOfQids)
            WHERE {
              {
                SELECT ?q ?location ?image ?desc ?autoLabel (MIN(?anyLabel) AS ?fallbackLabel) WHERE {
                  SERVICE wikibase:around {
                    ?q wdt:P625 ?location .
                    bd:serviceParam wikibase:center "Point(${coordinates.longitude} ${coordinates.latitude})"^^geo:wktLiteral .
                    bd:serviceParam wikibase:radius "$radiusKm"
                  }
                  OPTIONAL { ?q wdt:P18 ?image }
                  OPTIONAL { ?q wdt:P576 ?discontinuedDate }
                  OPTIONAL { ?q wdt:P5816 ?status }
                  FILTER(!BOUND(?discontinuedDate))
                  FILTER(!BOUND(?status) || ?status != wd:$DEMOLISHED_OR_DESTROYED)
                  FILTER (!BOUND(?image))

                  SERVICE wikibase:label {
                    bd:serviceParam wikibase:language "$language,en,[AUTO_LANGUAGE]" .
                    ?q schema:description ?desc .
                    ?q rdfs:label ?autoLabel .
                  }

                  OPTIONAL {
                    ?q rdfs:label ?anyLabel .
                    FILTER(!REGEX(STR(?anyLabel), "^Q[0-9]+$"))
                  }
                }
                GROUP BY ?q ?location ?image ?desc ?autoLabel
              }

              OPTIONAL {
                ?q wdt:P31 ?instanceOf .
                ?instanceOf rdfs:label ?instanceOfLabel .
                FILTER (LANG(?instanceOfLabel) = "en")
              }

              BIND(IF(REGEX(STR(?autoLabel), "^Q[0-9]+$") && BOUND(?fallbackLabel), ?fallbackLabel, ?autoLabel) AS ?qLabel)
            }
            GROUP BY ?q ?qLabel ?location ?image ?desc
            LIMIT 3000
        """.trimIndent()

        internal fun isExcludedForTest(
            instanceOfLabels: String,
            exclusions: List<String>,
            instanceOfAncestors: String = "",
        ): Boolean {
            val generator = NeedPhotoWikidataGpxGenerator(exclusions)
            return generator.isExcluded(
                instanceOfLabels,
                instanceOfAncestors,
                generator.normalizedExclusions,
            )
        }

        internal fun buildAncestorQueryForTest(typeQids: List<String>): String = buildAncestorQuery(typeQids)

        internal fun parseAncestorsForTest(
            body: String,
            requested: List<String>,
        ): Map<String, List<String>> = parseAncestors(body, requested)

        internal fun joinAncestorLabelsForTest(
            typeQids: List<String>,
            ancestorsByType: Map<String, List<String>>,
        ): String = joinAncestorLabels(typeQids) { ancestorsByType[it].orEmpty() }

        internal fun typeQidsFromValueForTest(value: String): List<String> = typeQidsFromValue(value)

        internal fun pointFromRawValuesForTest(
            label: String,
            locationValue: String,
            itemUrl: String,
            instanceOfLabels: String,
        ): PointData? {
            val generator = NeedPhotoWikidataGpxGenerator(emptyList())
            val coordinates = generator.parseWikidataPoint(locationValue) ?: return null
            return generator.toPointData(
                label = label,
                latitude = coordinates.first,
                longitude = coordinates.second,
                itemUrl = itemUrl,
                instanceOfLabels = instanceOfLabels,
            )
        }
    }
}
