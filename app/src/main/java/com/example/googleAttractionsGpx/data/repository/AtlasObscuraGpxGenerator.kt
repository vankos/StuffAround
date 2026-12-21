package com.example.googleAttractionsGpx.data.repository

import android.content.Context
import com.example.googleAttractionsGpx.domain.models.Coordinates
import com.example.googleAttractionsGpx.domain.models.PointData
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Atlas Obscura keeps its whole map in a single list of [id, lat, lng] triples.
 * The list is downloaded once and stored in the app's files dir; later runs only
 * filter the cached points by distance and make no network requests.
 */
class AtlasObscuraGpxGenerator(
    private val cacheFile: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val download: () -> String = ::downloadAtlasPoints,
) : GpxGeneratorBase() {

    constructor(context: Context) : this(File(context.filesDir, CACHE_FILE_NAME))

    override fun getData(coordinates: Coordinates, radiusMeters: Int): List<PointData> =
        loadPoints()
            .filter { point ->
                distanceMeters(
                    coordinates.latitude,
                    coordinates.longitude,
                    point.latitude,
                    point.longitude,
                ) <= radiusMeters
            }
            .map { it.toPointData() }

    private fun loadPoints(): List<AtlasObscuraPoint> {
        val cachedPoints = readCache()
        if (cachedPoints != null && !isExpired(cacheFile.lastModified())) {
            return cachedPoints
        }

        // No cache yet or it is older than 3 months — try to download a fresh copy.
        return try {
            val raw = download()
            val downloadedPoints = parseAtlasPoints(raw)
            if (downloadedPoints.isEmpty()) {
                throw IOException("Atlas Obscura returned no points")
            }
            writeCache(raw)
            downloadedPoints
        } catch (e: Exception) {
            // Download failed: keep the existing cache untouched and use it if present.
            if (cachedPoints != null) {
                cachedPoints
            } else {
                throw IOException("Atlas Obscura points unavailable: ${e.message}", e)
            }
        }
    }

    private fun isExpired(savedAtMillis: Long): Boolean {
        val expiresAtMillis = Instant.ofEpochMilli(savedAtMillis)
            .atZone(ZoneOffset.UTC)
            .plusMonths(CACHE_TTL_MONTHS)
            .toInstant()
            .toEpochMilli()
        return now() >= expiresAtMillis
    }

    private fun readCache(): List<AtlasObscuraPoint>? {
        if (!cacheFile.isFile) return null
        return try {
            parseAtlasPoints(cacheFile.readText()).takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    private fun writeCache(raw: String) {
        val dir = cacheFile.absoluteFile.parentFile
            ?: throw IOException("No directory for Atlas Obscura cache")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Cannot create directory for Atlas Obscura cache")
        }
        // Write to a temp file first so a failed write never corrupts the old cache
        val tmp = File(dir, "${cacheFile.name}.tmp")
        try {
            tmp.writeText(raw)
            Files.move(tmp.toPath(), cacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    companion object {
        const val POINTS_URL = "https://www.atlasobscura.com/aon/map/places/all"
        const val PLACE_URL_PREFIX = "https://www.atlasobscura.com/places/"
        const val CACHE_FILE_NAME = "atlas_obscura_points.json"
        const val CACHE_TTL_MONTHS = 3L
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 60_000

        // Cloudflare on atlasobscura.com answers 403 to short/default User-Agents
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        internal fun parsePointsForTest(raw: String): List<PointData> =
            parseAtlasPoints(raw).map { it.toPointData() }

        internal fun distanceMetersForTest(
            latitude1: Double,
            longitude1: Double,
            latitude2: Double,
            longitude2: Double,
        ): Double = distanceMeters(latitude1, longitude1, latitude2, longitude2)
    }
}

private data class AtlasObscuraPoint(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
)

private fun AtlasObscuraPoint.toPointData() = PointData(
    coordinates = Coordinates(latitude, longitude),
    name = "Atlas Obscura #$id",
    description = "Atlas Obscura: ${AtlasObscuraGpxGenerator.PLACE_URL_PREFIX}$id",
)

/** Parses the map payload: `[[id, lat, lng], ...]`. */
private fun parseAtlasPoints(raw: String): List<AtlasObscuraPoint> {
    val array = JSONArray(raw)
    val points = ArrayList<AtlasObscuraPoint>(array.length())
    for (i in 0 until array.length()) {
        val row = array.optJSONArray(i) ?: continue
        if (row.length() < 3) continue
        val id = row.optLong(0, -1L)
        val latitude = row.optDouble(1, Double.NaN)
        val longitude = row.optDouble(2, Double.NaN)
        if (id <= 0L || latitude.isNaN() || longitude.isNaN()) continue
        // The site's own map skips points without a real position as well
        if (latitude == 0.0 || longitude == 0.0) continue
        points.add(AtlasObscuraPoint(id, latitude, longitude))
    }
    return points
}

private fun downloadAtlasPoints(): String {
    // Android's HttpURLConnection only speaks HTTP/1.1, and Cloudflare on atlasobscura.com
    // answers such requests with 403; OkHttp negotiates HTTP/2 and gets the data.
    val client = OkHttpClient.Builder()
        .connectTimeout(AtlasObscuraGpxGenerator.CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(AtlasObscuraGpxGenerator.READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .build()
    val request = Request.Builder()
        .url(AtlasObscuraGpxGenerator.POINTS_URL)
        .header("User-Agent", AtlasObscuraGpxGenerator.USER_AGENT)
        .header("Accept", "application/json")
        .build()
    client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            throw IOException("Atlas Obscura returned HTTP ${response.code}")
        }
        return response.body?.string()
            ?: throw IOException("Atlas Obscura returned an empty response")
    }
}

private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val earthRadiusMeters = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    return 2 * earthRadiusMeters * asin(sqrt(a.coerceIn(0.0, 1.0)))
}
