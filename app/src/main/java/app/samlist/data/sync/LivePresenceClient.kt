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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class LivePeer(
    val id: String,
    val name: String,
    val isEditing: Boolean,
    val focusIndex: Int? = null,
    val focusLine: Int? = null
)

data class RemoteUpdateSignal(
    val byName: String,
    val timestampMs: Long
)

@Serializable
data class LiveOpItem(
    val text: String,
    val checked: Boolean = false
)

@Serializable
data class LiveOp(
    val op: String,
    val index: Int? = null,
    val from: Int? = null,
    val to: Int? = null,
    val text: String? = null,
    /** The text before an edit: how the other device finds the item */
    val was: String? = null,
    val checked: Boolean? = null,
    val title: String? = null,
    val items: List<LiveOpItem>? = null,
    val color: String? = null,
    val category: String? = null,
    val noteType: String? = null,
    val kind: String? = null
)

data class IncomingLiveOp(
    val op: LiveOp,
    val byName: String,
    val clientId: String = "",
    val timestampMs: Long,
    val isReplay: Boolean = false
)

@Serializable
private data class WireMessage(
    val type: String = "",
    val peers: List<WirePeer> = emptyList(),
    val by: String? = null,
    val clientId: String? = null,
    val iv: String? = null,
    val ct: String? = null,
    val ts: Long? = null,
    val seq: Long? = null,
    val replay: Boolean = false
)

@Serializable
private data class WirePeer(
    val id: String = "",
    val name: String = "Someone",
    val editing: Boolean = false,
    val focusIndex: Int? = null,
    val focusLine: Int? = null
)

@Serializable
private data class OutgoingPresence(
    val type: String = "presence",
    val name: String,
    val editing: Boolean,
    val focusIndex: Int? = null,
    val focusLine: Int? = null
)

@Serializable
private data class OutgoingEncryptedOp(
    val type: String = "op",
    val by: String,
    val iv: String,
    val ct: String
)

@Serializable
private data class OutgoingUpdated(
    val type: String = "updated",
    val by: String
)

/**
 * Ephemeral WebSocket presence & E2E-encrypted live-op client for shared Samlist notes.
 *
 * - Room ID: `SHA-256("samlist:room:" + driveFileId).take(32)` (Cloudflare never learns `driveFileId`).
 * - Encryption key: `AES-256-GCM` with `SHA-256("samlist:key:" + driveFileId)`.
 * - Cloudflare Durable Object only sees opaque encrypted blobs & numeric focus indices.
 */
