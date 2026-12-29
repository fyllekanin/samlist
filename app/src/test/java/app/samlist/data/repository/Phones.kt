package app.samlist.data.repository

import android.content.SharedPreferences
import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.remote.CollectionLinkStore
import app.samlist.data.remote.DriveApiException
import app.samlist.data.remote.DriveRemoteClient
import app.samlist.data.remote.LocalOnlyDriveSyncGateway
import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.sync.DriveSyncEngine
import app.samlist.data.sync.FakeDriveRemoteClient
import app.samlist.data.sync.FakeTokenProvider
import app.samlist.data.sync.InMemoryCollectionDao
import app.samlist.data.sync.InMemoryNoteDao
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertTrue

/** The relay: rooms with a version, refusing a save that is based on an older one */
internal class Relay : Interceptor {
    private class Room(val iv: String, val ct: String, val version: Int)

    private val rooms = ConcurrentHashMap<String, Room>()
    @Volatile var offline = false
    /** The next save fails on its way */
    @Volatile var failNextPut = false
    /** Something that happens while a room is being fetched, once */
    @Volatile var duringFetch: Pair<String, suspend () -> Unit>? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        if (offline) throw IOException("offline")
        val req = chain.request()
        val id = req.url.pathSegments.last()
        if (failNextPut && req.method == "PUT") {
            failNextPut = false
            throw IOException("no answer")
        }
        duringFetch?.takeIf { it.first == id && req.method == "GET" }?.let { (_, act) ->
            duringFetch = null
            runBlocking { act() }
        }
        val sent = req.body?.takeIf { it.contentLength() > 0 }?.let { Json.parseToJsonElement(Buffer().also(it::writeTo).readUtf8()).jsonObject }
        fun text(name: String) = sent!!.getValue(name).jsonPrimitive.content
        fun answer(code: Int, json: String) = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(json.toResponseBody("application/json".toMediaType())).build()
        return synchronized(this) {
            val room = rooms[id]
            when {
                req.method == "POST" -> {
                    rooms[id] = Room(text("iv"), text("ct"), 1)
                    answer(200, """{"version":1}""")
                }
                room == null -> answer(404, "{}")
                req.method == "GET" -> answer(200, """{"iv":"${room.iv}","ct":"${room.ct}","version":${room.version}}""")
                req.method == "DELETE" -> answer(200, "{}").also { rooms.remove(id) }
                sent!!["baseVersion"]?.jsonPrimitive?.int.let { it != null && it != room.version } ->
                    answer(409, """{"version":${room.version}}""")
                else -> {
                    rooms[id] = Room(text("iv"), text("ct"), room.version + 1)
                    answer(200, """{"version":${room.version + 1}}""")
                }
            }
        }
    }
}

/** One phone. Phones with the same [cloud] belong to the same person. */
internal class Phone(relay: Relay, val cloud: FakeDriveRemoteClient? = null, undoMs: Long = 15_000L) {
    @Volatile var offline = false
    @Volatile var relayOffline = false

    val notes = InMemoryNoteDao()
    val collections = InMemoryCollectionDao()
    val links = CollectionLinkStore(preferences())
    val client = ShareLinkClient(preferences(), OkHttpClient.Builder().addInterceptor { if (offline || relayOffline) throw IOException("offline") else relay.intercept(it) }.build())
    private lateinit var repository: NoteRepository
    private val engine = cloud?.let {
        DriveSyncEngine(
            notes, connection(it), FakeTokenProvider(), collections,
            canUndoDelete = { id -> repository.isDeletePending(id) },
            isSharedByLink = { id -> client.getOwnedLink(id) != null },
            onSavingToCloud = { n -> client.noteSavedToCloud(n.id, n.title, n.rawMarkdown, n.cloudBase) },
            withoutRemovedHere = client::withoutRemovedHere,
            withCloudCopy = { id, title, raw -> repository.withCloudCopy(id, title, raw) },
            isFromLink = { n -> client.isFromLink(n.id, n.title, n.rawMarkdown) }
        )
    }
    val repo = NoteRepository(
        notes, engine ?: LocalOnlyDriveSyncGateway(), collectionDao = collections,
        shareLinkClient = client, collectionLinkStore = links, undoDeleteMs = undoMs
    ).also { repository = it }
    val shared get() = repo.collectionLinks!!

    /** The way to the cloud: one call at a time, and none without a connection */
    private fun connection(cloud: FakeDriveRemoteClient): DriveRemoteClient = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(DriveRemoteClient::class.java)
    ) { _, method, args ->
        if (offline) throw DriveApiException(503, "offline")
        try {
            synchronized(cloud) { method.invoke(cloud, *args.orEmpty()) }
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    } as DriveRemoteClient

    /** Only the cloud, not the links */
    suspend fun cloudSync() = engine!!.syncAll().getOrThrow()

    /** What the app does while it is on screen */
    suspend fun sync() {
        engine?.syncAll()?.let { if (!offline) it.getOrThrow() }
        repo.syncShareLinkRecords()
        shared.syncRecords()
        shared.syncAll()
        repo.syncAllShareLinks()
        engine?.syncAll()?.let { if (!offline) it.getOrThrow() }
    }

    suspend fun addList(title: String, collectionId: String?, vararg items: String): String {
        val id = repo.createNote(NoteType.CHECKLIST, title, collectionId = collectionId).id
        repo.saveStructuredNote(id, title, NoteType.CHECKLIST, NoteColor.DEFAULT, NoteCategory.NONE, "", items.map { ListItem(text = it) })
        return id
    }

    /** Titles of the lists in the collection called [title]; null when there is no such collection */
    suspend fun inside(title: String): List<String>? {
        val col = collections.getAllSnapshot().filter { it.title == title && !it.isDeletedLocally }
        assertTrue("$title is here ${col.size} times", col.size <= 1)
        return col.firstOrNull()?.let { c -> live().filter { it.collectionId == c.id }.map { it.title }.sorted() }
    }

    suspend fun loose() = live().filter { it.collectionId == null }.map { it.title }.sorted()
    suspend fun live() = notes.getAllNotesSnapshot().filterNot { it.isDeletedLocally }
    suspend fun list(title: String) = live().single { it.title == title }
    suspend fun colId(title: String) = collections.getAllSnapshot().single { it.title == title && !it.isDeletedLocally }.id
}

/** The app's settings, in memory */
internal fun preferences(): SharedPreferences {
    val values = ConcurrentHashMap<String, String>()
    val loader = SharedPreferences::class.java.classLoader
    fun <T> fake(type: Class<T>, answer: (String, Array<out Any?>) -> Any?): T =
        type.cast(Proxy.newProxyInstance(loader, arrayOf(type)) { _, method, args -> answer(method.name, args.orEmpty()) })!!
    lateinit var editor: SharedPreferences.Editor
    editor = fake(SharedPreferences.Editor::class.java) { name, args ->
        when (name) {
            "putString" -> editor.also { (args[1] as String?)?.let { v -> values[args[0] as String] = v } ?: values.remove(args[0]) }
            "remove" -> editor.also { values.remove(args[0]) }
            "commit" -> true
            "apply" -> null
            else -> error("$name is not faked")
        }
    }
    return fake(SharedPreferences::class.java) { name, args ->
        when (name) {
            "getString" -> values[args[0]] ?: args[1]
            "edit" -> editor
            else -> error("$name is not faked")
        }
    }
}
