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
    fun `a deleted list stays deleted when your other phone first hears that it left the collection`() = runBlocking {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val one = Phone(relay, cloud, undoMs = 1)
        val two = Phone(relay, cloud)
        val guest = Phone(relay, FakeDriveRemoteClient("guest-"))
        share(one, guest)
        syncAll(two, one, guest, two)
        assertEquals(listOf("Packing"), two.inside("Trip"))

        one.repo.deleteNote(one.list("Packing").id)
        repeat(200) { if (cloud.trashedIds.isEmpty()) kotlinx.coroutines.delay(20) }
        one.shared.syncAll()
        two.shared.syncAll() // before it has looked in the cloud
        syncAll(two, one, guest)
        for (p in listOf(one, two, guest)) assertFalse(p.live().any { it.title == "Packing" })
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

    @Test
    fun `bringing back a deleted list keeps what your other phone wrote in it meanwhile`() = runBlocking {
        val cloud = FakeDriveRemoteClient("owner-")
        val relay = Relay()
        val one = Phone(relay, cloud)
        val two = Phone(relay, cloud)
        one.addList("Snacks", null, "Chips")
        syncAll(one, two)
        val deleted = one.repo.deleteNote(one.list("Snacks").id)!!
        two.repo.appendItemsToNote(two.list("Snacks").id, listOf("Nuts"))
        two.sync()
        one.repo.restoreNote(deleted)
        syncAll(one, two)
        for (p in listOf(one, two)) assertTrue(p.list("Snacks").rawMarkdown.contains("Nuts"))
    }

    @Test
    fun `what you just wrote reaches the others when you leave`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        guest.relayOffline = true
        guest.repo.appendItemsToNote(guest.list("Packing").id, listOf("Rope"))
        guest.relayOffline = false
        guest.shared.leave(guest.colId("Trip"))
        owner.sync()
        assertTrue(owner.list("Packing").rawMarkdown.contains("Rope"))
    }

    @Test
    fun `taking a list out keeps what the others just changed in it`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        guest.repo.appendItemsToNote(guest.list("Packing").id, listOf("Rope"))
        guest.repo.toggleChecklistItemByTextOrIndex(guest.list("Packing").id, "Tent")
        guest.repo.syncAllShareLinks()
        assertFalse(owner.list("Packing").rawMarkdown.contains("Rope"))
        owner.repo.moveNotes(listOf(owner.list("Packing").id), null, stopLinks = true)
        assertTrue(owner.list("Packing").rawMarkdown.contains("- [x] Tent\n- [ ] Rope"))
    }

    @Test
    fun `an old name your cloud still had doesn't replace a newer one`() = runBlocking {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val one = Phone(relay, cloud)
        val two = Phone(relay, cloud)
        share(one, Phone(relay))
        syncAll(one, two)
        two.relayOffline = true
        one.repo.renameCollection(one.colId("Trip"), "Holiday")
        syncAll(one, two)
        assertTrue(two.inside("Holiday") != null)
        one.repo.renameCollection(one.colId("Holiday"), "Summer")
        one.sync()
        two.relayOffline = false
        two.shared.syncAll()
        syncAll(one, two)
        for (p in listOf(one, two)) assertEquals(listOf("Packing"), p.inside("Summer"))
    }

    @Test
    fun `removed again while the connection fails, it stays removed`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        syncAll(owner, guest)
        val before = guest.list("Packing")
        guest.repo.appendItemsToNote(before.id, listOf("Rope"))
        guest.repo.syncAllShareLinks()
        guest.repo.saveRawMarkdown(before.id, before.title, before.rawMarkdown)
        relay.failNextPut = true
        guest.repo.syncAllShareLinks()
        repeat(2) { syncAll(owner, guest) }
        for (p in listOf(owner, guest)) assertFalse(p.list("Packing").rawMarkdown.contains("Rope"))
    }

    @Test
    fun `an item removed before the list went out and in again doesn't come back from your other phone`() = runBlocking {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val one = Phone(relay, cloud)
        val two = Phone(relay, cloud)
        share(one, Phone(relay))
        one.repo.appendItemsToNote(one.list("Packing").id, listOf("Stove"))
        syncAll(one, two)
        // The other phone hears of the links, but its lists stay as they are
        val list = one.list("Packing")
        one.repo.saveRawMarkdown(list.id, list.title, list.rawMarkdown.replace("\n- [ ] Stove", ""))
        repeat(2) {
            one.cloudSync()
            one.repo.syncAllShareLinks()
        }
        for (col in listOf(null, one.colId("Trip"))) one.repo.moveNotes(listOf(list.id), col, stopLinks = true)
        repeat(2) { one.sync() } // the new link comes once the cloud has the move
        two.repo.syncShareLinkRecords()
        two.repo.syncShareNote(two.list("Packing").id)
        syncAll(one, two)
        for (p in listOf(one, two)) assertFalse(p.list("Packing").rawMarkdown.contains("Stove"))
    }

    @Test
    fun `a new list moved out and straight back in is there for the others at once`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        val list = owner.list("Packing").id
        for (col in listOf(null, owner.colId("Trip"))) owner.repo.moveNotes(listOf(list), col, stopLinks = true)
        repeat(2) { owner.sync() } // nobody else has the app open
        assertTrue(owner.client.getOwnedLink(list) != null)
        repeat(2) { guest.sync() }
        assertEquals(owner.inside("Trip"), guest.inside("Trip"))
    }

    @Test
    fun `one of two links for a list goes, and what was removed through it stays removed`() = runBlocking {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val one = Phone(relay, cloud)
        val two = Phone(relay, cloud)
        val list = one.addList("Packing", null, "Tent", "Stove")
        repeat(2) { one.cloudSync() }
        two.cloudSync()
        one.repo.createOrGetShareLink(list).getOrThrow()
        one.repo.saveRawMarkdown(list, "Packing", one.list("Packing").rawMarkdown.replace("\n- [ ] Stove", ""))
        one.repo.syncShareNote(list)
        val gone = one.client.getOwnedLink(list)!!
        assertTrue(two.repo.rescueFromLink(two.list("Packing").id, gone.roomId, gone.key))
        assertFalse(two.list("Packing").rawMarkdown.contains("Stove"))
    }

    @Test
    fun `a list deleted while your other phone gets a change through its link stays deleted`() = runBlocking {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val one = Phone(relay, cloud, undoMs = 1)
        val two = Phone(relay, cloud)
        val guest = Phone(relay)
        share(one, guest)
        syncAll(one, two, guest)
        guest.repo.appendItemsToNote(guest.list("Packing").id, listOf("Rope"))
        guest.repo.syncShareNote(guest.list("Packing").id)
        two.repo.syncShareNote(two.list("Packing").id) // has it from the link, and wants to put it in the cloud
        assertTrue(two.list("Packing").rawMarkdown.contains("Rope"))
        one.repo.deleteNote(one.list("Packing").id)
        kotlinx.coroutines.delay(100)
        one.cloudSync()
        assertTrue(cloud.listSamlistFiles("").isEmpty())
        syncAll(two, one, guest)
        for (p in listOf(one, two, guest)) assertEquals(emptyList<String>(), p.live().map { it.title })
    }

    @Test
    fun `your other phone, with something unsaved and new to the link, doesn't save over what the cloud has`() = runBlocking {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val one = Phone(relay, cloud)
        val two = Phone(relay, cloud)
        val snacks = one.addList("Snacks", null, "Chips")
        one.repo.createOrGetShareLink(snacks).getOrThrow()
        syncAll(one, two)
        val inCloud = { cloud.files.values.single { it.first.name == "Snacks.md" }.second }
        // An older version, brought by a link that is replaced before it is saved
        one.repo.appendItemsToNote(snacks, listOf("Rope"))
        one.repo.syncShareNote(snacks)
        two.repo.syncShareNote(two.list("Snacks").id)
        one.repo.appendItemsToNote(snacks, listOf("Nuts"))
        one.cloudSync()
        one.repo.resetShareLink(snacks).getOrThrow()
        one.repo.syncShareLinkRecords()
        two.repo.syncShareLinkRecords()
        two.cloudSync()
        for (item in listOf("Rope", "Nuts")) assertTrue(item, inCloud().contains(item) && two.list("Snacks").rawMarkdown.contains(item))
        // Something written on that phone
        one.repo.appendItemsToNote(snacks, listOf("Dates"))
        two.repo.appendItemsToNote(two.list("Snacks").id, listOf("Dip"))
        one.cloudSync()
        one.repo.resetShareLink(snacks).getOrThrow()
        one.repo.syncShareLinkRecords()
        two.repo.syncShareLinkRecords()
        two.cloudSync()
        for (item in listOf("Dates", "Dip")) assertTrue(item, inCloud().contains(item))
    }

    @Test
    fun `taken out without a connection, what others write until the link really stops comes along`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        syncAll(owner, guest)
        owner.relayOffline = true
        owner.repo.moveNotes(listOf(owner.list("Packing").id), null, stopLinks = true)
        guest.repo.appendItemsToNote(guest.list("Packing").id, listOf("Rope"))
        guest.sync()
        owner.relayOffline = false
        syncAll(owner, guest)
        assertTrue(owner.list("Packing").rawMarkdown.contains("Rope"))
        assertEquals(listOf("Packing"), owner.loose())
        assertEquals(emptyList<String>(), guest.live().map { it.title })
    }

    @Test
    fun `your other phone, behind and new to the link, doesn't put its older version in the cloud`() = runBlocking {
        val relay = Relay()
        val cloud = FakeDriveRemoteClient("owner-")
        val one = Phone(relay, cloud)
        val two = Phone(relay, cloud)
        one.addList("Snacks", null, "Chips")
        syncAll(one, two)
        one.repo.appendItemsToNote(one.list("Snacks").id, listOf("Nuts"))
        one.cloudSync()
        one.repo.createOrGetShareLink(one.list("Snacks").id).getOrThrow()
        one.repo.syncShareLinkRecords()
        two.repo.syncShareLinkRecords()
        two.cloudSync()
        assertTrue(cloud.files.values.single { it.first.name == "Snacks.md" }.second.contains("Nuts"))
        assertTrue(two.list("Snacks").rawMarkdown.contains("Nuts"))
    }

    @Test
    fun `what a guest wrote without a connection survives the list being taken out and put back in meanwhile`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        share(owner, guest)
        owner.repo.appendItemsToNote(owner.list("Packing").id, listOf("Stove"))
        syncAll(owner, guest)
        guest.relayOffline = true
        guest.repo.appendItemsToNote(guest.list("Packing").id, listOf("Rope"))
        guest.sync()
        for (col in listOf(null, owner.colId("Trip"))) {
            owner.repo.moveNotes(listOf(owner.list("Packing").id), col, stopLinks = true)
            owner.sync()
        }
        // Removed after that: what the guest had before must not bring it back
        val list = owner.list("Packing")
        owner.repo.saveRawMarkdown(list.id, list.title, list.rawMarkdown.replace("- [ ] Stove\n", "").replace("\n- [ ] Stove", ""))
        owner.sync()
        guest.relayOffline = false
        repeat(3) { syncAll(owner, guest) }
        for (p in listOf(owner, guest)) {
            assertTrue(p.list("Packing").rawMarkdown.contains("Rope"))
            assertFalse(p.list("Packing").rawMarkdown.contains("Stove"))
        }
    }

    @Test
    fun `deleting a list says what it does to the others`() = runBlocking {
        val relay = Relay()
        val owner = Phone(relay, FakeDriveRemoteClient("owner-"))
        val guest = Phone(relay)
        val friend = Phone(relay)
        share(owner, guest)
        val mine = owner.addList("Diary", null, "Secret")
        val linked = owner.addList("Dinner", null, "Pasta")
        owner.sync()
        friend.repo.joinShareLink(owner.repo.createOrGetShareLink(linked).getOrThrow()).getOrThrow()

        suspend fun Phone.asked(id: String) = repo.deleteQuestion(id)!!.let { it.effect to it.collectionTitle }
        assertEquals(NoteRepository.DeleteEffect.ONLY_MINE to null, owner.asked(mine))
        assertEquals(NoteRepository.DeleteEffect.ENDS_SHARING to null, owner.asked(linked))
        assertEquals(NoteRepository.DeleteEffect.LEAVES_COLLECTION to "Trip", owner.asked(owner.list("Packing").id))
        assertEquals(NoteRepository.DeleteEffect.REMOVES_FOR_EVERYONE to "Trip", guest.asked(guest.list("Packing").id))
        assertEquals(NoteRepository.DeleteEffect.LEAVES_LIST to null, friend.asked(friend.list("Dinner").id))
    }
}
