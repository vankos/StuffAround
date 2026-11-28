package com.example.googleAttractionsGpx.data.repository

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.json.JSONObject

/**
 * Fetches labels in any language for items whose preferred label is missing.
 * The main nearby queries stay as cheap as before: only the few items that
 * would otherwise show a Q-id are looked up here, in one small request.
 */
internal class WikidataLabelService {

    fun fetchAnyLanguageLabels(itemUrls: List<String>): Map<String, String> {
        val unique = itemUrls
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (unique.isEmpty()) return emptyMap()

        return try {
            parseFallbackLabels(sparqlRequest(buildFallbackQuery(unique)))
        } catch (e: Exception) {
            e.printStackTrace()
            emptyMap()
        }
    }

    private fun sparqlRequest(query: String): String {
        val encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8.toString())
        val body = "query=$encodedQuery&format=json"

        val connection = URL("https://query.wikidata.org/sparql").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("User-Agent", "GoogleAttractionsGpx/1.0")
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        connection.connectTimeout = REQUEST_TIMEOUT_MS
        connection.readTimeout = REQUEST_TIMEOUT_MS
        connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }

        return connection.inputStream.bufferedReader().use { it.readText() }
    }

    companion object {
        private const val REQUEST_TIMEOUT_MS = 10000

        internal fun buildFallbackQueryForTest(itemUrls: List<String>): String =
            buildFallbackQuery(itemUrls)

        internal fun parseFallbackLabelsForTest(body: String): Map<String, String> =
            parseFallbackLabels(body)

        private fun buildFallbackQuery(itemUrls: List<String>): String {
            val values = itemUrls.joinToString(" ") { "<$it>" }
            return """
                SELECT ?item (MIN(?label) AS ?fallbackLabel) WHERE {
                  VALUES ?item { $values }
                  ?item rdfs:label ?label .
                  FILTER(!REGEX(STR(?label), "^Q[0-9]+$"))
                }
                GROUP BY ?item
            """.trimIndent()
        }

        private fun parseFallbackLabels(body: String): Map<String, String> {
            val bindings = JSONObject(body)
                .optJSONObject("results")
                ?.optJSONArray("bindings")
                ?: return emptyMap()

            val labels = mutableMapOf<String, String>()
            for (i in 0 until bindings.length()) {
                val binding = bindings.optJSONObject(i) ?: continue
                val item = binding.optJSONObject("item")?.optString("value").orEmpty()
                val label = binding.optJSONObject("fallbackLabel")?.optString("value").orEmpty()
                if (item.isNotBlank() && label.isNotBlank()) {
                    labels[item] = label
                }
            }
            return labels
        }
    }
}
