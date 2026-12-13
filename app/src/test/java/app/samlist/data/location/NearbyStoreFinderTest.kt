package app.samlist.data.location

import app.samlist.data.model.NoteCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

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

    @Test(expected = IOException::class)
    fun `rejects HTTP 200 XML or HTML error responses cleanly so next mirror is tried`() {
        val xmlError = """
            <?xml version="1.0" encoding="UTF-8"?>
            <html><body><p>Error: runtime error</p></body></html>
        """.trimIndent()

        NearbyStoreFinder().parseOverpassJson(
            rawJson = xmlError,
            originLat = 59.3325,
            originLon = 18.0648,
            category = NoteCategory.GROCERY
        )
    }

    @Test(expected = IOException::class)
    fun `rejects Overpass timeout remark with empty elements so next mirror is tried`() {
        val remarkJson = """
            {
              "elements": [],
              "remark": "runtime error: Query timed out in \"around\" at line 3"
            }
        """.trimIndent()

        NearbyStoreFinder().parseOverpassJson(
            rawJson = remarkJson,
            originLat = 59.3325,
            originLon = 18.0648,
            category = NoteCategory.GROCERY
        )
    }

    @Test
    fun `parses Nominatim fallback JSON and filters by radius`() {
        val nominatimJson = """
            [
              {
                "lat": "59.3330",
                "lon": "18.0650",
                "name": "ICA Supermarket",
                "display_name": "ICA Supermarket, Stockholm, Sweden"
              },
              {
                "lat": "60.5000",
                "lon": "18.0650",
                "name": "Way Too Far Store"
              }
            ]
        """.trimIndent()

        val stores = NearbyStoreFinder().parseNominatimJson(
            rawJson = nominatimJson,
            originLat = 59.3325,
            originLon = 18.0648,
            category = NoteCategory.GROCERY,
            maxRadiusMeters = 3000
        )

        assertEquals(1, stores.size)
        assertEquals("ICA Supermarket", stores[0].name)
    }
}
