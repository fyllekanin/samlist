package app.samlist.data.location

import app.samlist.data.model.DiscoveredStore
import app.samlist.data.model.NoteCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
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
    val elements: List<OverpassElement> = emptyList(),
    val remark: String? = null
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

@Serializable
private data class NominatimPlace(
    val lat: String? = null,
    val lon: String? = null,
    val name: String? = null,
    val display_name: String? = null
)

/**
 * Discovers real nearby grocery stores, pharmacies, and hardware stores (ICA, Coop, Willys,
 * Lidl, Hemköp, Apoteket, Clas Ohlson, etc.) using free OpenStreetMap Overpass mirrors
 * with a Nominatim bounded-box fallback — zero API keys or billing required.
 */
class NearbyStoreFinder(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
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

        // 1. Try fast global Overpass mirrors with strict JSON validation
        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val body = FormBody.Builder()
                    .add("data", query)
                    .build()
                val request = Request.Builder()
                    .url(endpoint)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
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
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Try the next Overpass mirror cleanly
            }
        }

        // 2. Fallback to OpenStreetMap Nominatim bounded search if all Overpass mirrors are busy
        try {
            val nominatimStores = searchNominatimFallback(latitude, longitude, category, radiusMeters)
            return@withContext Result.success(nominatimStores)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fall through to clean user-facing error
        }

        Result.failure(
            IOException(
                "OpenStreetMap is temporarily busy. Please try again in a moment, or tap 'Save here' while at the store."
            )
        )
    }

    internal fun parseOverpassJson(
        rawJson: String,
        originLat: Double,
        originLon: Double,
        category: NoteCategory
    ): List<DiscoveredStore> {
        val trimmed = rawJson.trimStart()
        if (!trimmed.startsWith("{")) {
            throw IOException("Overpass returned non-JSON response")
        }
        val response = json.decodeFromString<OverpassResponse>(trimmed)
        if (response.elements.isEmpty() && !response.remark.isNullOrBlank()) {
            throw IOException("Overpass server error: ${response.remark}")
        }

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
        }
        return sortAndDeduplicate(rawStores)
    }

    internal fun parseNominatimJson(
        rawJson: String,
        originLat: Double,
        originLon: Double,
        category: NoteCategory,
        maxRadiusMeters: Int
    ): List<DiscoveredStore> {
        val trimmed = rawJson.trimStart()
        if (!trimmed.startsWith("[")) {
            throw IOException("Nominatim returned non-JSON response")
        }
        val places = json.decodeFromString<List<NominatimPlace>>(trimmed)
        val rawStores = places.mapNotNull { place ->
            val lat = place.lat?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = place.lon?.toDoubleOrNull() ?: return@mapNotNull null
            val name = place.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: place.display_name?.substringBefore(",")?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val dist = haversineMeters(originLat, originLon, lat, lon)
            if (dist > maxRadiusMeters + 500) return@mapNotNull null
            DiscoveredStore(
                name = name,
                category = category,
                latitude = lat,
                longitude = lon,
                distanceMeters = dist
            )
        }
        return sortAndDeduplicate(rawStores)
    }

    private fun searchNominatimFallback(
        latitude: Double,
        longitude: Double,
        category: NoteCategory,
        radiusMeters: Int
    ): List<DiscoveredStore> {
        val latDelta = radiusMeters / 111_320.0
        val lonDelta = radiusMeters / (111_320.0 * cos(Math.toRadians(latitude)).coerceAtLeast(0.1))
        val west = String.format(Locale.US, "%.5f", longitude - lonDelta)
        val east = String.format(Locale.US, "%.5f", longitude + lonDelta)
        val north = String.format(Locale.US, "%.5f", latitude + latDelta)
        val south = String.format(Locale.US, "%.5f", latitude - latDelta)
        val queryTerm = when (category) {
            NoteCategory.GROCERY -> "supermarket"
            NoteCategory.PHARMACY -> "pharmacy"
            NoteCategory.HARDWARE -> "hardware"
            else -> "supermarket"
        }

        val url = NOMINATIM_ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("q", queryTerm)
            .addQueryParameter("bounded", "1")
            .addQueryParameter("viewbox", "$west,$north,$east,$south")
            .addQueryParameter("limit", "25")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Nominatim HTTP ${response.code}")
            }
            val raw = response.body?.string().orEmpty()
            return parseNominatimJson(raw, latitude, longitude, category, radiusMeters)
        }
    }

    private fun sortAndDeduplicate(rawStores: List<DiscoveredStore>): List<DiscoveredStore> {
        val sorted = rawStores.sortedBy { it.distanceMeters }
        val deduplicated = mutableListOf<DiscoveredStore>()
        for (candidate in sorted) {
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

    internal fun buildOverpassQuery(
        lat: Double,
        lon: Double,
        category: NoteCategory,
        radiusMeters: Int
    ): String {
        val exactFilters = when (category) {
            NoteCategory.GROCERY -> listOf(
                """["shop"="supermarket"]""",
                """["shop"="grocery"]""",
                """["shop"="convenience"]"""
            )
            NoteCategory.PHARMACY -> listOf(
                """["amenity"="pharmacy"]"""
            )
            NoteCategory.HARDWARE -> listOf(
                """["shop"="doityourself"]""",
                """["shop"="hardware"]""",
                """["shop"="garden_centre"]"""
            )
            else -> listOf(
                """["shop"="supermarket"]""",
                """["shop"="convenience"]"""
            )
        }
        // Round to ~110 m precision so exact device GPS coordinates are never transmitted
        val latStr = String.format(Locale.US, "%.3f", lat)
        val lonStr = String.format(Locale.US, "%.3f", lon)
        val clauses = exactFilters.joinToString("\n") { filter ->
            "  node$filter(around:$radiusMeters,$latStr,$lonStr);\n" +
                "  way$filter(around:$radiusMeters,$latStr,$lonStr);"
        }
        return "[out:json][timeout:10];\n(\n$clauses\n);\nout center 40;"
    }

    companion object {
        private const val USER_AGENT = "SamlistAndroidApp/1.3 (https://samlist.app)"
        private const val NOMINATIM_ENDPOINT = "https://nominatim.openstreetmap.org/search"

        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass.openstreetmap.fr/api/interpreter",
            "https://overpass-api.de/api/interpreter",
            "https://overpass.private.coffee/api/interpreter"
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
