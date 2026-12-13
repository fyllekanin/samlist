package app.samlist.data.location

import app.samlist.data.model.DiscoveredStore
import app.samlist.data.model.NoteCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
private data class OverpassResponse(
    val elements: List<OverpassElement> = emptyList()
)

@Serializable
private data class OverpassElement(
    val lat: Double? = null,
    val lon: Double? = null,
    val center: OverpassCenter? = null,
    val tags: Map<String, String> = emptyMap()
)

@Serializable
private data class OverpassCenter(
    val lat: Double,
    val lon: Double
)

/**
 * Discovers real nearby grocery stores, pharmacies, and hardware stores (ICA, Coop, Willys,
 * Lidl, Hemköp, Apoteket, Clas Ohlson, etc.) using the free OpenStreetMap Overpass API —
 * zero API keys or billing required.
 */
class NearbyStoreFinder(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun findNearbyStores(
        latitude: Double,
        longitude: Double,
        category: NoteCategory,
        radiusMeters: Int = 3000
    ): Result<List<DiscoveredStore>> = withContext(Dispatchers.IO) {
        val query = buildOverpassQuery(latitude, longitude, category, radiusMeters)
        var lastError: Throwable? = null

        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val body = FormBody.Builder()
                    .add("data", query)
                    .build()
                val request = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", "SamlistAndroidApp/0.4 (personal notes & store alerts)")
                    .post(body)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Overpass HTTP ${response.code}")
                    }
                    val raw = response.body?.string().orEmpty()
                    val parsed = parseOverpassJson(raw, latitude, longitude, category)
                    return@withContext Result.success(parsed)
                }
            } catch (e: Exception) {
                lastError = e
            }
        }

        Result.failure(lastError ?: IOException("Could not reach OpenStreetMap Overpass API"))
    }

    internal fun parseOverpassJson(
        rawJson: String,
        originLat: Double,
        originLon: Double,
        category: NoteCategory
    ): List<DiscoveredStore> {
        val response = json.decodeFromString<OverpassResponse>(rawJson)
        val rawStores = response.elements.mapNotNull { element ->
            val lat = element.lat ?: element.center?.lat ?: return@mapNotNull null
            val lon = element.lon ?: element.center?.lon ?: return@mapNotNull null
            val name = element.tags["name"]?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: element.tags["brand"]?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val dist = haversineMeters(originLat, originLon, lat, lon)
            DiscoveredStore(
                name = name,
                category = category,
                latitude = lat,
                longitude = lon,
                distanceMeters = dist
            )
        }.sortedBy { it.distanceMeters }

        // Deduplicate entries that represent the same physical store (same name within 120m)
        val deduplicated = mutableListOf<DiscoveredStore>()
        for (candidate in rawStores) {
            val isDuplicate = deduplicated.any { existing ->
                existing.name.equals(candidate.name, ignoreCase = true) &&
                    haversineMeters(existing.latitude, existing.longitude, candidate.latitude, candidate.longitude) < 120
            }
            if (!isDuplicate) {
                deduplicated += candidate
            }
        }
        return deduplicated.take(25)
    }

    private fun buildOverpassQuery(
        lat: Double,
        lon: Double,
        category: NoteCategory,
        radiusMeters: Int
    ): String {
        val filter = when (category) {
            NoteCategory.GROCERY -> """["shop"~"^(supermarket|grocery|convenience|greengrocer)$"]"""
            NoteCategory.PHARMACY -> """["amenity"="pharmacy"]"""
            NoteCategory.HARDWARE -> """["shop"~"^(doityourself|hardware|garden_centre|trade)$"]"""
            else -> """["shop"~"^(supermarket|grocery|convenience)$"]"""
        }
        val latStr = String.format(Locale.US, "%.6f", lat)
        val lonStr = String.format(Locale.US, "%.6f", lon)
        return """
            [out:json][timeout:18];
            (
              node$filter(around:$radiusMeters,$latStr,$lonStr);
              way$filter(around:$radiusMeters,$latStr,$lonStr);
            );
            out center 40;
        """.trimIndent()
    }

    companion object {
        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )

        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
            val earthRadius = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return (earthRadius * c).roundToInt()
        }
    }
}
