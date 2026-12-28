package app.samlist.data.remote

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What this device last synced of a shared collection: lets the next sync tell what changed here. */
@Serializable
data class CollectionLinkBase(
    val title: String,
    val color: String,
    val rooms: List<String>,
    val ownerName: String? = null
)

/**
 * This device's collection links (owned / joined), sync bases and tombstones (Web: `samlist_*_collection_link*`
 * localStorage keys). The records travel between the user's devices in [CollectionLinks.RECORDS_FILE_NAME].
 */
class CollectionLinkStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    private val json = Json { ignoreUnknownKeys = true }

    private val initial = CollectionLinks.parseRecords(prefs.getString(KEY_RECORDS, null))
    private val _owned = MutableStateFlow(initial.owned)
    private val _joined = MutableStateFlow(initial.joined)
    val owned: StateFlow<List<CollectionLinks.Owned>> = _owned.asStateFlow()
    val joined: StateFlow<List<CollectionLinks.Joined>> = _joined.asStateFlow()

    @Volatile
    private var bases: Map<String, CollectionLinkBase> = prefs.getString(KEY_BASES, null)
        ?.let { raw -> runCatching { json.decodeFromString<Map<String, CollectionLinkBase>>(raw) }.getOrNull() }
        .orEmpty()

    @Synchronized
    fun setOwned(next: List<CollectionLinks.Owned>) {
        _owned.value = next
        persist()
    }

    @Synchronized
    fun setJoined(next: List<CollectionLinks.Joined>) {
        _joined.value = next
        persist()
    }

    @Synchronized
    fun updateOwned(roomId: String, change: (CollectionLinks.Owned) -> CollectionLinks.Owned) =
        setOwned(_owned.value.map { if (it.roomId == roomId) change(it).copy(changedAt = System.currentTimeMillis()) else it })

    @Synchronized
    fun updateJoined(roomId: String, change: (CollectionLinks.Joined) -> CollectionLinks.Joined) =
        setJoined(_joined.value.map { if (it.roomId == roomId) change(it).copy(changedAt = System.currentTimeMillis()) else it })

    private fun persist() {
        val set = CollectionLinks.RecordSet(_owned.value, _joined.value, tombstones())
        prefs.edit().putString(KEY_RECORDS, CollectionLinks.serializeRecords(set)).apply()
    }

    fun tombstones(): Map<String, Long> =
        prefs.getString(KEY_TOMBSTONES, null)
            ?.let { raw -> runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrNull() }
            .orEmpty()

    @Synchronized
    fun saveTombstones(map: Map<String, Long>) {
        prefs.edit().putString(KEY_TOMBSTONES, json.encodeToString(map)).apply()
    }

    @Synchronized
    fun addTombstone(roomId: String) = saveTombstones(tombstones() + (roomId to System.currentTimeMillis()))

    fun base(roomId: String): CollectionLinkBase? = bases[roomId]

    @Synchronized
    fun saveBase(roomId: String, base: CollectionLinkBase?) {
        bases = if (base == null) bases - roomId else bases + (roomId to base)
        prefs.edit().putString(KEY_BASES, json.encodeToString(bases)).apply()
    }

    val hasLinks: Boolean get() = _owned.value.isNotEmpty() || _joined.value.any { !it.revoked }

    private companion object {
        const val PREFS_NAME = "samlist_collection_links"
        const val KEY_RECORDS = "records_v1"
        const val KEY_BASES = "bases_v1"
        const val KEY_TOMBSTONES = "tombstones_v1"
    }
}
