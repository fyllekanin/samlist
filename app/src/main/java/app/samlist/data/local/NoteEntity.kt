package app.samlist.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.sync.ShareContent

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val type: String,
    val rawMarkdown: String,
    val colorKey: String = NoteColor.DEFAULT.key,
    val categoryKey: String = NoteCategory.NONE.key,
    val collectionId: String? = null,
    val isPinned: Boolean = false,
    val canEdit: Boolean = true,
    val shareDirection: String = ShareDirection.PERSONAL.name,
    val ownerName: String? = null,
    val sharedWithCsv: String = "",
    val driveFileId: String? = null,
    val driveModifiedTime: Long? = null,
    val driveMd5Checksum: String? = null,
    val syncStatus: String = SyncStatus.LOCAL_ONLY.name,
    val conflictRemoteMarkdown: String? = null,
    val reminderAt: Long? = null,
    val locationAlertEnabled: Boolean = false,
    val targetPlaceId: String? = null,
    val isDeletedLocally: Boolean = false,
    /** Moved to or out of a collection here, and the cloud doesn't know yet: until then this device decides where it is */
    val isMovePending: Boolean = false,
    /** When this device last saved the cloud file (the cloud's clock), while that is still the version it knows */
    val savedHereAt: Long? = null,
    /** The cloud's version (the one with [driveMd5Checksum]) that unsaved changes here started from, to merge with others' */
    val cloudBaseTitle: String? = null,
    val cloudBaseMarkdown: String? = null,
    val createdAt: Long,
    val updatedAt: Long
) {
    val cloudBase: ShareContent? get() = cloudBaseMarkdown?.let { ShareContent(cloudBaseTitle ?: title, it) }

    /** For every write: the cloud's version is remembered at the first change made to it, and forgotten when it is no longer the one */
    fun rememberingCloudVersion(before: NoteEntity): NoteEntity = when {
        cloudBaseMarkdown != before.cloudBaseMarkdown || cloudBaseTitle != before.cloudBaseTitle -> this // just set
        driveFileId.isNullOrBlank() || syncStatus == SyncStatus.SYNCED.name || driveMd5Checksum != before.driveMd5Checksum ->
            if (cloudBaseMarkdown == null) this else copy(cloudBaseTitle = null, cloudBaseMarkdown = null)
        before.syncStatus == SyncStatus.SYNCED.name -> copy(cloudBaseTitle = before.title, cloudBaseMarkdown = before.rawMarkdown)
        else -> this
    }

    fun toDomain(): Note {
        val storedType = runCatching { NoteType.valueOf(type) }.getOrDefault(NoteType.TEXT)
        val storedColor = NoteColor.fromKey(colorKey)
        val storedCategory = NoteCategory.fromKey(categoryKey)
        val parsed = MarkdownNoteParser.parse(
            rawMarkdown = rawMarkdown,
            fallbackType = storedType,
            fallbackColor = storedColor,
            fallbackCategory = storedCategory
        )
        val direction = runCatching { ShareDirection.valueOf(shareDirection) }
            .getOrDefault(ShareDirection.PERSONAL)
        val status = if (parsed.isCorrupted) {
            SyncStatus.FORMAT_ERROR
        } else {
            runCatching { SyncStatus.valueOf(syncStatus) }.getOrDefault(SyncStatus.LOCAL_ONLY)
        }
        val collaborators = sharedWithCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        return Note(
            id = id,
            title = title,
            type = parsed.type,
            color = parsed.color,
            category = parsed.category,
            collectionId = collectionId,
            rawMarkdown = rawMarkdown,
            parsedContent = parsed,
            isPinned = isPinned,
            canEdit = canEdit,
            shareDirection = direction,
            ownerName = ownerName,
            sharedWith = collaborators,
            driveFileId = driveFileId,
            driveModifiedTime = driveModifiedTime,
            driveMd5Checksum = driveMd5Checksum,
            syncStatus = status,
            conflictRemoteMarkdown = conflictRemoteMarkdown,
            reminderAt = reminderAt,
            locationAlertEnabled = locationAlertEnabled,
            targetPlaceId = targetPlaceId,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    companion object {
        fun fromDomain(note: Note): NoteEntity {
            return NoteEntity(
                id = note.id,
                title = note.title,
                type = note.type.name,
                rawMarkdown = note.rawMarkdown,
                colorKey = note.color.key,
                categoryKey = note.category.key,
                collectionId = note.collectionId,
                isPinned = note.isPinned,
                canEdit = note.canEdit,
                shareDirection = note.shareDirection.name,
                ownerName = note.ownerName,
                sharedWithCsv = note.sharedWith.joinToString(","),
                driveFileId = note.driveFileId,
                driveModifiedTime = note.driveModifiedTime,
                driveMd5Checksum = note.driveMd5Checksum,
                syncStatus = note.syncStatus.name,
                conflictRemoteMarkdown = note.conflictRemoteMarkdown,
                reminderAt = note.reminderAt,
                locationAlertEnabled = note.locationAlertEnabled,
                targetPlaceId = note.targetPlaceId,
                isDeletedLocally = false,
                createdAt = note.createdAt,
                updatedAt = note.updatedAt
            )
        }
    }
}
