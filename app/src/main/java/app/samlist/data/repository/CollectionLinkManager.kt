package app.samlist.data.repository

import app.samlist.util.quietly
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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

    /**
     * Someone else took a list out of a shared collection. [mine]: it is yours, and stays with you. [nextNoteId]: where
     * the same list is on this device now (another shared collection, its new link, on its own), null when it is gone.
     */
    data class TakenOut(val noteId: String, val title: String, val collection: String, val mine: Boolean, val nextNoteId: String?)

    private val _takenOut = MutableSharedFlow<TakenOut>(extraBufferCapacity = 16)
    val takenOut: SharedFlow<TakenOut> = _takenOut.asSharedFlow()

    /** Lists dropped in this sync (room -> what to tell), until every collection is synced and it's clear where they went */
    private val dropped = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, TakenOut>>()

    /** Listed in a shared collection, but their link was stopped: taken off the index at the next sync */
    private val deadRooms: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Old link -> new link of lists that got a new one when they moved into a collection you have */
    private val replacements = java.util.concurrent.ConcurrentHashMap<String, String>()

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
    suspend fun createLink(collectionId: String): Result<String> =
        withContext(NonCancellable) { makeLink(collectionId) } // leaving the screen halfway would lose the link just made

    private suspend fun makeLink(collectionId: String): Result<String> {
        // Another of your devices may have shared it already: reuse that link
        if (gateway.isConnected) quietly { syncRecords() }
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
        store.changeOwned { it + rec }
        store.saveBase(rec.roomId, CollectionLinkBase(col.title, col.colorKey, emptyList(), ownerName))
        if (col.shareDirection == ShareDirection.PERSONAL.name) {
            collectionDao.change(col.id) { it.copy(shareDirection = ShareDirection.SHARED_BY_ME.name) }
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
        revokeCreatedLists(rec.createdLists, store.base(rec.roomId), col)
        store.addTombstone(rec.roomId)
        store.saveBase(rec.roomId, null)
        var created = rec.createdLists
        store.changeOwned { all ->
            all.firstOrNull { it.roomId == rec.roomId }?.let { created = it.createdLists }
            all.filter { it.roomId != rec.roomId }
        }
        revokeCreatedLists(created - rec.createdLists.toSet(), null, col) // made by a sync under way
        if (col != null && col.shareDirection == ShareDirection.SHARED_BY_ME.name && col.sharedWithCsv.isBlank()) {
            collectionDao.change(col.id) { it.copy(shareDirection = ShareDirection.PERSONAL.name) }
        }
        scheduleRecordsSync()
        repo.notifyChanged()
    }

    /**
     * Stops the links of lists shared only because of this collection. Lists moved out since, whose owner chose to
     * keep their link, are left alone (merged records may still name them).
     */
    private suspend fun revokeCreatedLists(rooms: List<String>, base: CollectionLinkBase?, col: CollectionEntity?) {
        val links = client.ownedLinks.value.values
        for (roomId in rooms) {
            val link = links.firstOrNull { it.roomId == roomId && !it.direct } ?: continue // passed on by itself: stays
            val inside = base == null || roomId in base.rooms ||
                (col != null && noteDao.getNoteById(link.noteId)?.collectionId == col.id)
            if (inside) quietly { repo.revokeShareLink(link.noteId) }
        }
    }

    /** Whether people other than you have this collection */
    fun isShared(col: CollectionEntity?): Boolean {
        if (col == null) return false
        return when (val link = linkFor(col)) {
            is Link.Owner -> true
            is Link.Joined -> !link.record.revoked
            null -> col.shareDirection != ShareDirection.PERSONAL.name || col.sharedWithCsv.isNotBlank()
        }
    }

    /** Whether it is shared by a link that still works */
    fun hasLiveLink(col: CollectionEntity?): Boolean = linkFor(col) != null && isShared(col)

    private fun createdLists(col: CollectionEntity?): List<String> = when (val link = linkFor(col)) {
        is Link.Owner -> link.record.createdLists
        is Link.Joined -> link.record.createdLists
        null -> emptyList()
    }

    /** Whether a list has its link only because this collection is shared */
    fun createdByCollection(col: CollectionEntity?, listRoom: String): Boolean =
        listRoom in createdLists(col) && !isPassedOn(listRoom)

    private fun isPassedOn(listRoom: String): Boolean = client.ownedLinks.value.values.any { it.roomId == listRoom && it.direct }

    /** The list leaves the collection: its link (kept or stopped) is no longer the collection's to stop */
    fun forgetCreated(col: CollectionEntity?, listRoom: String) {
        if (listRoom !in createdLists(col)) return
        when (val link = linkFor(col)) {
            is Link.Owner -> store.updateOwned(link.roomId) { it.copy(createdLists = it.createdLists - listRoom) }
            is Link.Joined -> store.updateJoined(link.roomId) { it.copy(createdLists = it.createdLists - listRoom) }
            null -> return
        }
        scheduleRecordsSync()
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
            if (already != null) scope.launch { quietly { syncOne(roomId) } }
            return Result.success(knownCol.id)
        }
        return when (val res = client.fetchSnapshot(roomId, parsed.key)) {
            is ShareFetchResult.Revoked ->
                Result.failure(ShareJoinException(ShareJoinException.Reason.GONE, "This shared collection is no longer available."))
            is ShareFetchResult.Error -> Result.failure(IllegalStateException(res.message))
            is ShareFetchResult.Ok -> {
                val manifest = CollectionLinks.parseManifest(res.snapshot.rawMarkdown)
                // Opening the link again after leaving is a choice to rejoin: forget that its lists (and it) were left here
                store.forgetTombstone(roomId)
                val listRooms = manifest.lists.map { it.roomId }.toSet()
                client.forgetTombstones(listRooms)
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
                store.changeJoined { all -> all.filter { it.roomId != roomId } + rec }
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
        val base = store.base(rec.roomId)
        store.addTombstone(rec.roomId)
        store.saveBase(rec.roomId, null)
        var created = rec.createdLists // a sync under way may have shared more of your lists by now
        store.changeJoined { all ->
            all.firstOrNull { it.roomId == rec.roomId }?.let { created = it.createdLists }
            all.filter { it.roomId != rec.roomId }
        }
        scheduleRecordsSync()
        revokeCreatedLists(created, base?.let { it.copy(rooms = it.rooms + created) }, col)
        for (note in noteDao.getAllNotesSnapshot().filter { it.collectionId == col.id && ShareLinkClient.isJoinedNoteId(it.id) }) {
            repo.sendBeforeLeaving(note.id)
            repo.leaveJoinedShareLink(note.id)
        }
        val left = noteDao.getAllNotesSnapshot().filter { it.collectionId == col.id && !it.isDeletedLocally }
        collectionDao.change(col.id) { it.copy(shareDirection = ShareDirection.PERSONAL.name, ownerName = "You") }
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
            quietly { syncAll() }
        }
    }

    suspend fun syncAll() {
        val rooms = store.owned.value.map { it.roomId } + store.joined.value.filter { !it.revoked }.map { it.roomId }
        for (roomId in rooms) quietly { syncOne(roomId) }
        while (true) {
            val (room, gone) = dropped.poll() ?: break
            _takenOut.tryEmit(gone.copy(nextNoteId = noteWithRoom(replacements[room] ?: room)))
        }
        annotateCollections()
    }

    /** The list on this device that has this (working) link */
    private suspend fun noteWithRoom(listRoom: String): String? {
        val id = client.joinedLinks.value.values.firstOrNull { it.roomId == listRoom && !it.revoked }?.noteId
            ?: client.ownedLinks.value.values.firstOrNull { it.roomId == listRoom }?.noteId
        return id?.takeIf { noteDao.getNoteById(it) != null }
    }

    private val revokeSyncLock = Any()
    private var revokeSync: Deferred<Unit>? = null

    /** One sync for links that stop together (a whole collection's), started after all of them stopped */
    private fun syncForRevoke(): Deferred<Unit> = synchronized(revokeSyncLock) {
        revokeSync ?: scope.async {
            delay(150L)
            synchronized(revokeSyncLock) { revokeSync = null }
            quietly { syncAll() }
            Unit
        }.also { revokeSync = it }
    }

    /**
     * A joined list's link was stopped. If that came with a move (out of a shared collection, or into one you have, with
     * a new link) the collections tell the story, and there is no "owner stopped sharing" to show. True when handled.
     */
    suspend fun explainsRevoke(noteId: String): Boolean {
        if (!store.hasLinks) return false
        syncForRevoke().await()
        if (client.getJoinedLink(noteId) == null) return true
        return dropReplaced(noteId)
    }

    /** Drops the copy behind a stopped link when the same list is here through its new link */
    private suspend fun dropReplaced(noteId: String): Boolean {
        val old = client.getJoinedLink(noteId) ?: return false
        val next = replacements[old.roomId]?.let { noteWithRoom(it) } ?: return false
        val title = noteDao.getNoteById(noteId)?.title.orEmpty()
        repo.leaveJoinedShareLink(noteId, byOthers = true)
        _takenOut.tryEmit(TakenOut(noteId, title, "", mine = false, nextNoteId = next))
        return true
    }

    /** Whether a shared collection still has this list: the list stays there until it is taken out */
    private suspend fun isHeldBy(collectionId: String?, listRoom: String): Boolean {
        val link = collectionId?.let { linkFor(it) } ?: return false
        if (link is Link.Joined && link.record.revoked) return false
        return listRoom in store.base(link.roomId)?.rooms.orEmpty()
    }

    /**
     * A cloud sync sets each collection's sharing from its folder: mark those you joined by link as shared with you
     * (by the owner), and those you share as shared by you.
     */
    private suspend fun annotateCollections() {
        for (col in activeCollections()) {
            when (val link = linkFor(col)) {
                is Link.Owner -> if (col.shareDirection == ShareDirection.PERSONAL.name) {
                    collectionDao.change(col.id) { it.copy(shareDirection = ShareDirection.SHARED_BY_ME.name) }
                }
                is Link.Joined -> {
                    val owner = store.base(link.roomId)?.ownerName ?: col.ownerName
                    if (col.shareDirection != ShareDirection.SHARED_WITH_ME.name || col.ownerName != owner) {
                        collectionDao.change(col.id) { it.copy(shareDirection = ShareDirection.SHARED_WITH_ME.name, ownerName = owner) }
                    }
                }
                null -> Unit
            }
        }
    }

    suspend fun syncOne(roomId: String) = syncMutex.withLock { syncOneLocked(roomId) }

    /** Shared collections (rooms) whose name or color was chosen on this device and that their link hasn't heard of yet */
    private val looksChosenHere: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    internal suspend fun lookChosenHere(collectionId: String) {
        linkFor(collectionId)?.let { looksChosenHere += it.roomId }
    }

    /** Asked again after every wait: you may leave or stop sharing while a sync is under way, and it must not undo that */
    private fun isMember(roomId: String): Boolean =
        store.owned.value.any { it.roomId == roomId } || store.joined.value.any { it.roomId == roomId && !it.revoked }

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
                // Not here doesn't mean deleted: another device may just have made it, and this one only heard of its link
                // so far. Deleting it here stops the link right away, so only the cloud can tell that it's gone
                val gone = !recFolderId.isNullOrBlank() && roomId in cloudRooms && gateway.isGoneFromCloud(recFolderId)
                if (collectionFor(recCollectionId, recFolderId) != null) return@repeat
                if (isOwner) {
                    if (gone) stopSharing(recCollectionId) else if (roomId in cloudRooms) repo.triggerSync()
                    return
                }
                if (gateway.isConnected && !repo.hasCloudData()) return
                if (gateway.isConnected && !gone && roomId in cloudRooms && !recFolderId.isNullOrBlank()) {
                    repo.triggerSync() // its folder is there: fetch it
                    return
                }
                if (!isMember(roomId)) return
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
            val (local, present) = localManifest(col, roomId, isOwner, base, remote)
            if (!isMember(roomId)) return // left meanwhile: sending this would put your lists back in
            // Remembered before sending: if the answer gets lost, a list taken out here before the next sync is still noticed
            if (base != null) store.saveBase(roomId, base.copy(rooms = (base.rooms + present.filter { it !in remote.removed }).distinct()))
            // Renamed here and by someone else: the name chosen on this device counts. One that only came in from your cloud
            // may be the old one, and passing that on would undo the new name for everyone
            val chosenHere = roomId in looksChosenHere
            val color = if (base != null && !chosenHere && remote.color != base.color) base.color else local.color
            val merged = CollectionLinks.mergeManifests(local.copy(color = color), remote, base?.color)
            val theirs = res.snapshot.title.ifBlank { col.title }
            val title = when {
                base == null || col.title == base.title -> theirs
                !chosenHere && theirs != base.title -> theirs
                else -> col.title
            }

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
            if (collectionDao.getById(col.id)?.let { it.title == title && it.colorKey == merged.color } == true) looksChosenHere -= roomId
            if (!isMember(roomId)) return
            applyManifest(col, roomId, merged, title, isOwner, present)
            return
        }
    }

    /** Whether a list is this person's own (so they share it), not someone else's copy */
    private fun isMine(note: NoteEntity): Boolean {
        if (ShareLinkClient.isJoinedNoteId(note.id) || !note.canEdit) return false
        return note.driveFileId.isNullOrBlank() || note.shareDirection != ShareDirection.SHARED_WITH_ME.name
    }

    /** The collection links in the connected account's own records file */
    @Volatile private var cloudRooms: Set<String> = emptySet()

    /**
     * Whether a list that was in the collection really was taken out here: it is somewhere else now, or it was deleted or
     * left. That it just isn't here says nothing.
     */
    private suspend fun wasTakenOut(listRoom: String, colId: String, remote: CollectionLinks.Manifest): Boolean {
        val owned = client.ownedLinks.value.values.firstOrNull { it.roomId == listRoom }
        val joined = client.joinedLinks.value.values.firstOrNull { it.roomId == listRoom }
        val fileId = remote.lists.firstOrNull { it.roomId == listRoom }?.fileId
        val here = noteDao.getAllNotesSnapshot().firstOrNull {
            it.id == owned?.noteId || it.id == joined?.noteId || (fileId != null && it.driveFileId == fileId)
        }
        if (here != null) return here.isDeletedLocally || here.collectionId != colId
        return owned == null && (joined == null || joined.revoked) && listRoom in client.getTombstones()
    }

    private val waitingSince = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A list whose file isn't in the cloud yet: your other devices couldn't tell that its link is for the same list */
    private fun waitsForFile(note: NoteEntity): Boolean {
        if (!note.driveFileId.isNullOrBlank() || !gateway.isConnected) return false
        val since = waitingSince.getOrPut(note.id) { System.currentTimeMillis() }
        return System.currentTimeMillis() - since < WAIT_FOR_FILE_MS
    }

    private val doubleCheckedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * The index has an older link for this same list, so everyone has it twice, and the device that made it hasn't cleared
     * that up. If it isn't in your devices' records either, what was written through it is taken along and it goes (true).
     */
    private suspend fun dropOlderDouble(note: NoteEntity, listRoom: String, remote: CollectionLinks.Manifest, others: List<CollectionLinks.Entry>): Boolean {
        val other = CollectionLinks.linkOfFile(remote.copy(lists = others), note.driveFileId) ?: return false
        val mine = remote.lists.firstOrNull { it.roomId == listRoom } ?: return false
        val now = System.currentTimeMillis()
        if (now - mine.addedAt < DOUBLE_LINK_MS) return false
        val checked = doubleCheckedAt[other.roomId]
        if (checked == null || now - checked > DOUBLE_LINK_MS) {
            doubleCheckedAt[other.roomId] = now
            scope.launch {
                delay(500L + (0L..2_000L).random())
                repo.syncShareLinkRecords() // your other device's records may explain it: look there first
                scheduleSync()
            }
            return false
        }
        return CollectionLinks.isNewerEntry(mine, other) && repo.rescueFromLink(note.id, other.roomId, other.key)
    }

    /** This device's view of the index: its lists in the collection (sharing new ones) and lists taken out here */
    private suspend fun localManifest(
        col: CollectionEntity,
        roomId: String,
        isOwner: Boolean,
        base: CollectionLinkBase?,
        remote: CollectionLinks.Manifest
    ): Pair<CollectionLinks.Manifest, Set<String>> {
        val now = System.currentTimeMillis()
        val lists = ArrayList<CollectionLinks.Entry>()
        val present = HashSet<String>()
        // Taken out earlier and here now: put back in here (newer than the removal), or this device just hasn't caught up
        fun addedAt(room: String, noteId: String): Long {
            val removedAt = remote.removed[room] ?: return now
            val putBack = client.putInAt(noteId, roomId) >= removedAt
            return if (putBack || (base != null && room !in base.rooms)) maxOf(now, removedAt + 1) else 1L
        }
        val created = ArrayList<String>()
        var linkOnItsWay = false
        var fileOnItsWay = false
        val removedDoubles = HashMap<String, String>()
        val formerLinks = HashSet<CollectionLinks.Entry>()
        // Two of your devices shared the same list at the same moment, each with its own link: the others see it twice
        var doubleLink = false
        // Lists whose link was stopped: nobody can open them any more
        val dead = deadRooms.toMutableSet()
        val all = noteDao.getAllNotesSnapshot()
        // Without links that were stopped: waiting for the record of one of those kept a list moved out and back in from the others
        val stillThere = client.getTombstones().let { gone -> remote.copy(lists = remote.lists.filter { it.roomId !in gone }) }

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
                if (j.revoked) dead.add(j.roomId)
                if (!j.revoked) lists.add(CollectionLinks.Entry(j.roomId, j.key, null, addedAt(j.roomId, note.id)))
                continue
            }
            var link = ownedLink
            if (link == null && isMine(note) && CollectionLinks.linkOnItsWay(stillThere, note.driveFileId, now)) {
                linkOnItsWay = true
                remote.lists.filter { it.fileId == note.driveFileId }.forEach { present.add(it.roomId) }
                continue
            }
            if (link == null && isMine(note)) {
                val theirs = CollectionLinks.linkOfFile(remote, note.driveFileId)
                if (theirs != null && theirs.roomId !in client.getTombstones()) {
                    repo.adoptLink(note, theirs)
                    link = client.getOwnedLink(note.id)
                    link?.let { created.add(it.roomId) }
                } else if (isLeaving(note, roomId, remote, now)) {
                    linkOnItsWay = true
                    continue
                } else if (waitsForFile(note)) {
                    fileOnItsWay = true
                    continue
                }
            }
            if (link == null && isMine(note)) {
                repo.createOrGetShareLink(note.id)
                link = client.getOwnedLink(note.id)
                link?.let { created.add(it.roomId) }
            }
            if (link != null) {
                present.add(link.roomId)
                val replaced = client.replacedRoom(note.id)
                val others = remote.lists.filter { it.roomId != link.roomId && it.roomId != replaced }
                // Links this same list had before and has no more: the list being here must not keep those in the index
                remote.lists.filterTo(formerLinks) {
                    (it.roomId == replaced || (it.fileId != null && it.fileId == note.driveFileId)) &&
                        it.roomId != link.roomId && it.roomId in client.getTombstones()
                }
                if (CollectionLinks.linkOnItsWay(stillThere.copy(lists = others.filter(stillThere.lists::contains)), note.driveFileId, now)) doubleLink = true
                else if (dropOlderDouble(note, link.roomId, remote, others)) {
                    CollectionLinks.linkOfFile(remote.copy(lists = others), note.driveFileId)?.let { removedDoubles[note.id] = it.roomId }
                }
                lists.add(
                    CollectionLinks.Entry(
                        roomId = link.roomId,
                        key = link.key,
                        fileId = note.driveFileId ?: link.driveFileId,
                        addedAt = addedAt(link.roomId, note.id),
                        replaces = replaced?.takeIf { it != link.roomId } ?: removedDoubles[note.id]
                    )
                )
            }
        }
        // Lists deleted here whose undo window is still open (no longer in the database)
        for (link in client.ownedLinks.value.values) {
            if (repo.isDeletePending(link.noteId) && link.roomId in base?.rooms.orEmpty()) present.add(link.roomId)
        }
        if (linkOnItsWay || doubleLink) scope.launch {
            // The link records decide which link stays; at different moments, or both devices would write at once again
            delay(if (doubleLink) 500L + (0L..2_000L).random() else 3_000L)
            repo.syncShareLinkRecords()
            scheduleSync()
        }
        if (fileOnItsWay) scope.launch {
            repo.triggerSync()
            delay(2_000L)
            scheduleSync()
        }
        if (created.isNotEmpty()) {
            if (isOwner) store.updateOwned(roomId) { it.copy(createdLists = (it.createdLists + created).distinct()) }
            else store.updateJoined(roomId) { it.copy(createdLists = (it.createdLists + created).distinct()) }
            if (!isMember(roomId)) revokeCreatedLists(created, null, col) // left meanwhile: nothing would remember to stop them
            scheduleRecordsSync()
            // Your other devices first: if the app is put to sleep right after the others got the list, one of them
            // would make a second link for it
            quietly { repo.syncShareLinkRecords() }
        }

        // Lists that were in the collection here last time and no longer are: taken out here (moved, deleted, left)
        val removed = HashMap<String, Long>()
        for (r in base?.rooms.orEmpty()) {
            if (r !in present && r !in remote.removed && wasTakenOut(r, col.id, remote)) removed[r] = now
        }
        for (r in removedDoubles.values + formerLinks.map { it.roomId }) removed[r] = now
        for (e in remote.lists) if (e.roomId in dead) removed[e.roomId] = maxOf(now, e.addedAt)
        // Taken out here, but another of your devices had put it in with a link of its own
        for (e in remote.lists) {
            val mine = all.firstOrNull { e.fileId != null && it.driveFileId == e.fileId && it.collectionId != col.id } ?: continue
            if (e.addedAt <= client.takenOutAt(mine.id, roomId)) removed[e.roomId] = now
        }
        return CollectionLinks.Manifest(
            color = col.colorKey,
            folderId = if (isOwner) col.driveFolderId else null,
            ownerName = if (isOwner) repo.myShareName("Owner") else null,
            lists = lists,
            removed = removed
        ) to present
    }

    /** Another of your devices just stopped this list's link here: wait to hear where the list goes, for a while */
    private fun isLeaving(note: NoteEntity, collectionRoom: String, remote: CollectionLinks.Manifest, now: Long): Boolean {
        val room = client.stoppedRoom(note.id) ?: return false
        if (room !in remote.removed && remote.lists.none { it.roomId == room }) return false
        val stoppedAt = client.getTombstones()[room] ?: 0L
        return now - stoppedAt < LINK_NEWS_MS && client.putInAt(note.id, collectionRoom) < stoppedAt
    }

    /**
     * Brings this device in line with the merged index: join new lists, drop lists taken out, title and color.
     * [present]: the lists that were in the collection here when the sync started.
     */
    private suspend fun applyManifest(
        col: CollectionEntity,
        roomId: String,
        manifest: CollectionLinks.Manifest,
        title: String,
        isOwner: Boolean,
        present: Set<String>
    ) {
        val color = NoteColor.fromKey(manifest.color)
        var changed = false
        if (col.title != title || col.colorKey != color.key) {
            // Not over a name or color chosen while this sync was under way
            repo.setCollectionLook(col.id) { now ->
                now.copy(
                    title = if (now.title == col.title) title else now.title,
                    colorKey = if (now.colorKey == col.colorKey) color.key else now.colorKey
                )
            }
            changed = true
        }
        if (!isOwner && manifest.ownerName != null) {
            val latest = collectionDao.getById(col.id)
            if (latest != null && (latest.ownerName != manifest.ownerName || latest.shareDirection != ShareDirection.SHARED_WITH_ME.name)) {
                collectionDao.upsert(latest.copy(ownerName = manifest.ownerName, shareDirection = ShareDirection.SHARED_WITH_ME.name))
                changed = true
            }
        }

        val base = store.base(roomId)
        repo.rememberRooms(manifest.lists)
        for (entry in manifest.lists) {
            entry.replaces?.let { replacements[it] = entry.roomId }
            // New in this collection and already here on its own: put it where everyone else sees it. Not one that was
            // here before (just moved out on this device), nor one another shared collection still has: taking it from
            // there would take it out for everyone in that one
            val isNew = entry.roomId !in base?.rooms.orEmpty()
            val notes = noteDao.getAllNotesSnapshot().filterNot { it.isDeletedLocally }
            val ownedHere = client.ownedLinks.value.values.firstOrNull { it.roomId == entry.roomId }
            val joinedHere = client.joinedLinks.value.values.firstOrNull { it.roomId == entry.roomId }
            if (joinedHere != null) {
                val note = notes.firstOrNull { it.id == joinedHere.noteId }
                if (note != null && note.collectionId != col.id && isNew && !isHeldBy(note.collectionId, entry.roomId)) {
                    repo.markDirect(note.id)
                    noteDao.change(note.id) { it.copy(collectionId = col.id) }
                    changed = true
                }
                if (note != null) continue
            }
            // Your own list (its link is known here, the list may not be loaded yet)
            if (ownedHere != null) {
                val note = notes.firstOrNull { it.id == ownedHere.noteId }
                // Put in by somebody else. Your own devices name its file, and then your cloud knows best where it is: the
                // index can be older than you taking it out again
                if (note != null && note.collectionId == null && isNew && entry.fileId == null && !repo.isDeletePending(note.id)) {
                    repo.moveNoteToCollection(note.id, col.id)
                    changed = true
                }
                continue
            }
            // Already here as a file shared by email (same cloud file): nothing to join
            if (entry.fileId != null && notes.any { it.driveFileId == entry.fileId }) continue
            // You left this list on another device, before this one ever synced the collection. With a base, a list that
            // isn't here was added (or moved here from another shared collection) since, whatever happened before
            if (entry.roomId in repo.stoppedHere || (base == null && entry.roomId in client.getTombstones())) continue
            val joined = repo.joinShareRoom(entry.roomId, entry.key, collectionId = col.id)
            if (!isMember(roomId)) {
                joined.getOrNull()?.let { repo.leaveJoinedShareLink(it) }
                return
            }
            if ((joined.exceptionOrNull() as? ShareJoinException)?.reason == ShareJoinException.Reason.GONE) {
                deadRooms.add(entry.roomId)
                scheduleSync()
            }
            changed = true
        }

        for (removedRoom in manifest.removed.keys) {
            val note = noteDao.getAllNotesSnapshot().firstOrNull {
                // Also when its link has stopped already: that is often how it goes, and it would stay here for good
                it.collectionId == col.id && !it.isDeletedLocally &&
                    (client.getOwnedLink(it.id)?.roomId ?: client.getJoinedLink(it.id)?.roomId) == removedRoom
            } ?: continue
            changed = true
            if (ShareLinkClient.isJoinedNoteId(note.id)) {
                if (client.getJoinedLink(note.id)?.direct == true) {
                    // You also have the list through its own link: it stays, outside the collection
                    noteDao.change(note.id) { it.copy(collectionId = null) }
                    _takenOut.tryEmit(TakenOut(note.id, note.title, title, mine = false, nextNoteId = note.id))
                    scheduleSync() // it may be in another shared collection by now
                } else {
                    dropped.add(removedRoom to TakenOut(note.id, note.title, title, mine = false, nextNoteId = null))
                    repo.leaveJoinedShareLink(note.id, byOthers = true)
                }
            } else {
                // By another of your devices: your cloud knows where the list is, which may well be in here again
                quietly { repo.syncShareLinkRecords() }
                if (removedRoom in client.getTombstones() || manifest.lists.any { it.fileId != null && it.fileId == note.driveFileId }) continue
                // Your list was taken out of the shared collection by someone else: it stays yours, outside it
                repo.moveNoteToCollection(note.id, null)
                _takenOut.tryEmit(TakenOut(note.id, note.title, title, mine = true, nextNoteId = note.id))
                val createdLists = if (isOwner) store.owned.value.firstOrNull { it.roomId == roomId }?.createdLists
                else store.joined.value.firstOrNull { it.roomId == roomId }?.createdLists
                if (createdLists?.contains(removedRoom) == true) {
                    if (!isPassedOn(removedRoom)) repo.revokeShareLink(note.id)
                    if (isOwner) store.updateOwned(roomId) { it.copy(createdLists = it.createdLists - removedRoom) }
                    else store.updateJoined(roomId) { it.copy(createdLists = it.createdLists - removedRoom) }
                    scheduleRecordsSync()
                }
            }
        }

        for (link in client.joinedLinks.value.values.filter { it.revoked }) dropReplaced(link.noteId)
        client.forgetReplacedRooms(manifest.lists.mapNotNull { it.replaces }.toSet())
        repo.putUnsentBack()

        // Also one that was taken out but is still here: it goes at the next sync, instead of counting as newly added
        val rooms = noteDao.getAllNotesSnapshot()
            .filter { it.collectionId == col.id && !it.isDeletedLocally }
            .mapNotNull { repo.shareLinkRoomId(it.id) ?: client.getJoinedLink(it.id)?.roomId }
            .toMutableSet()
        // Yours, shared from another of your devices, and its link not known here yet: remember it, or taking it out
        // here would go unnoticed
        for (note in noteDao.getAllNotesSnapshot()) {
            if (note.collectionId != col.id || note.isDeletedLocally || note.driveFileId.isNullOrBlank()) continue
            if (!isMine(note) || repo.shareLinkRoomId(note.id) != null) continue
            manifest.lists.filter { it.fileId == note.driveFileId }.forEach { rooms.add(it.roomId) }
        }
        stopLeftBehind(roomId, manifest)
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
        // Left the collection here while this sync was under way (another of your devices moved it, say): the others
        // still have it, so remember it was here and take it out for them right away
        val left = listed.filter { it in present && it !in rooms }
        if (left.isNotEmpty()) scheduleSync()
        // Was here before and isn't now, without a sign that it was taken out (it is being deleted, or isn't loaded): keep
        // remembering it, or nothing would tell the others once that is clear
        val unexplained = listed.filter { it in base?.rooms.orEmpty() }
        store.saveBase(roomId, CollectionLinkBase(title, color.key, (rooms.toList() + left + unexplained).distinct(), manifest.ownerName))
        if (changed) repo.notifyChanged()
    }

    /**
     * Your lists that just left this collection and are in no shared one now: a link they only had because of it stops.
     * Usually the move did that already, but not if it was made on a device that didn't know the link yet.
     */
    private suspend fun stopLeftBehind(roomId: String, manifest: CollectionLinks.Manifest) {
        val created = store.owned.value.firstOrNull { it.roomId == roomId }?.createdLists
            ?: store.joined.value.firstOrNull { it.roomId == roomId }?.createdLists.orEmpty()
        for (room in created) {
            if (System.currentTimeMillis() - (manifest.removed[room] ?: 0L) > JUST_LEFT_MS) continue
            val link = client.ownedLinks.value.values.firstOrNull { it.roomId == room && !it.direct } ?: continue
            val note = noteDao.getNoteById(link.noteId)?.takeIf { !it.isDeletedLocally } ?: continue
            if (note.collectionId != null && isShared(collectionDao.getById(note.collectionId))) continue
            quietly { repo.revokeShareLink(note.id) }
        }
    }

    private suspend fun handleRevoked(roomId: String, isOwner: Boolean) {
        val base = store.base(roomId)
        store.saveBase(roomId, null)
        if (isOwner) {
            // Stopped from another of your devices (or the link expired)
            store.owned.value.firstOrNull { it.roomId == roomId }?.let {
                revokeCreatedLists(it.createdLists, base, collectionFor(it.collectionId, it.folderId))
            }
            store.addTombstone(roomId)
            store.changeOwned { all -> all.filter { it.roomId != roomId } }
            scheduleRecordsSync()
            repo.notifyChanged()
            return
        }
        // The owner stopped sharing: your own lists in it stop being shared too; their lists become read-only copies
        val rec = store.joined.value.firstOrNull { it.roomId == roomId } ?: return
        base?.let { store.saveBase(roomId, it.copy(rooms = emptyList())) } // still knows who shared it
        revokeCreatedLists(rec.createdLists, base, collectionFor(rec.collectionId, rec.folderId))
        store.changeJoined { all -> all.map { if (it.roomId == roomId) it.copy(revoked = true, createdLists = emptyList()) else it } }
        repo.notifyChanged()
    }

    // ---- Records shared by this person's devices ------------------------------------------------------------------

    fun scheduleRecordsSync() {
        if (!gateway.isConnected) return
        recordsJob?.cancel()
        recordsJob = scope.launch {
            delay(1_500L)
            quietly { syncRecords() }
        }
    }

    suspend fun syncRecords() = recordsMutex.withLock {
        if (!gateway.isConnected) return@withLock
        val remoteRaw = gateway.readSidecarFile(CollectionLinks.RECORDS_FILE_NAME).getOrElse { return@withLock }
        val remote = CollectionLinks.parseRecords(remoteRaw)
        cloudRooms = (remote.owned.map { it.roomId } + remote.joined.map { it.roomId }).toSet()
        val (before, merged) = store.mergeWith(remote, onChanged = repo::notifyChanged)
        // Stopped or left on another of your devices, which may not have heard yet of the lists this one shared there last
        val rooms = (merged.owned.map { it.roomId } + merged.joined.map { it.roomId }).toSet()
        for (it in before.owned) if (it.roomId !in rooms) revokeCreatedLists(it.createdLists, null, null)
        for (it in before.joined) if (it.roomId !in rooms) revokeCreatedLists(it.createdLists, null, null)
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

private const val JUST_LEFT_MS = 10L * 60 * 1000

/** How long to wait for the rest of the news when another of your devices stopped a list's link */
private const val LINK_NEWS_MS = 2L * 60 * 1000

/** A new list is only shared once its file is in the cloud (that is how your devices recognise it); at most this long */
private const val WAIT_FOR_FILE_MS = 60_000L

/** Two links of one list that both stay: how often to look into it, and how long the other device gets to do so */
private const val DOUBLE_LINK_MS = 2L * 60 * 1000