class LivePresenceClient(
    private val baseWsUrl: String = DEFAULT_SYNC_WS_URL,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + app.samlist.data.repository.logFailures)
    private val clientId = UUID.randomUUID().toString()

    private val _peers = MutableStateFlow<List<LivePeer>>(emptyList())
    val peers: StateFlow<List<LivePeer>> = _peers.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _remoteUpdates = MutableSharedFlow<RemoteUpdateSignal>(extraBufferCapacity = 8)
    val remoteUpdates: SharedFlow<RemoteUpdateSignal> = _remoteUpdates.asSharedFlow()

    private val _incomingOps = MutableSharedFlow<IncomingLiveOp>(extraBufferCapacity = 128)
    val incomingOps: SharedFlow<IncomingLiveOp> = _incomingOps.asSharedFlow()

    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var activeDriveFileId: String? = null
    @Volatile
    private var activeDisplayName: String = "Someone"
    @Volatile
    private var currentEditing: Boolean = false
    @Volatile
    private var currentFocusIndex: Int? = null
    @Volatile
    private var currentFocusLine: Int? = null
    @Volatile
    private var isClosedManually: Boolean = false
    @Volatile
    private var lastReceivedSeq: Long = 0L

    private var reconnectJob: Job? = null
    private var reconnectDelayMs: Long = 3_000L

    fun connect(driveFileId: String, displayName: String) {
        val cleanName = displayName.trim().ifBlank { "Someone" }
        if (activeDriveFileId == driveFileId && activeSocket != null) {
            activeDisplayName = cleanName
            return
        }

        disconnectInternal(clearState = false)
        isClosedManually = false
        if (activeDriveFileId != driveFileId) {
            lastReceivedSeq = 0L
        }
        activeDriveFileId = driveFileId
        activeDisplayName = cleanName
        reconnectDelayMs = 3_000L
        openSocket(driveFileId, cleanName)
    }

    fun setPresence(
        editing: Boolean = currentEditing,
        focusIndex: Int? = currentFocusIndex,
        focusLine: Int? = currentFocusLine
    ) {
        currentEditing = editing
        currentFocusIndex = focusIndex
        currentFocusLine = focusLine
        val payload = json.encodeToString(
            OutgoingPresence(
                name = activeDisplayName,
                editing = editing,
                focusIndex = focusIndex,
                focusLine = focusLine
            )
        )
        activeSocket?.send(payload)
    }

    fun setEditing(editing: Boolean) {
        setPresence(editing = editing, focusIndex = currentFocusIndex, focusLine = currentFocusLine)
    }

    fun sendOp(op: LiveOp) {
        val fileId = activeDriveFileId ?: return
        val socket = activeSocket ?: return
        val plaintext = json.encodeToString(op)
        val encrypted = runCatching { encryptPayload(fileId, plaintext) }.getOrNull() ?: return
        val envelope = json.encodeToString(
            OutgoingEncryptedOp(
                by = activeDisplayName,
                iv = encrypted.first,
                ct = encrypted.second
            )
        )
        socket.send(envelope)
    }

    fun notifyUpdated(byName: String = activeDisplayName) {
        val payload = json.encodeToString(
            OutgoingUpdated(by = byName.trim().ifBlank { activeDisplayName })
        )
        activeSocket?.send(payload)
    }

    fun disconnect() {
        isClosedManually = true
        disconnectInternal(clearState = true)
    }

    fun close() {
        disconnect()
        scope.cancel()
    }

    private val socketLock = Any()

    private fun openSocket(driveFileId: String, displayName: String) {
        synchronized(socketLock) {
            if (isClosedManually || activeDriveFileId != driveFileId) return
            val roomHash = deriveRoomHash(driveFileId)
            val encodedName = URLEncoder.encode(displayName, "UTF-8")
            val seqQuery = if (lastReceivedSeq > 0L) "&sinceSeq=$lastReceivedSeq" else ""
            val url = "$baseWsUrl/room/$roomHash?name=$encodedName&clientId=$clientId$seqQuery"
            val request = Request.Builder().url(url).build()

            activeSocket = httpClient.newWebSocket(
                request,
                object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (activeSocket !== webSocket) {
                        webSocket.close(1000, "Stale socket")
                        return
                    }
                    _isConnected.value = true
                    reconnectDelayMs = 3_000L
                    // Re-sync current focus state if user already selected a row before reconnect
                    if (currentEditing || currentFocusIndex != null || currentFocusLine != null) {
                        setPresence(currentEditing, currentFocusIndex, currentFocusLine)
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (activeSocket !== webSocket) return
                    val wire = runCatching { json.decodeFromString<WireMessage>(text) }.getOrNull() ?: return
                    when (wire.type) {
                        "welcome", "ack" -> {
                            wire.seq?.let { s ->
                                if (s > lastReceivedSeq) lastReceivedSeq = s
                            }
                        }
                        "peers" -> {
                            _peers.value = wire.peers.map {
                                LivePeer(
                                    id = it.id,
                                    name = it.name,
                                    isEditing = it.editing,
                                    focusIndex = it.focusIndex,
                                    focusLine = it.focusLine
                                )
                            }
                        }
                        "op" -> {
                            wire.seq?.let { s ->
                                if (s > lastReceivedSeq) lastReceivedSeq = s
                            }
                            val fileId = activeDriveFileId ?: return
                            val iv = wire.iv ?: return
                            val ct = wire.ct ?: return
                            val decrypted = runCatching { decryptPayload(fileId, iv, ct) }.getOrNull() ?: return
                            val op = runCatching { json.decodeFromString<LiveOp>(decrypted) }.getOrNull() ?: return
                            _incomingOps.tryEmit(
                                IncomingLiveOp(
                                    op = op,
                                    byName = wire.by?.takeIf { it.isNotBlank() } ?: "Partner",
                                    clientId = wire.clientId?.takeIf { it.isNotBlank() }
                                        ?: wire.by?.takeIf { it.isNotBlank() }
                                        ?: "partner",
                                    timestampMs = wire.ts ?: System.currentTimeMillis(),
                                    isReplay = wire.replay
                                )
                            )
                        }
                        "updated" -> {
                            _remoteUpdates.tryEmit(
                                RemoteUpdateSignal(
                                    byName = wire.by?.takeIf { it.isNotBlank() } ?: "Collaborator",
                                    timestampMs = wire.ts ?: System.currentTimeMillis()
                                )
                            )
                        }
                        "resync_needed" -> {
                            _remoteUpdates.tryEmit(
                                RemoteUpdateSignal(
                                    byName = "",
                                    timestampMs = System.currentTimeMillis()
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
    }

    private fun handleSocketDrop(dropped: WebSocket) {
        val shouldReconnectFileId: String?
        synchronized(socketLock) {
            // Ignore stale callbacks from an older socket that was already replaced
            if (activeSocket !== dropped) return
            activeSocket = null
            _isConnected.value = false
            _peers.value = emptyList()
            shouldReconnectFileId = if (!isClosedManually && !activeDriveFileId.isNullOrBlank()) {
                activeDriveFileId
            } else {
                null
            }
        }
        if (shouldReconnectFileId != null) {
            scheduleReconnect(shouldReconnectFileId, activeDisplayName)
        }
    }

    private fun scheduleReconnect(driveFileId: String, displayName: String) {
        synchronized(socketLock) {
            reconnectJob?.cancel()
            val jitter = (0..1200).random().toLong()
            val waitMs = reconnectDelayMs + jitter
            reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(20_000L)
            reconnectJob = scope.launch {
                delay(waitMs)
                if (isActive) {
                    synchronized(socketLock) {
                        if (!isClosedManually && activeDriveFileId == driveFileId && activeSocket == null) {
                            openSocket(driveFileId, displayName)
                        }
                    }
                }
            }
        }
    }

    private fun disconnectInternal(clearState: Boolean) {
        synchronized(socketLock) {
            reconnectJob?.cancel()
            reconnectJob = null
            activeSocket?.close(1000, "closed")
            activeSocket = null
            _isConnected.value = false
            _peers.value = emptyList()
        }
        if (clearState) {
            activeDriveFileId = null
            currentEditing = false
            currentFocusIndex = null
            currentFocusLine = null
            lastReceivedSeq = 0L
        }
    }

    companion object {
        val DEFAULT_SYNC_WS_URL: String = app.samlist.data.remote.ShareLinkClient.SYNC_WS_BASE
        private val secureRandom = SecureRandom()

        fun deriveRoomHash(driveFileId: String): String {
            return sha256Hex("samlist:room:$driveFileId").take(32)
        }

        private fun deriveKeyBytes(driveFileId: String): ByteArray {
            return MessageDigest.getInstance("SHA-256")
                .digest("samlist:key:$driveFileId".toByteArray(Charsets.UTF_8))
        }

        fun encryptPayload(driveFileId: String, plaintext: String): Pair<String, String> {
            val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keySpec = SecretKeySpec(deriveKeyBytes(driveFileId), "AES")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val enc = Base64.getEncoder()
            return enc.encodeToString(iv) to enc.encodeToString(ciphertext)
        }

        fun decryptPayload(driveFileId: String, ivBase64: String, ctBase64: String): String {
            val dec = Base64.getDecoder()
            val iv = dec.decode(ivBase64)
            val ciphertext = dec.decode(ctBase64)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keySpec = SecretKeySpec(deriveKeyBytes(driveFileId), "AES")
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
            val plainBytes = cipher.doFinal(ciphertext)
            return String(plainBytes, Charsets.UTF_8)
        }

        internal fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
