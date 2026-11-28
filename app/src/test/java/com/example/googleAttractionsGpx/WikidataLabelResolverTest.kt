package com.example.googleAttractionsGpx

import com.example.googleAttractionsGpx.data.repository.WikidataLabelResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WikidataLabelResolverTest {

    @Test
    fun keepsPreferredLabelWhenPresent() {
        assertEquals(
            "Эрмитаж",
            WikidataLabelResolver.resolve("Эрмитаж", "Hermitage")
        )
    }

    @Test
    fun usesAnyLanguageLabelWhenPreferredIsEntityId() {
        assertEquals(
            "Hermitage",
            WikidataLabelResolver.resolve("Q132783", "Hermitage")
        )
    }

    @Test
    fun usesAnyLanguageLabelWhenPreferredIsBlank() {
        assertEquals(
            "Hermitage",
            WikidataLabelResolver.resolve("  ", "Hermitage")
        )
    }

    @Test
    fun keepsPreferredLabelWhenNoUsableFallbackExists() {
        assertEquals("Q132783", WikidataLabelResolver.resolve("Q132783", null))
        assertEquals("Q132783", WikidataLabelResolver.resolve("Q132783", "Q999999"))
        assertEquals("Q132783", WikidataLabelResolver.resolve("Q132783", "  "))
    }

    @Test
    fun doesNotTreatOrdinaryLabelStartingWithQAsEntityId() {
        assertEquals("Qatar", WikidataLabelResolver.resolve("Qatar", "Катар"))
        assertFalse(WikidataLabelResolver.isEntityId("Qatar"))
        assertTrue(WikidataLabelResolver.isEntityId("Q132783"))
        assertFalse(WikidataLabelResolver.isEntityId("Q132783a"))
    }

    @Test
    fun onlyMissingOrEntityIdLabelsNeedFallback() {
        assertTrue(WikidataLabelResolver.needsFallback(null))
        assertTrue(WikidataLabelResolver.needsFallback("  "))
        assertTrue(WikidataLabelResolver.needsFallback("Q132783"))
        assertFalse(WikidataLabelResolver.needsFallback("Эрмитаж"))
        assertFalse(WikidataLabelResolver.needsFallback("Qatar"))
    }
}
