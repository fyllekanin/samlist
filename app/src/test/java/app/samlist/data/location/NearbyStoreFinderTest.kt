package app.samlist.data.location

import app.samlist.data.model.NoteCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyStoreFinderTest {

    @Test
    fun `parses Overpass JSON, sorts nearest-first, and deduplicates node and way for same store`() {
        val sampleJson = """
            {
              "elements": [
                {
                  "type": "node",
                  "lat": 59.3326,
                  "lon": 18.0649,
                  "tags": { "name": "ICA Nära", "shop": "supermarket" }
                },
                {
                  "type": "way",
                  "center": { "lat": 59.3327, "lon": 18.0650 },
                  "tags": { "name": "ICA Nära", "shop": "supermarket" }
                },
                {
                  "type": "node",
                  "lat": 59.3360,
                  "lon": 18.0700,
                  "tags": { "name": "Coop", "shop": "supermarket" }
                },
                {
                  "type": "node",
                  "lat": 59.3300,
                  "lon": 18.0600,
                  "tags": { "shop": "supermarket" }
                }
              ]
            }
        """.trimIndent()

        val finder = NearbyStoreFinder()
        val stores = finder.parseOverpassJson(
            rawJson = sampleJson,
            originLat = 59.3325,
            originLon = 18.0648,
            category = NoteCategory.GROCERY
        )

        assertEquals(2, stores.size)
        assertEquals("ICA Nära", stores[0].name)
        assertEquals("Coop", stores[1].name)
        assertTrue(stores[0].distanceMeters < stores[1].distanceMeters)
        assertEquals(NoteCategory.GROCERY, stores[0].category)
    }
}
