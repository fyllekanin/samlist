package app.samlist.data.sync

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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

data class LivePeer(
    val id: String,
    val name: String,
    val isEditing: Boolean
)

data class RemoteUpdateSignal(
    val byName: String,
    val timestampMs: Long
)

@Serializable
private data class WireMessage(
    val type: String = "",
    val peers: List<WirePeer> = emptyList(),
    val by: String? = null,
    val ts: Long? = null
)

@Serializable
private data class WirePeer(
    val id: String = "",
    val name: String = "Someone",
    val editing: Boolean = false
)

/**
 * Ephemeral WebSocket presence & instant-sync-ping client for shared Samlist notes.
 *
 * Connects to `wss://sync.samlist.app/room/<sha256(driveFileId)>`.
 * Never transmits note text or Google OAuth tokens — only active collaborator presence
 * ("Anna is here" / "Anna is editing…") and lightweight "file updated in Drive" pings.
 */
class LivePresenceClient(
    private val baseWsUrl: String = DEFAULT_SYNC_WS_URL,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clientId = UUID.randomUUID().toString()

    private val _peers = MutableStateFlow<List<LivePeer>>(emptyList())
    val peers: StateFlow<List<LivePeer>> = _peers.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _remoteUpdates = MutableSharedFlow<RemoteUpdateSignal>(extraBufferCapacity = 8)
    val remoteUpdates: SharedFlow<RemoteUpdateSignal> = _remoteUpdates.asSharedFlow()

    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var activeDriveFileId: String? = null
    @Volatile
    private var activeDisplayName: String = "Someone"
    @Volatile
    private var isClosedManually: Boolean = false

    private var reconnectJob: Job? = null
    private var reconnectDelayMs: Long = 3_000L

    fun connect(driveFileId: String, displayName: String) {
        val cleanName = displayName.trim().ifBlank { "Someone" }
        if (activeDriveFileId == driveFileId && activeSocket != null) return

        disconnectInternal(clearState = false)
        isClosedManually = false
        activeDriveFileId = driveFileId
        activeDisplayName = cleanName
        reconnectDelayMs = 3_000L
        openSocket(driveFileId, cleanName)
    }

    fun setEditing(editing: Boolean) {
        val safeName = escapeJson(activeDisplayName)
        activeSocket?.send("""{"type":"presence","name":"$safeName","editing":$editing}""")
    }

    fun notifyUpdated(byName: String = activeDisplayName) {
        val safeName = escapeJson(byName.trim().ifBlank { activeDisplayName })
        activeSocket?.send("""{"type":"updated","by":"$safeName"}""")
    }

    fun disconnect() {
        isClosedManually = true
        disconnectInternal(clearState = true)
    }

    fun close() {
        disconnect()
        scope.cancel()
    }

    private fun openSocket(driveFileId: String, displayName: String) {
        val roomHash = sha256Hex(driveFileId).take(32)
        val encodedName = URLEncoder.encode(displayName, "UTF-8")
        val url = "$baseWsUrl/room/$roomHash?name=$encodedName&clientId=$clientId"
        val request = Request.Builder().url(url).build()

        activeSocket = httpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _isConnected.value = true
                    reconnectDelayMs = 3_000L
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val wire = runCatching { json.decodeFromString<WireMessage>(text) }.getOrNull() ?: return
                    when (wire.type) {
                        "peers" -> {
                            _peers.value = wire.peers.map {
                                LivePeer(id = it.id, name = it.name, isEditing = it.editing)
                            }
                        }
                        "updated" -> {
                            _remoteUpdates.tryEmit(
                                RemoteUpdateSignal(
                                    byName = wire.by?.takeIf { it.isNotBlank() } ?: "Collaborator",
                                    timestampMs = wire.ts ?: System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleSocketDrop(webSocket)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handleSocketDrop(webSocket)
                }
            }
        )
    }

    private fun handleSocketDrop(dropped: WebSocket) {
        if (activeSocket === dropped) {
            activeSocket = null
        }
        _isConnected.value = false
        _peers.value = emptyList()

        val fileId = activeDriveFileId
        if (!isClosedManually && !fileId.isNullOrBlank()) {
            scheduleReconnect(fileId, activeDisplayName)
        }
    }

    private fun scheduleReconnect(driveFileId: String, displayName: String) {
        reconnectJob?.cancel()
        val waitMs = reconnectDelayMs
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(20_000L)
        reconnectJob = scope.launch {
            delay(waitMs)
            if (isActive && !isClosedManually && activeDriveFileId == driveFileId && activeSocket == null) {
                openSocket(driveFileId, displayName)
            }
        }
    }

    private fun disconnectInternal(clearState: Boolean) {
        reconnectJob?.cancel()
        reconnectJob = null
        activeSocket?.close(1000, "closed")
        activeSocket = null
        _isConnected.value = false
        _peers.value = emptyList()
        if (clearState) {
            activeDriveFileId = null
        }
    }

    companion object {
        const val DEFAULT_SYNC_WS_URL = "wss://sync.samlist.app"

        internal fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun escapeJson(value: String): String {
            return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ")
        }
    }
}
