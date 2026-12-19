package app.samlist.data.repository

import app.samlist.data.local.CollectionDao
import app.samlist.data.local.CollectionEntity
import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.model.NoteColor
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.remote.CollectionLinkBase
import app.samlist.data.remote.DriveSyncGateway
import app.samlist.data.remote.CollectionLinkStore
import app.samlist.data.remote.CollectionLinks
import app.samlist.data.remote.ShareFetchResult
import app.samlist.data.remote.ShareJoinException
import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.remote.SharePushResult
import app.samlist.data.remote.ShareSnapshotPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Collection links: a whole collection shared through the relay (`https://samlist.app/c/<room>#<key>`). The room's
 * snapshot is the collection's index ([CollectionLinks.Manifest]); each list in it has its own list link, so everyone
 * with the collection link gets every list in it, including lists anyone adds later.
 *
 * Mirrors Web `services/store/collection-links.feature.ts` (same index, records and merge rules).
 */
class CollectionLinkManager internal constructor(
    private val repo: NoteRepository,
    private val store: CollectionLinkStore,
    private val client: ShareLinkClient,
    private val noteDao: NoteDao,
    private val collectionDao: CollectionDao,
    private val gateway: DriveSyncGateway,
    private val scope: CoroutineScope
) {
    sealed interface Link {
        val roomId: String
        val key: String
        data class Owner(val record: CollectionLinks.Owned) : Link {
            override val roomId get() = record.roomId
            override val key get() = record.key
        }
        data class Joined(val record: CollectionLinks.Joined) : Link {
            override val roomId get() = record.roomId
            override val key get() = record.key
        }
    }

    val owned get() = store.owned
    val joined get() = store.joined

    private val syncMutex = Mutex()
    private val recordsMutex = Mutex()
    private var syncJob: Job? = null
    private var recordsJob: Job? = null

    // ---- Lookup ------------------------------------------------------------------------------------------------

    /** The link of a collection, matched by id or by cloud folder */
    fun linkFor(col: CollectionEntity?): Link? = col?.let { linkFor(it.id, it.driveFolderId) }

    fun linkFor(colId: String, colFolderId: String?): Link? {
        fun matches(collectionId: String, folderId: String?) =
            collectionId == colId || (!folderId.isNullOrBlank() && folderId == colFolderId)
        store.owned.value.firstOrNull { matches(it.collectionId, it.folderId) }?.let { return Link.Owner(it) }
        return store.joined.value.firstOrNull { matches(it.collectionId, it.folderId) }?.let { Link.Joined(it) }
    }

    suspend fun linkFor(collectionId: String): Link? = linkFor(collectionDao.getById(collectionId))

    /** The link to send (also for members, who may pass it on); null once stopped */
    fun linkUrl(link: Link?): String? = when (link) {
        is Link.Owner -> CollectionLinks.buildUrl(link.roomId, link.key)
        is Link.Joined -> if (link.record.revoked) null else CollectionLinks.buildUrl(link.roomId, link.key)
        null -> null
    }

    private suspend fun activeCollections() = collectionDao.getAllSnapshot().filterNot { it.isDeletedLocally }

    private suspend fun collectionFor(collectionId: String, folderId: String?): CollectionEntity? {
        val cols = activeCollections()
        return folderId?.takeIf { it.isNotBlank() }?.let { f -> cols.firstOrNull { it.driveFolderId == f } }
            ?: cols.firstOrNull { it.id == collectionId }
    }

    // ---- Sharing -----------------------------------------------------------------------------------------------

    /** Shares a collection by link (or returns its link): every list in it is shared, and lists added later too. */
    suspend fun createLink(collectionId: String): Result<String> {
        // Another of your devices may have shared it already: reuse that link
        if (gateway.isConnected) runCatching { syncRecords() }
        val col = collectionDao.getById(collectionId) ?: return Result.failure(IllegalStateException("Collection not found"))
        when (val existing = linkFor(col)) {
            is Link.Owner -> return Result.success(CollectionLinks.buildUrl(existing.roomId, existing.key))
            is Link.Joined -> return linkUrl(existing)?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("Sharing stopped"))
            null -> Unit
        }
        val ownerName = repo.myShareName("Owner")
        val manifest = CollectionLinks.Manifest(color = col.colorKey, folderId = col.driveFolderId, ownerName = ownerName)
        val room = client.createRoom(
            ShareSnapshotPayload(col.title, CollectionLinks.serializeManifest(manifest), System.currentTimeMillis(), ownerName)
        ).getOrElse { return Result.failure(it) }
        val rec = CollectionLinks.Owned(
            roomId = room.roomId,
            key = room.key,
            ownerToken = room.ownerToken,
            folderId = col.driveFolderId,
            collectionId = col.id,
            createdLists = emptyList(),
            changedAt = System.currentTimeMillis()
        )
        store.setOwned(store.owned.value + rec)
        store.saveBase(rec.roomId, CollectionLinkBase(col.title, col.colorKey, emptyList(), ownerName))
        if (col.shareDirection == ShareDirection.PERSONAL.name) {
            collectionDao.upsert(col.copy(shareDirection = ShareDirection.SHARED_BY_ME.name))
        }
        scheduleRecordsSync()
        // List every list right away, so whoever opens the link straight after gets them all
        syncOne(rec.roomId)
        repo.notifyChanged()
        return Result.success(CollectionLinks.buildUrl(rec.roomId, rec.key))
    }

    /** Stops sharing: the link stops working and so do the links of your lists in it. */
    suspend fun stopSharing(collectionId: String) {
        val col = collectionDao.getById(collectionId)
        val rec = (linkFor(col) as? Link.Owner)?.record
            ?: store.owned.value.firstOrNull { it.collectionId == collectionId }
            ?: return
        client.deleteRoom(rec.roomId, rec.ownerToken)
        revokeCreatedLists(rec.createdLists)
        store.addTombstone(rec.roomId)
        store.saveBase(rec.roomId, null)
        store.setOwned(store.owned.value.filter { it.roomId != rec.roomId })
        if (col != null && col.shareDirection == ShareDirection.SHARED_BY_ME.name && col.sharedWithCsv.isBlank()) {
            collectionDao.upsert(col.copy(shareDirection = ShareDirection.PERSONAL.name))
        }
        scheduleRecordsSync()
        repo.notifyChanged()
    }

    private suspend fun revokeCreatedLists(rooms: List<String>) {
        val links = client.ownedLinks.value.values
        for (roomId in rooms) {
            links.firstOrNull { it.roomId == roomId }?.let { runCatching { repo.revokeShareLink(it.noteId) } }
        }
    }

    // ---- Joining -----------------------------------------------------------------------------------------------

    /** Opens a collection link: returns the local collection (yours, if it is yours or you joined it already). */
    suspend fun join(rawUrl: String): Result<String> {
        val parsed = CollectionLinks.parseUrl(rawUrl)
            ?: return Result.failure(ShareJoinException(ShareJoinException.Reason.INVALID_LINK, "Invalid share link"))
        val roomId = parsed.roomId
        val mine = store.owned.value.firstOrNull { it.roomId == roomId }
        val already = store.joined.value.firstOrNull { it.roomId == roomId && !it.revoked }
        val knownCol = mine?.let { collectionFor(it.collectionId, it.folderId) }
            ?: already?.let { collectionFor(it.collectionId, it.folderId) }
        if (knownCol != null) {
            if (already != null) scope.launch { runCatching { syncOne(roomId) } }
            return Result.success(knownCol.id)
        }
        return when (val res = client.fetchSnapshot(roomId, parsed.key)) {
            is ShareFetchResult.Revoked ->
                Result.failure(ShareJoinException(ShareJoinException.Reason.GONE, "This shared collection is no longer available."))
            is ShareFetchResult.Error -> Result.failure(IllegalStateException(res.message))
            is ShareFetchResult.Ok -> {
                val manifest = CollectionLinks.parseManifest(res.snapshot.rawMarkdown)
                // Opening the link again after leaving is a choice to rejoin: forget that its lists (and it) were left here
                store.saveTombstones(store.tombstones() - roomId)
                val listRooms = manifest.lists.map { it.roomId }.toSet()
                client.saveTombstones(client.getTombstones() - listRooms)
                val col = attachOrCreateCollection(roomId, res.snapshot.title, manifest)
                val rec = CollectionLinks.Joined(
                    roomId = roomId,
                    key = parsed.key,
                    folderId = col.driveFolderId,
                    collectionId = col.id,
                    createdLists = emptyList(),
                    revoked = false,
                    changedAt = System.currentTimeMillis()
                )
                store.setJoined(store.joined.value.filter { it.roomId != roomId } + rec)
                store.saveBase(roomId, CollectionLinkBase(res.snapshot.title, manifest.color, emptyList(), manifest.ownerName))
                scheduleRecordsSync()
                syncOne(roomId)
                repo.notifyChanged()
                Result.success(col.id)
            }
        }
    }

    /**
     * The local collection for a joined link: the copy you already have when the owner also shared the folder with
     * you by email (same cloud folder), else a new one (kept in your own cloud too when you have one).
     */
    private suspend fun attachOrCreateCollection(roomId: String, title: String, manifest: CollectionLinks.Manifest): CollectionEntity {
        manifest.folderId?.let { f -> activeCollections().firstOrNull { it.driveFolderId == f } }?.let { return it }
        val now = System.currentTimeMillis()
        val col = CollectionEntity(
            id = "$JOINED_COLLECTION_ID_PREFIX$roomId",
            title = title.ifBlank { "Untitled Collection" },
            colorKey = NoteColor.fromKey(manifest.color).key,
            isPinned = false,
            canEdit = true,
            shareDirection = ShareDirection.SHARED_WITH_ME.name,
            ownerName = manifest.ownerName,
            sharedWithCsv = "",
            driveFolderId = null,
            syncStatus = if (gateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            createdAt = now,
            updatedAt = now
        )
        collectionDao.upsert(col)
        repo.triggerSync()
        return col
    }

    /**
     * Leaves a joined collection: lists others shared go away from here; your own lists stay with you, no longer
     * shared. The collection stays if your own lists are in it.
     */
    suspend fun leave(collectionId: String) {
        val col = collectionDao.getById(collectionId) ?: return
        val rec = (linkFor(col) as? Link.Joined)?.record ?: return
        // Your own lists go with you: take them out of the collection for everyone (else they'd linger with the
        // others as read-only copies once their links stop)
        val ownRooms = noteDao.getAllNotesSnapshot()
            .filter { it.collectionId == col.id && !ShareLinkClient.isJoinedNoteId(it.id) }
            .mapNotNull { client.getOwnedLink(it.id)?.roomId }
        takeOutOfIndex(rec.roomId, rec.key, (ownRooms + rec.createdLists).distinct())
        store.addTombstone(rec.roomId)
        store.saveBase(rec.roomId, null)
        store.setJoined(store.joined.value.filter { it.roomId != rec.roomId })
        scheduleRecordsSync()
        revokeCreatedLists(rec.createdLists)
        for (note in noteDao.getAllNotesSnapshot().filter { it.collectionId == col.id && ShareLinkClient.isJoinedNoteId(it.id) }) {
            repo.leaveJoinedShareLink(note.id)
        }
        val left = noteDao.getAllNotesSnapshot().filter { it.collectionId == col.id && !it.isDeletedLocally }
        val personal = col.copy(shareDirection = ShareDirection.PERSONAL.name, ownerName = "You")
        collectionDao.upsert(personal)
        if (left.isEmpty()) repo.deleteCollection(col.id)
        repo.notifyChanged()
    }

    /** Marks lists as taken out of a shared collection's index, for everyone (best effort: skipped when offline) */
    private suspend fun takeOutOfIndex(roomId: String, key: String, rooms: List<String>) {
        if (rooms.isEmpty()) return
        repeat(3) {
            val res = client.fetchSnapshot(roomId, key) as? ShareFetchResult.Ok ?: return
            val manifest = CollectionLinks.parseManifest(res.snapshot.rawMarkdown)
            val gone = rooms.filter { r -> manifest.lists.any { it.roomId == r } }.toSet()
            if (gone.isEmpty()) return
            val now = System.currentTimeMillis()
            val next = manifest.copy(
                lists = manifest.lists.filter { it.roomId !in gone },
                removed = manifest.removed + gone.associateWith { now }
            )
            val pushed = client.pushSnapshot(
                roomId,
                key,
                ShareSnapshotPayload(res.snapshot.title, CollectionLinks.serializeManifest(next), now, repo.myShareName("Guest")),
                res.version
            )
            if (pushed !is SharePushResult.Conflict) return
        }
    }

    // ---- Sync ----------------------------------------------------------------------------------------------------

    val hasLinks: Boolean get() = store.hasLinks

    /** Shortly after a local change (list added / moved / removed, rename): one sync of every shared collection */
    fun scheduleSync() {
        if (!store.hasLinks) return
        syncJob?.cancel()
        syncJob = scope.launch {
            delay(800L)
            runCatching { syncAll() }
        }
    }

    suspend fun syncAll() {
        val rooms = store.owned.value.map { it.roomId } + store.joined.value.filter { !it.revoked }.map { it.roomId }
        for (roomId in rooms) runCatching { syncOne(roomId) }
        annotateCollections()
    }

    /**
     * A cloud sync sets each collection's sharing from its folder: mark those you joined by link as shared with you
     * (by the owner), and those you share as shared by you.
     */
    private suspend fun annotateCollections() {
        for (col in activeCollections()) {
            when (val link = linkFor(col)) {
                is Link.Owner -> if (col.shareDirection == ShareDirection.PERSONAL.name) {
                    collectionDao.upsert(col.copy(shareDirection = ShareDirection.SHARED_BY_ME.name))
                }
                is Link.Joined -> {
                    val owner = store.base(link.roomId)?.ownerName ?: col.ownerName
                    if (col.shareDirection != ShareDirection.SHARED_WITH_ME.name || col.ownerName != owner) {
                        collectionDao.upsert(col.copy(shareDirection = ShareDirection.SHARED_WITH_ME.name, ownerName = owner))
                    }
                }
                null -> Unit
            }
        }
    }

    suspend fun syncOne(roomId: String) = syncMutex.withLock { syncOneLocked(roomId) }

    private suspend fun syncOneLocked(roomId: String) {
        repeat(4) {
            val owned = store.owned.value.firstOrNull { it.roomId == roomId }
            val joined = store.joined.value.firstOrNull { it.roomId == roomId && !it.revoked }
            val key = owned?.key ?: joined?.key ?: return
            val recCollectionId = owned?.collectionId ?: joined!!.collectionId
            val recFolderId = owned?.folderId ?: joined?.folderId
            val isOwner = owned != null

            val res = when (val fetched = client.fetchSnapshot(roomId, key)) {
                is ShareFetchResult.Ok -> fetched
                is ShareFetchResult.Revoked -> {
                    handleRevoked(roomId, isOwner)
                    return
                }
                is ShareFetchResult.Error -> return
            }
            val remote = CollectionLinks.parseManifest(res.snapshot.rawMarkdown)

            var col = collectionFor(recCollectionId, recFolderId)
            if (col == null) {
                // Not loaded yet on a device that hasn't fetched its cloud: wait, never take that for "deleted"
                if (gateway.isConnected && !repo.hasCloudData()) return
                if (isOwner) {
                    // The collection was deleted: stop sharing it
                    stopSharing(recCollectionId)
                    return
                }
                // Joined on another of your devices: bring the collection here
                col = attachOrCreateCollection(roomId, res.snapshot.title, remote)
            }
            if (col.id != recCollectionId || (!col.driveFolderId.isNullOrBlank() && col.driveFolderId != recFolderId)) {
                val folder = col.driveFolderId ?: recFolderId
                val colId = col.id
                if (isOwner) store.updateOwned(roomId) { it.copy(collectionId = colId, folderId = folder) }
                else store.updateJoined(roomId) { it.copy(collectionId = colId, folderId = folder) }
                scheduleRecordsSync()
            }

            val base = store.base(roomId)
            val local = localManifest(col, roomId, isOwner, base, remote)
            val merged = CollectionLinks.mergeManifests(local, remote, base?.color)
            val title = if (base != null && col.title != base.title) col.title else res.snapshot.title.ifBlank { col.title }

            if (CollectionLinks.serializeManifest(merged) != CollectionLinks.serializeManifest(remote) || title != res.snapshot.title) {
                val pushed = client.pushSnapshot(
                    roomId,
                    key,
                    ShareSnapshotPayload(title, CollectionLinks.serializeManifest(merged), System.currentTimeMillis(), repo.myShareName("Guest")),
                    res.version
                )
                when (pushed) {
                    is SharePushResult.Ok -> Unit
                    is SharePushResult.Conflict -> return@repeat // someone changed it meanwhile: merge again
                    SharePushResult.Revoked -> {
                        handleRevoked(roomId, isOwner)
                        return
                    }
                    is SharePushResult.Error -> return // retried on the next sync
                }
            }
            applyManifest(col, roomId, merged, title, isOwner)
            return
        }
    }

    /** Whether a list is this person's own (so they share it), not someone else's copy */
    private fun isMine(note: NoteEntity): Boolean {
        if (ShareLinkClient.isJoinedNoteId(note.id) || !note.canEdit) return false
        return note.driveFileId.isNullOrBlank() || note.shareDirection != ShareDirection.SHARED_WITH_ME.name
    }

    /** This device's view of the index: its lists in the collection (sharing new ones) and lists taken out here */
    private suspend fun localManifest(
        col: CollectionEntity,
        roomId: String,
        isOwner: Boolean,
        base: CollectionLinkBase?,
        remote: CollectionLinks.Manifest
    ): CollectionLinks.Manifest {
        val now = System.currentTimeMillis()
        val lists = ArrayList<CollectionLinks.Entry>()
        val present = HashSet<String>()
        val created = ArrayList<String>()
        val all = noteDao.getAllNotesSnapshot()

        for (note in all.filter { it.collectionId == col.id }) {
            val ownedLink = client.getOwnedLink(note.id)
            // A list deleted moments ago may still be undone: it counts as present until the undo window is over
            if (note.isDeletedLocally || repo.isDeletePending(note.id)) {
                ownedLink?.let { present.add(it.roomId) }
                continue
            }
            if (ShareLinkClient.isJoinedNoteId(note.id)) {
                val j = client.getJoinedLink(note.id) ?: continue
                present.add(j.roomId)
                if (!j.revoked) lists.add(CollectionLinks.Entry(j.roomId, j.key, null, now))
                continue
            }
            var link = ownedLink
            if (link == null && isMine(note)) {
                repo.createOrGetShareLink(note.id)
                link = client.getOwnedLink(note.id)
                link?.let { created.add(it.roomId) }
            }
            if (link != null) {
                present.add(link.roomId)
                lists.add(CollectionLinks.Entry(link.roomId, link.key, note.driveFileId ?: link.driveFileId, now))
            }
        }
        // Lists deleted here whose undo window is still open (no longer in the database)
        for (link in client.ownedLinks.value.values) {
            if (repo.isDeletePending(link.noteId) && link.roomId in base?.rooms.orEmpty()) present.add(link.roomId)
        }
        if (created.isNotEmpty()) {
            if (isOwner) store.updateOwned(roomId) { it.copy(createdLists = (it.createdLists + created).distinct()) }
            else store.updateJoined(roomId) { it.copy(createdLists = (it.createdLists + created).distinct()) }
            scheduleRecordsSync()
        }

        // Lists that were in the collection here last time and no longer are: taken out here (moved, deleted, left)
        val removed = HashMap<String, Long>()
        for (r in base?.rooms.orEmpty()) {
            if (r !in present && r !in remote.removed) removed[r] = now
        }
        return CollectionLinks.Manifest(
            color = col.colorKey,
            folderId = if (isOwner) col.driveFolderId else null,
            ownerName = if (isOwner) repo.myShareName("Owner") else null,
            lists = lists,
            removed = removed
        )
    }

    /** Brings this device in line with the merged index: join new lists, drop lists taken out, title and color. */
    private suspend fun applyManifest(
        col: CollectionEntity,
        roomId: String,
        manifest: CollectionLinks.Manifest,
        title: String,
        isOwner: Boolean
    ) {
        val color = NoteColor.fromKey(manifest.color)
        var changed = false
        if (col.title != title) {
            repo.renameCollection(col.id, title)
            changed = true
        }
        if (col.colorKey != color.key) {
            repo.updateCollectionColor(col.id, color)
            changed = true
        }
        if (!isOwner && manifest.ownerName != null) {
            val latest = collectionDao.getById(col.id)
            if (latest != null && (latest.ownerName != manifest.ownerName || latest.shareDirection != ShareDirection.SHARED_WITH_ME.name)) {
                collectionDao.upsert(latest.copy(ownerName = manifest.ownerName, shareDirection = ShareDirection.SHARED_WITH_ME.name))
                changed = true
            }
        }

        for (entry in manifest.lists) {
            val notes = noteDao.getAllNotesSnapshot().filterNot { it.isDeletedLocally }
            val ownedHere = client.ownedLinks.value.values.firstOrNull { it.roomId == entry.roomId }
            val joinedHere = client.joinedLinks.value.values.firstOrNull { it.roomId == entry.roomId }
            if (joinedHere != null) {
                // A list joined through this collection belongs in it (joined lists only live on this device)
                val note = notes.firstOrNull { it.id == joinedHere.noteId }
                if (note != null && note.collectionId != col.id) {
                    noteDao.upsert(note.copy(collectionId = col.id))
                    changed = true
                }
                if (note != null) continue
            }
            // Your own list (its link is known here, the list may not be loaded yet)
            if (ownedHere != null) continue
            // Already here as a file shared by email (same cloud file): nothing to join
            if (entry.fileId != null && notes.any { it.driveFileId == entry.fileId }) continue
            if (entry.roomId in client.getTombstones()) continue // you left this list yourself
            repo.joinShareRoom(entry.roomId, entry.key, collectionId = col.id)
            changed = true
        }

        for (removedRoom in manifest.removed.keys) {
            val note = noteDao.getAllNotesSnapshot().firstOrNull {
                it.collectionId == col.id && !it.isDeletedLocally && repo.shareLinkRoomId(it.id) == removedRoom
            } ?: continue
            changed = true
            if (ShareLinkClient.isJoinedNoteId(note.id)) {
                repo.leaveJoinedShareLink(note.id)
            } else {
                // Your list was taken out of the shared collection by someone else: it stays yours, outside it
                repo.moveNoteToCollection(note.id, null)
                val createdLists = if (isOwner) store.owned.value.firstOrNull { it.roomId == roomId }?.createdLists
                else store.joined.value.firstOrNull { it.roomId == roomId }?.createdLists
                if (createdLists?.contains(removedRoom) == true) {
                    repo.revokeShareLink(note.id)
                    if (isOwner) store.updateOwned(roomId) { it.copy(createdLists = it.createdLists - removedRoom) }
                    else store.updateJoined(roomId) { it.copy(createdLists = it.createdLists - removedRoom) }
                    scheduleRecordsSync()
                }
            }
        }

        val rooms = noteDao.getAllNotesSnapshot()
            .filter { it.collectionId == col.id && !it.isDeletedLocally }
            .mapNotNull { repo.shareLinkRoomId(it.id) ?: client.getJoinedLink(it.id)?.roomId }
            .filter { it !in manifest.removed }
            .toMutableSet()
        // Lists deleted here whose undo window (or cloud delete) is still open stay in the base, so they are taken
        // out for everyone once it is over (else nothing would remember they were here)
        val listed = manifest.lists.map { it.roomId }.toSet()
        for (link in client.ownedLinks.value.values) {
            if (link.roomId !in listed) continue
            val note = noteDao.getNoteById(link.noteId)
            val deletedHere = if (note == null) repo.isDeletePending(link.noteId)
            else note.isDeletedLocally && note.collectionId == col.id
            if (deletedHere) rooms.add(link.roomId)
        }
        store.saveBase(roomId, CollectionLinkBase(title, color.key, rooms.toList(), manifest.ownerName))
        if (changed) repo.notifyChanged()
    }

    private suspend fun handleRevoked(roomId: String, isOwner: Boolean) {
        store.saveBase(roomId, null)
        if (isOwner) {
            // Stopped from another of your devices (or the link expired)
            store.owned.value.firstOrNull { it.roomId == roomId }?.let { revokeCreatedLists(it.createdLists) }
            store.addTombstone(roomId)
            store.setOwned(store.owned.value.filter { it.roomId != roomId })
            scheduleRecordsSync()
            repo.notifyChanged()
            return
        }
        // The owner stopped sharing: your own lists in it stop being shared too; their lists become read-only copies
        val rec = store.joined.value.firstOrNull { it.roomId == roomId } ?: return
        revokeCreatedLists(rec.createdLists)
        store.setJoined(store.joined.value.map { if (it.roomId == roomId) it.copy(revoked = true, createdLists = emptyList()) else it })
        repo.notifyChanged()
    }

    // ---- Records shared by this person's devices ------------------------------------------------------------------

    fun scheduleRecordsSync() {
        if (!gateway.isConnected) return
        recordsJob?.cancel()
        recordsJob = scope.launch {
            delay(1_500L)
            runCatching { syncRecords() }
        }
    }

    suspend fun syncRecords() = recordsMutex.withLock {
        if (!gateway.isConnected) return@withLock
        val remoteRaw = gateway.readSidecarFile(CollectionLinks.RECORDS_FILE_NAME).getOrElse { return@withLock }
        val remote = CollectionLinks.parseRecords(remoteRaw)
        val local = CollectionLinks.RecordSet(store.owned.value, store.joined.value, store.tombstones())
        val merged = CollectionLinks.mergeRecords(local, remote)
        store.saveTombstones(merged.removed)
        if (merged.normalized() != local.normalized()) {
            store.setOwned(merged.owned)
            store.setJoined(merged.joined)
            repo.notifyChanged()
        }
        val empty = merged.owned.isEmpty() && merged.joined.isEmpty() && merged.removed.isEmpty()
        if (merged.normalized() != remote.normalized() && !(empty && remoteRaw == null)) {
            gateway.writeSidecarFile(CollectionLinks.RECORDS_FILE_NAME, CollectionLinks.serializeRecords(merged))
        }
    }

    companion object {
        /** Local id prefix of a collection joined by link that has no cloud folder of its own yet */
        const val JOINED_COLLECTION_ID_PREFIX = "clink_"
    }
}
