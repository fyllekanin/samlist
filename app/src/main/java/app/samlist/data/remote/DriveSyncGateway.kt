package app.samlist.data.remote

import app.samlist.data.model.DriveAccountState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Abstraction over Google Drive sync and sharing operations (both individual notes and collection folders).
 */
interface DriveSyncGateway {
    val accountState: StateFlow<DriveAccountState>
    val isConnected: Boolean
        get() = accountState.value.isConnected

    /** [quiet]: one of the regular looks while the app is open, not shown unless something is really wrong */
    suspend fun syncAll(explicitAccessToken: String? = null, quiet: Boolean = false): Result<Unit>
    suspend fun pushSingleNote(noteId: String, forceOverwrite: Boolean = false): Result<Unit>
    suspend fun pullSingleNote(noteId: String): Result<Boolean> = Result.success(false)
    suspend fun shareNoteWithEmail(noteId: String, email: String): Result<Unit>
    suspend fun shareNoteWithEmail(noteId: String, email: String, role: String): Result<Unit> =
        shareNoteWithEmail(noteId, email)
    suspend fun revokeShare(noteId: String, email: String): Result<Unit>
    suspend fun deleteRemoteNote(driveFileId: String): Result<Unit>

    suspend fun shareCollectionWithEmail(collectionId: String, email: String): Result<Unit> = Result.success(Unit)
    suspend fun shareCollectionWithEmail(collectionId: String, email: String, role: String): Result<Unit> =
        shareCollectionWithEmail(collectionId, email)
    suspend fun revokeCollectionShare(collectionId: String, email: String): Result<Unit> = Result.success(Unit)
    suspend fun deleteRemoteCollection(driveFolderId: String): Result<Unit> = Result.success(Unit)
    suspend fun moveRemoteNoteToCollection(
        driveFileId: String,
        targetCollectionId: String?,
        previousCollectionId: String?
    ): Result<Unit> = Result.success(Unit)
    fun clearCachedAccountState() = Unit

    /** Whether a file or folder this device doesn't have really is deleted in the cloud; false when that can't be told */
    suspend fun isGoneFromCloud(fileId: String): Boolean = false

    /** App-private JSON file in the connected cloud's Samlist folder (e.g. synced share-link records). */
    suspend fun readSidecarFile(name: String): Result<String?> =
        Result.failure(UnsupportedOperationException("No cloud connected"))
    suspend fun writeSidecarFile(name: String, content: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("No cloud connected"))
}

class LocalOnlyDriveSyncGateway : DriveSyncGateway {
    override val accountState: StateFlow<DriveAccountState> = MutableStateFlow(DriveAccountState())
    override suspend fun syncAll(explicitAccessToken: String?, quiet: Boolean): Result<Unit> = Result.success(Unit)
    override suspend fun pushSingleNote(noteId: String, forceOverwrite: Boolean): Result<Unit> = Result.success(Unit)
    override suspend fun shareNoteWithEmail(noteId: String, email: String): Result<Unit> = Result.success(Unit)
    override suspend fun revokeShare(noteId: String, email: String): Result<Unit> = Result.success(Unit)
    override suspend fun deleteRemoteNote(driveFileId: String): Result<Unit> = Result.success(Unit)
}
