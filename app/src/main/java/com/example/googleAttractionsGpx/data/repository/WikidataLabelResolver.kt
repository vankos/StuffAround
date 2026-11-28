package com.example.googleAttractionsGpx.data.repository

/**
 * The WDQS `wikibase:label` service falls back to the entity ID (for example
 * `Q12345`) when an item has no label in any of the requested languages. Such
 * items get a label in any language from a small follow-up query, and this
 * picks it so waypoints do not show a bare Q-id.
 */
internal object WikidataLabelResolver {

    private val ENTITY_ID = Regex("""^Q[0-9]+$""")

    fun isEntityId(label: String?): Boolean = label != null && ENTITY_ID.matches(label.trim())

    fun needsFallback(label: String?): Boolean = label.isNullOrBlank() || isEntityId(label)

    /**
     * Returns [preferredLabel] unless it is blank or an entity ID, in which case
     * [anyLanguageLabel] is used when it is a real label. Falls back to
     * [preferredLabel] when no usable label exists in any language.
     */
    fun resolve(preferredLabel: String?, anyLanguageLabel: String?): String {
        val preferred = preferredLabel?.trim().orEmpty()
        val fallback = anyLanguageLabel?.trim().orEmpty()
        return if ((preferred.isEmpty() || isEntityId(preferred)) && fallback.isNotEmpty() && !isEntityId(fallback)) {
            fallback
        } else {
            preferred
        }
    }
}
