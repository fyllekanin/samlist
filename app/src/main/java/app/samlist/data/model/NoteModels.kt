package app.samlist.data.model

import app.samlist.data.markdown.ListGroups
import java.util.UUID

enum class NoteType(val markdownTag: String, val displayName: String) {
    CHECKLIST("checklist", "Checklist"),
    BULLET_LIST("bullet", "Bullet list"),
    TEXT("text", "Plain text");

    companion object {
        fun fromMarkdownTag(tag: String?): NoteType? {
            return entries.firstOrNull { it.markdownTag.equals(tag?.trim(), ignoreCase = true) }
        }
    }
}

enum class NoteColor(val key: String) {
    DEFAULT("default"),
    SAGE("sage"),
    SAND("sand"),
    SKY("sky"),
    BLOSSOM("blossom"),
    LAVENDER("lavender");

    companion object {
        fun fromKey(key: String?): NoteColor {
            return entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: DEFAULT
        }
    }
}

enum class NoteCategory(val key: String) {
    NONE("none"),
    GROCERY("grocery"),
    PHARMACY("pharmacy"),
    HARDWARE("hardware"),
    HOME("home"),
    ERRAND("errand");

    companion object {
        fun fromKey(key: String?): NoteCategory {
            return entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: NONE
        }

        val selectablePlaceCategories: List<NoteCategory>
            get() = listOf(GROCERY, PHARMACY, HARDWARE, HOME, ERRAND)
    }
}

enum class ShareDirection {
    /** Private note only owned by the current user and not shared with anyone. */
    PERSONAL,

    /** Owned by the current user and shared with one or more collaborators. */
    SHARED_BY_ME,

    /** Owned by someone else and shared with the current user. */
    SHARED_WITH_ME
}

enum class SyncStatus {
    LOCAL_ONLY,
    SYNCED,
    PENDING_UPLOAD,
    CONFLICT,
    FORMAT_ERROR
}

data class ListItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val isChecked: Boolean = false
)

data class ParsedNoteContent(
    val type: NoteType,
    val color: NoteColor = NoteColor.DEFAULT,
    val category: NoteCategory = NoteCategory.NONE,
    val isArchived: Boolean = false,
    val isPinned: Boolean = false,
    val plainText: String = "",
    val items: List<ListItem> = emptyList(),
    val rawMarkdown: String = "",
    val formatWarnings: List<String> = emptyList(),
    val isCorrupted: Boolean = false
) {
    /** What is on the list, without the headings of its groups: for counting and previews */
    val things: List<ListItem>
        get() = ListGroups.withoutGroups(items)

    val hasWarnings: Boolean
        get() = formatWarnings.isNotEmpty() || isCorrupted
}

data class Note(
    val id: String,
    val title: String,
    val type: NoteType,
    val color: NoteColor = NoteColor.DEFAULT,
    val category: NoteCategory = NoteCategory.NONE,
    val collectionId: String? = null,
    val rawMarkdown: String,
    val parsedContent: ParsedNoteContent,
    val isPinned: Boolean = false,
    val canEdit: Boolean = true,
    val shareDirection: ShareDirection = ShareDirection.PERSONAL,
    val ownerName: String? = null,
    val sharedWith: List<String> = emptyList(),
    val driveFileId: String? = null,
    val driveModifiedTime: Long? = null,
    val driveMd5Checksum: String? = null,
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val conflictRemoteMarkdown: String? = null,
    val reminderAt: Long? = null,
    val locationAlertEnabled: Boolean = false,
    val targetPlaceId: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
) {
    val isArchived: Boolean
        get() = parsedContent.isArchived

    val isShared: Boolean
        get() = shareDirection != ShareDirection.PERSONAL || sharedWith.isNotEmpty()

    val hasConflict: Boolean
        get() = syncStatus == SyncStatus.CONFLICT && conflictRemoteMarkdown != null

    val hasActiveReminder: Boolean
        get() = reminderAt != null && reminderAt > System.currentTimeMillis()

    val hasActionableItems: Boolean
        get() = !isArchived && when (type) {
            NoteType.CHECKLIST -> parsedContent.things.any { !it.isChecked }
            NoteType.BULLET_LIST -> parsedContent.things.isNotEmpty()
            NoteType.TEXT -> parsedContent.plainText.isNotBlank()
        }
}

data class SavedPlace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val category: NoteCategory,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float = 150f,
    val isEnabled: Boolean = true,
    val isExcluded: Boolean = false,
    val lastTriggeredAt: Long? = null
)

data class DiscoveredStore(
    val name: String,
    val category: NoteCategory,
    val latitude: Double,
    val longitude: Double,
    val distanceMeters: Int
)

data class DriveAccountState(
    val isConnected: Boolean = false,
    val email: String? = null,
    val displayName: String? = null,
    val lastSyncedAt: Long? = null,
    val isSyncing: Boolean = false,
    val lastError: String? = null
)

data class NoteCollection(
    val id: String,
    val title: String,
    val color: NoteColor = NoteColor.DEFAULT,
    val isPinned: Boolean = false,
    val canEdit: Boolean = true,
    val shareDirection: ShareDirection = ShareDirection.PERSONAL,
    val ownerName: String? = null,
    val sharedWith: List<String> = emptyList(),
    val driveFolderId: String? = null,
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isShared: Boolean
        get() = shareDirection != ShareDirection.PERSONAL || sharedWith.isNotEmpty()
}
