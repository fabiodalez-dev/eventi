package it.fabiodalez.incitta.data

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsappDeliveryTest {
    /** Same configuration as ApiClient.json. */
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; explicitNulls = false; isLenient = true }
    private fun uncertain(data: kotlinx.serialization.json.JsonObject): Boolean = json.decodeFromJsonElement(WhatsappSent.serializer(), data).uncertain

    @Test fun uncertainDeliveryIsReported() {
        assertTrue(uncertain(buildJsonObject { put("challenge_id", "x"); put("delivery", "uncertain") }))
    }

    @Test fun sentDeliveryIsNotUncertain() {
        assertFalse(uncertain(buildJsonObject { put("delivery", "sent") }))
    }

    @Test fun missingDeliveryMeansSentForOlderServers() {
        assertFalse(uncertain(buildJsonObject { put("challenge_id", "x") }))
    }

    @Test fun nonStringDeliveryIsIgnored() {
        assertFalse(uncertain(buildJsonObject { put("delivery", buildJsonObject { put("status", "uncertain") }) }))
        assertFalse(uncertain(buildJsonObject { put("delivery", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("uncertain")) }) }))
        assertFalse(uncertain(buildJsonObject { put("delivery", JsonNull) }))
        assertFalse(uncertain(buildJsonObject { put("delivery", 1) }))
    }
}
