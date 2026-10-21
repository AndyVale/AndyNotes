package com.andyvale.notetaking.navigation

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AppDestinationTest {
    @Test
    fun libraryDestination_roundTripsThroughSerialization() {
        val encoded = Json.encodeToString(AppDestination.Library)

        assertEquals(
            AppDestination.Library,
            Json.decodeFromString<AppDestination.Library>(encoded),
        )
    }
}
