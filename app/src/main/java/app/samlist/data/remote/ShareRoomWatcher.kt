package app.samlist.data.remote

import app.samlist.data.sync.LivePeer
import app.samlist.util.quietly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder

sealed interface ShareRoomEvent {
    /** Someone else PUT a new encrypted snapshot; pull it. */
    data class SnapshotUpdated(val version: Int, val by: String) : ShareRoomEvent
    data object Revoked : ShareRoomEvent
}

/**
 * Watches `wss://sync.samlist.app/room/s_<roomId>` for `snapshot_updated` / `revoked` pushes while a
 * share-linked list is open (Android twin of Web `ShareLinkService.watchShareRoom`).
 * Uses the same persistent clientId as [ShareLinkClient] PUTs, so the relay never echoes our own saves back.
 */
class ShareRoomWatcher(
    private val httpClient: OkHttpClient,
    private val clientId: String,
    private val baseWsUrl: String = ShareLinkClient.SYNC_WS_BASE
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + app.samlist.data.repository.logFailures)
    private val json = Json { ignoreUnknownKeys = true }

    private val _events = MutableSharedFlow<ShareRoomEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ShareRoomEvent> = _events.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    /** Who else has the list on screen: everyone with the link, with or without an account */
    private val _peers = MutableStateFlow<List<LivePeer>>(emptyList())
    val peers: StateFlow<List<LivePeer>> = _peers.asStateFlow()

    @Volatile private var isEditing = false
    @Volatile private var socket: WebSocket? = null
    @Volatile private var roomId: String? = null
    @Volatile private var displayName: String = "Someone"
    @Volatile private var closed = false
    private var reconnectJob: Job? = null
    private var reconnectDelayMs = INITIAL_RECONNECT_MS

    fun watch(roomId: String, displayName: String) {
        if (this.roomId == roomId && socket != null) return
        stopSocket()
        closed = false
        this.roomId = roomId
        this.displayName = displayName.trim().ifBlank { "Someone" }
        reconnectDelayMs = INITIAL_RECONNECT_MS
        open()
    }

    /** Tells the others who have this list open whether something is being written here */
    fun setEditing(editing: Boolean) {
        if (isEditing == editing) return
        isEditing = editing
        sendPresence()
    }

    private fun sendPresence() {
        socket?.send("""{"type":"presence","editing":$isEditing}""")
    }

    fun close() {
        closed = true
        stopSocket()
        roomId = null
        scope.cancel()
    }

    private fun stopSocket() {
        reconnectJob?.cancel()
        reconnectJob = null
        socket?.let { quietly { it.close(1000, "Leaving list") } }
        socket = null
        _isConnected.value = false
        _peers.value = emptyList()
    }

    private fun open() {
        val room = roomId ?: return
        val name = URLEncoder.encode(displayName, "UTF-8")
        val id = URLEncoder.encode(clientId, "UTF-8")
        val request = Request.Builder()
            .url("$baseWsUrl/room/s_$room?name=$name&clientId=$id")
            .build()
        socket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== socket) return
                _isConnected.value = true
                reconnectDelayMs = INITIAL_RECONNECT_MS
                if (isEditing) sendPresence()
                // Catch up on what was saved before this connection was listening (after a drop, or while it was opening)
                _events.tryEmit(ShareRoomEvent.SnapshotUpdated(version = 0, by = ""))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== socket) return
                parsePeers(text)?.let { _peers.value = it }
                val event = parseEvent(text) ?: return
                _events.tryEmit(event)
                if (event is ShareRoomEvent.Revoked) {
                    closed = true
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (reason == REVOKED_REASON && webSocket === socket) {
                    _events.tryEmit(ShareRoomEvent.Revoked)
                    closed = true
                }
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onDropped(webSocket)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onDropped(webSocket)
            }
        })
    }

    private fun onDropped(webSocket: WebSocket) {
        if (webSocket !== socket) return
        socket = null
        _isConnected.value = false
        _peers.value = emptyList()
        if (closed || roomId == null) return
        val wait = reconnectDelayMs
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(MAX_RECONNECT_MS)
        reconnectJob = scope.launch {
            delay(wait)
            if (!closed && socket == null) open()
        }
    }

    internal fun parseEvent(text: String): ShareRoomEvent? {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        return parseEventObject(obj, clientId)
    }

    internal fun parsePeers(text: String): List<LivePeer>? = runCatching {
        val obj = json.parseToJsonElement(text).jsonObject
        if (obj["type"]?.jsonPrimitive?.contentOrNull != "peers") return null
        obj.getValue("peers").jsonArray.map { it.jsonObject }.map { peer ->
            LivePeer(
                id = peer["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = peer["name"]?.jsonPrimitive?.contentOrNull ?: "Someone",
                isEditing = peer["editing"]?.jsonPrimitive?.booleanOrNull ?: false
            )
        }
    }.getOrNull()

    companion object {
        private const val INITIAL_RECONNECT_MS = 3_000L
        private const val MAX_RECONNECT_MS = 30_000L
        private const val REVOKED_REASON = "Share link revoked"

        internal fun parseEventObject(obj: JsonObject, ownClientId: String): ShareRoomEvent? {
            return when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "snapshot_updated" -> {
                    val sender = obj["clientId"]?.jsonPrimitive?.contentOrNull
                    if (sender != null && sender == ownClientId) return null
                    ShareRoomEvent.SnapshotUpdated(
                        version = obj["version"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                        by = obj["by"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    )
                }
                "revoked" -> ShareRoomEvent.Revoked
                else -> null
            }
        }
    }
}
