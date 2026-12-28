package app.samlist.data.repository

import android.content.SharedPreferences
import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.remote.CollectionLinkStore
import app.samlist.data.remote.CollectionLinks
import app.samlist.data.remote.LocalOnlyDriveSyncGateway
import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.sync.DriveSyncEngine
import app.samlist.data.sync.FakeDriveRemoteClient
import app.samlist.data.sync.FakeTokenProvider
import app.samlist.data.sync.InMemoryCollectionDao
import app.samlist.data.sync.InMemoryNoteDao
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap

/** Several people's phones with one shared collection, each with its own storage, talking to one pretend relay. */
class SharedCollectionsTest {

    /** The relay: rooms with a version, refusing a save that is based on an older one */
    private class Relay : Interceptor {
        private class Room(val iv: String, val ct: String, val version: Int)

        private val rooms = ConcurrentHashMap<String, Room>()
        @Volatile var offline = false
        /** Something that happens while a room is being fetched, once */
        @Volatile var duringFetch: Pair<String, suspend () -> Unit>? = null

        override fun intercept(chain: Interceptor.Chain): Response {
            if (offline) throw java.io.IOException("offline")
            val req = chain.request()
            val id = req.url.pathSegments.last()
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
    private class Phone(relay: Relay, val cloud: FakeDriveRemoteClient? = null) {
        val notes = InMemoryNoteDao()
        val collections = InMemoryCollectionDao()
        val links = CollectionLinkStore(preferences())
        val client = ShareLinkClient(preferences(), OkHttpClient.Builder().addInterceptor(relay).build())
        private lateinit var repository: NoteRepository
        private val engine = cloud?.let {
            DriveSyncEngine(
                notes, it, FakeTokenProvider(), collections,
                canUndoDelete = { id -> repository.isDeletePending(id) },
                isSharedByLink = { id -> client.getOwnedLink(id) != null },
                onSavingToCloud = { n -> client.noteSavedToCloud(n.id, n.title, n.rawMarkdown, n.cloudBase) },
                withCloudCopy = { id, title, raw -> repository.withCloudCopy(id, title, raw) }
            )
        }
        val repo = NoteRepository(
            notes, engine ?: LocalOnlyDriveSyncGateway(), collectionDao = collections,
            shareLinkClient = client, collectionLinkStore = links
        ).also { repository = it }
        val shared get() = repo.collectionLinks!!

        /** What the app does while it is on screen */
        suspend fun sync() {
            engine?.syncAll()?.getOrThrow()
            repo.syncShareLinkRecords()
            shared.syncRecords()
            shared.syncAll()
            repo.syncAllShareLinks()
            engine?.syncAll()?.getOrThrow()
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

    private suspend fun syncAll(vararg phones: Phone, times: Int = 2) = repeat(times) { phones.forEach { it.sync() } }

    /** The owner's collection "Trip" with "Packing", opened by [guest] */
    private suspend fun share(owner: Phone, guest: Phone): String {
        val col = owner.repo.createCollection("Trip").id
        owner.addList("Packing", col, "Tent")
        owner.sync()
        val url = owner.shared.createLink(col).getOrThrow()
        guest.shared.join(url).getOrThrow()
        return url
    }

    @Test
    fun `everyone gets every list, also those added later, and edits go both ways`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        assertEquals(listOf("Packing"), guest.inside("Trip"))

        guest.addList("Snacks", guest.colId("Trip"), "Chips")
        owner.addList("Route", owner.colId("Trip"), "Oslo")
        syncAll(owner, guest)
        for (p in listOf(owner, guest)) assertEquals(listOf("Packing", "Route", "Snacks"), p.inside("Trip"))

        guest.repo.appendItemsToNote(guest.list("Packing").id, listOf("Rope"))
        syncAll(guest, owner)
        assertTrue(owner.list("Packing").rawMarkdown.contains("Rope"))
    }

    @Test
    fun `a list taken out by its maker leaves everyone's collection and stays with the maker`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay, FakeDriveRemoteClient("guest-"))
        share(owner, guest)
        guest.sync()
        val snacks = guest.addList("Snacks", guest.colId("Trip"), "Chips")
        syncAll(guest, owner)
        assertEquals(listOf("Packing", "Snacks"), owner.inside("Trip"))

        guest.repo.moveNoteToCollection(snacks, null)
        syncAll(guest, owner)
        assertEquals(listOf("Packing"), owner.inside("Trip"))
        assertEquals(emptyList<String>(), owner.loose())
        assertEquals(listOf("Snacks"), guest.loose())
    }

    @Test
    fun `a phone that doesn't have a list takes it from nobody`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        val packing = owner.list("Packing")
        owner.notes.deleteById(packing.id) // not loaded, as opposed to deleted by somebody
        owner.shared.syncAll()
        guest.sync()
        assertEquals(listOf("Packing"), guest.inside("Trip"))

        syncAll(owner, guest)
        for (p in listOf(owner, guest)) assertEquals(listOf("Packing"), p.inside("Trip"))
    }

