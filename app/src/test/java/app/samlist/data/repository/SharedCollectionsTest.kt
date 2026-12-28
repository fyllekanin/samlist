package app.samlist.data.repository

import app.samlist.data.remote.CollectionLinks
import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.sync.FakeDriveRemoteClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several people's phones with one shared collection, each with its own storage, talking to one pretend relay. */
class SharedCollectionsTest {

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

    /** The owner with two phones that both know the shared "Trip" with "Packing", and a guest */
    private suspend fun twoPhones(): Triple<Phone, Phone, Phone> {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val owner = Phone(relay, cloud)
        val second = Phone(relay, cloud)
        val guest = Phone(relay)
        share(owner, guest)
        syncAll(second, owner, second)
        assertEquals(listOf("Packing"), second.inside("Trip"))
        return Triple(owner, second, guest)
    }

    @Test
    fun `a list taken out on one phone without a connection isn't put back by the other`() = runBlocking {
        val (owner, second, guest) = twoPhones()
        owner.offline = true
        owner.repo.moveNotes(listOf(owner.list("Packing").id), null, stopLinks = true)
        owner.offline = false
        // The news that the link stopped gets out before the move itself
        owner.repo.syncShareLinkRecords()
        owner.shared.syncAll()
        second.sync()
        repeat(2) { syncAll(owner, second, guest) }
        for (p in listOf(owner, second, guest)) assertEquals(emptyList<String>(), p.inside("Trip"))
        for (p in listOf(owner, second)) assertEquals(listOf("Packing"), p.loose())
    }

    @Test
    fun `a list taken out and put back stays in, also for the other phone`() = runBlocking {
        val (owner, second, guest) = twoPhones()
        val id = owner.list("Packing").id
        owner.repo.moveNotes(listOf(id), null, stopLinks = true)
        owner.repo.syncShareLinkRecords()
        owner.shared.syncAll()
        // Back again: the cloud has it, the shared collection hasn't heard yet
        owner.relayOffline = true
        owner.repo.moveNotes(listOf(id), owner.colId("Trip"), stopLinks = true)
        second.shared.syncAll()
        owner.relayOffline = false
        repeat(3) { syncAll(second, owner, guest) }
        for (p in listOf(owner, second, guest)) assertEquals(listOf("Packing"), p.inside("Trip"))
    }

    @Test
    fun `what is written in a new list on the second phone survives its real copy coming in`() = runBlocking {
        val (owner, second, guest) = twoPhones()
        owner.addList("Snacks", owner.colId("Trip"), "Chips")
        owner.sync()
        second.shared.syncAll() // the link is faster than the cloud: it comes as a shared list first
        val copy = second.list("Snacks")
        assertTrue(ShareLinkClient.isJoinedNoteId(copy.id))
        second.relayOffline = true
        second.repo.appendItemsToNote(copy.id, listOf("Nuts"))
        second.sync()
        second.relayOffline = false
        assertFalse(ShareLinkClient.isJoinedNoteId(second.list("Snacks").id))
        repeat(2) { syncAll(owner, second, guest) }
        for (p in listOf(owner, second, guest)) for (item in listOf("Chips", "Nuts")) assertTrue(p.list("Snacks").rawMarkdown.contains(item))
    }

    @Test
    fun `the shared copy of your own new list stays until the real one is here`() = runBlocking {
        val (owner, second, _) = twoPhones()
        owner.addList("Snacks", owner.colId("Trip"), "Chips")
        owner.sync()
        second.shared.syncAll()
        second.relayOffline = true
        second.repo.appendItemsToNote(second.list("Snacks").id, listOf("Nuts"))
        second.repo.syncShareLinkRecords() // says it is your own; the cloud's lists haven't been read yet
        assertTrue(second.list("Snacks").rawMarkdown.contains("Nuts"))
    }
}
