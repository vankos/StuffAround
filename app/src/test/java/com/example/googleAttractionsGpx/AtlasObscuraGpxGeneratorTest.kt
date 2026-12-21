package com.example.googleAttractionsGpx

import com.example.googleAttractionsGpx.data.repository.AtlasObscuraGpxGenerator
import com.example.googleAttractionsGpx.domain.models.Coordinates
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant

class AtlasObscuraGpxGeneratorTest {

    private val tempDir: File = Files.createTempDirectory("atlas-obscura-test").toFile()
    private val cacheFile = File(tempDir, AtlasObscuraGpxGenerator.CACHE_FILE_NAME)
    private val nowMillis = Instant.parse("2026-06-01T00:00:00Z").toEpochMilli()

    private val oldPointsRaw = "[[1,50.001,30.0]]"
    private val newPointsRaw = "[[2,50.002,30.0]]"

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun writeCache(raw: String, savedAtMillis: Long) {
        cacheFile.writeText(raw)
        cacheFile.setLastModified(savedAtMillis)
    }

    private fun generator(download: () -> String) = AtlasObscuraGpxGenerator(
        cacheFile = cacheFile,
        now = { nowMillis },
        download = download,
    )

    private fun neverDownload(): String = throw AssertionError("download must not be called")

    @Test
    fun parsesPointsAndAddsLinkToAtlasObscuraPlacePage() {
        val points = AtlasObscuraGpxGenerator.parsePointsForTest(
            "[[72391,38.08504,-90.15809],[21022,55.94719,-3.189168]]"
        )

        assertEquals(2, points.size)
        assertEquals("Atlas Obscura #72391", points[0].name)
        assertEquals(
            "Atlas Obscura: https://www.atlasobscura.com/places/72391",
            points[0].description,
        )
        assertEquals(38.08504, points[0].coordinates.latitude, 0.0)
        assertEquals(-90.15809, points[0].coordinates.longitude, 0.0)
        assertEquals(
            "Atlas Obscura: https://www.atlasobscura.com/places/21022",
            points[1].description,
        )
    }

    @Test
    fun parsePoints_skipsPointsWithoutRealCoordinates() {
        val points = AtlasObscuraGpxGenerator.parsePointsForTest(
            "[[42048,0.0,0.0],[66341,40.02684,0.0],[46107,0.0,6.52207],[100,50.1,30.2]]"
        )

        assertEquals(listOf("Atlas Obscura #100"), points.map { it.name })
    }

    @Test
    fun distanceMeters_returnsApproximateGreatCircleDistance() {
        val same = AtlasObscuraGpxGenerator.distanceMetersForTest(50.0, 30.0, 50.0, 30.0)
        val oneLatThousandth = AtlasObscuraGpxGenerator.distanceMetersForTest(50.0, 30.0, 50.001, 30.0)

        assertEquals(0.0, same, 1e-6)
        assertEquals(111.2, oneLatThousandth, 0.5)
    }

    @Test
    fun freshCache_isFilteredByRadiusWithoutDownload() {
        writeCache(
            "[[1,50.001,30.0],[2,50.0,30.005],[3,50.01,30.0],[4,49.0,30.0]]",
            savedAtMillis = nowMillis - 10L * 24 * 60 * 60 * 1000,
        )

        val points = generator(::neverDownload).getData(Coordinates(50.0, 30.0), radiusMeters = 1000)

        assertEquals(listOf("Atlas Obscura #1", "Atlas Obscura #2"), points.map { it.name })
        assertEquals(
            "Atlas Obscura: https://www.atlasobscura.com/places/1",
            points.first().description,
        )
    }

    @Test
    fun noCache_downloadsPointsAndStoresThem() {
        val points = generator { newPointsRaw }.getData(Coordinates(50.0, 30.0), radiusMeters = 3000)

        assertEquals(listOf("Atlas Obscura #2"), points.map { it.name })
        assertEquals(newPointsRaw, cacheFile.readText())

        // The stored cache is used on the next run, so the download is not repeated
        val nextRunPoints = generator(::neverDownload).getData(Coordinates(50.0, 30.0), radiusMeters = 3000)
        assertEquals(listOf("Atlas Obscura #2"), nextRunPoints.map { it.name })
    }

    @Test
    fun cacheAtThreeMonthBoundary_isStillFresh() {
        writeCache(oldPointsRaw, savedAtMillis = Instant.parse("2026-03-01T00:00:01Z").toEpochMilli())

        val points = generator(::neverDownload).getData(Coordinates(50.0, 30.0), radiusMeters = 3000)

        assertEquals(listOf("Atlas Obscura #1"), points.map { it.name })
    }

    @Test
    fun cacheOlderThanThreeMonths_isExpiredAndRefreshed() {
        writeCache(oldPointsRaw, savedAtMillis = Instant.parse("2026-03-01T00:00:00Z").toEpochMilli())

        val points = generator { newPointsRaw }.getData(Coordinates(50.0, 30.0), radiusMeters = 3000)

        assertEquals(listOf("Atlas Obscura #2"), points.map { it.name })
        assertEquals(newPointsRaw, cacheFile.readText())
        val nextRunPoints = generator(::neverDownload).getData(Coordinates(50.0, 30.0), radiusMeters = 3000)
        assertEquals(listOf("Atlas Obscura #2"), nextRunPoints.map { it.name })
    }

    @Test
    fun expiredCache_downloadFailure_keepsExistingCache() {
        val expiredAt = Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()
        writeCache(oldPointsRaw, savedAtMillis = expiredAt)

        val points = generator { throw IOException("network is down") }
            .getData(Coordinates(50.0, 30.0), radiusMeters = 3000)

        assertEquals(listOf("Atlas Obscura #1"), points.map { it.name })
        assertEquals(oldPointsRaw, cacheFile.readText())
        assertEquals(expiredAt, cacheFile.lastModified())
    }

    @Test
    fun expiredCache_invalidDownload_keepsExistingCache() {
        val expiredAt = Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()
        for (invalidResponse in listOf("not json", "[]", "{}")) {
            writeCache(oldPointsRaw, savedAtMillis = expiredAt)

            val points = generator { invalidResponse }
                .getData(Coordinates(50.0, 30.0), radiusMeters = 3000)

            assertEquals(listOf("Atlas Obscura #1"), points.map { it.name })
            assertEquals(oldPointsRaw, cacheFile.readText())
        }
    }

    @Test
    fun noCache_downloadFailure_throws() {
        try {
            generator { throw IOException("network is down") }
                .getData(Coordinates(50.0, 30.0), radiusMeters = 3000)
            fail("Expected an exception")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("Atlas Obscura points unavailable"))
            assertTrue(e.message.orEmpty().contains("network is down"))
        }
    }
}