    @Test
    fun `lists in a second folder of the same collection stay in it, for everyone`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val cloud = FakeDriveRemoteClient("guest-")
        val guest = Phone(relay, cloud)
        share(owner, guest)
        guest.addList("Snacks", guest.colId("Trip"), "Chips")
        guest.addList("Drinks", guest.colId("Trip"), "Water")
        syncAll(guest, owner)

        // Another device of the guest made its own folder for the collection: now there is a list in each
        val first = cloud.folders.values.single()
        val second = cloud.createCollectionFolder("t", guest.colId("Trip"), "Trip", "default")
        assertTrue(first.id < second.id)
        cloud.files.replaceAll { _, (dto, text) ->
            val folder = if ("Water" in text) second else first
            dto.copy(parents = listOf(folder.id), properties = dto.properties - "samlist_collection_id") to text
        }
        syncAll(guest, owner, times = 3)
        for (p in listOf(owner, guest)) assertEquals(listOf("Drinks", "Packing", "Snacks"), p.inside("Trip"))

        val tablet = Phone(relay, cloud)
        syncAll(tablet, owner, guest)
        for (p in listOf(owner, guest, tablet)) assertEquals(listOf("Drinks", "Packing", "Snacks"), p.inside("Trip"))
    }

    @Test
    fun `leaving takes the collection away for good, and the link opens it again`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val cloud = FakeDriveRemoteClient("guest-")
        val guest = Phone(relay, cloud)
        val url = share(owner, guest)
        guest.sync()
        assertEquals(listOf("Packing"), guest.inside("Trip"))

        guest.shared.leave(guest.colId("Trip"))
        syncAll(guest, owner)
        assertNull(guest.inside("Trip"))
        assertEquals(emptyList<String>(), guest.live().map { it.title })
        assertTrue(cloud.folders.values.all { it.trashed })
        assertEquals(listOf("Packing"), owner.inside("Trip"))

        guest.shared.join(url).getOrThrow()
        syncAll(guest, owner)
        assertEquals(listOf("Packing"), guest.inside("Trip"))
    }

    @Test
    fun `leaving while a sync is under way is not undone by it`() = runBlocking {
        for (where in listOf("index", "list")) {
            val relay = Relay()
            val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
            val guest = Phone(relay, FakeDriveRemoteClient("guest-"))
            share(owner, guest)
            guest.sync()
            owner.addList("Route", owner.colId("Trip"), "Oslo")
            owner.sync()
            val index = guest.links.joined.value.single().roomId
            val room = if (where == "index") index else owner.client.getOwnedLink(owner.list("Route").id)!!.roomId
            relay.duringFetch = room to { guest.shared.leave(guest.colId("Trip")) }
            guest.shared.syncAll()
            syncAll(guest, owner)
            assertNull(where, guest.inside("Trip"))
            assertEquals(where, emptyList<String>(), guest.live().map { it.title })
            assertEquals(where, listOf("Packing", "Route"), owner.inside("Trip"))
        }
    }

    @Test
    fun `when the owner stops sharing, nobody loses their own lists`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay, FakeDriveRemoteClient("guest-"))
        share(owner, guest)
        guest.sync()
        guest.addList("Snacks", guest.colId("Trip"), "Chips")
        syncAll(guest, owner)

        owner.shared.stopSharing(owner.colId("Trip"))
        syncAll(guest, owner)
        assertTrue(guest.links.joined.value.single().revoked)
        // Both keep everything: their own lists, and a copy of the other's to read
        for (p in listOf(owner, guest)) assertEquals(listOf("Packing", "Snacks"), p.inside("Trip"))
        assertTrue(owner.list("Packing").canEdit && guest.list("Snacks").canEdit)
        assertFalse(owner.list("Snacks").canEdit || guest.list("Packing").canEdit)
    }

    @Test
    fun `a second phone of the same person joins in without making anything double`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val cloud = FakeDriveRemoteClient("guest-")
        val phone = Phone(relay, cloud)
        share(owner, phone)
        phone.addList("Snacks", phone.colId("Trip"), "Chips")
        syncAll(phone, owner)
        val tablet = Phone(relay, cloud)
        syncAll(tablet, phone, owner, times = 3)
        for (p in listOf(owner, phone, tablet)) assertEquals(listOf("Packing", "Snacks"), p.inside("Trip"))
        assertEquals(1, cloud.folders.size)

        val index = phone.links.joined.value.single()
        val lists = CollectionLinks.parseManifest(relayText(phone, index.roomId, index.key)).lists
        assertEquals(2, lists.size)
    }

    @Test
    fun `lists added on both sides without a connection all arrive`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        relay.offline = true
        owner.addList("Route", owner.colId("Trip"), "Oslo")
        guest.addList("Snacks", guest.colId("Trip"), "Chips")
        syncAll(owner, guest)
        relay.offline = false
        syncAll(owner, guest, times = 3)
        for (p in listOf(owner, guest)) assertEquals(listOf("Packing", "Route", "Snacks"), p.inside("Trip"))
    }

    private suspend fun relayText(phone: Phone, room: String, key: String): String =
        (phone.client.fetchSnapshot(room, key) as app.samlist.data.remote.ShareFetchResult.Ok).snapshot.rawMarkdown
}

/** The app's settings, in memory */
private fun preferences(): SharedPreferences {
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
