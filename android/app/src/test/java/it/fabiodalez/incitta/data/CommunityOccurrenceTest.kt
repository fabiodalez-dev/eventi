package it.fabiodalez.incitta.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommunityOccurrenceTest {
    /** Same configuration as ApiClient.json. */
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; isLenient = true }

    private fun post(occurrence: String?) = json.decodeFromString<CommunityPost>(
        if (occurrence == null) """{"id":1,"intent":"attend"}""" else """{"id":1,"intent":"attend","occurrence":$occurrence}""")

    @Test fun validOccurrenceIsDecoded() {
        val occurrence = post("""{"occurrence_id":12,"event_id":9,"event_slug":"piazza-live","starts_at":"2026-09-04T21:00:00+02:00","title":"Piazza live","extra":true}""").occurrence(json)
        assertEquals(12L, occurrence?.occurrenceId)
        assertEquals("Piazza live", occurrence?.title)
    }

    @Test fun missingOccurrenceIsNull() {
        assertNull(post(null).occurrence(json))
    }

    @Test fun nullOccurrenceIsNull() {
        assertNull(post("null").occurrence(json))
        assertNull(json.decodeFromJsonElement<CommunityPost>(buildJsonObject { put("occurrence", JsonNull) }).occurrence(json))
    }

    @Test fun malformedOccurrenceIsNullWithoutThrowing() {
        assertNull(post("[]").occurrence(json))
        assertNull(post("\"12\"").occurrence(json))
        assertNull(post("""{"title":"Senza identificativi"}""").occurrence(json))
        assertNull(post("""{"occurrence_id":"dodici","event_id":9,"event_slug":"x","starts_at":"2026-09-04T21:00:00+02:00","title":"X"}""").occurrence(json))
    }
}
