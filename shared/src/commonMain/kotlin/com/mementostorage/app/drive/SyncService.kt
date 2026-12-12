package com.mementostorage.app.drive

import com.mementostorage.app.data.local.AttachmentFileStore
import com.mementostorage.app.data.snapshot.AppDataSnapshot
import com.mementostorage.app.data.snapshot.toDomain
import com.mementostorage.app.data.snapshot.toDto
import com.mementostorage.app.domain.model.EntryAttachment
import com.mementostorage.app.domain.repository.AttachmentRepository
import com.mementostorage.app.domain.repository.DriveSettingsRepository
import com.mementostorage.app.domain.repository.EntryRepository
import com.mementostorage.app.domain.repository.LibraryRepository
import com.mementostorage.app.domain.repository.TombstoneRepository
import com.mementostorage.app.util.nowEpochMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json

private const val BACKUP_FILE_NAME = "backup.json"

// Generating a thumbnail means decoding the full-size photo, which on the web runs on the
// page's only thread; spreading a large backlog over several syncs keeps the UI responsive.
private const val MAX_THUMBNAILS_PER_SYNC = 20

/** Shrinks a full-size photo into the small JPEG that list screens show. Null if it can't. */
fun interface ThumbnailEncoder {
    fun encode(imageBytes: ByteArray): ByteArray?
}

/**
 * Keeps this device and the app's Drive folder (see [DriveApiClient.ensureAppFolder]) in step.
 *
 * Drive holds one `backup.json` with every library, field, entry and attachment record, plus
 * the photo files and their thumbnails. [syncNow] merges that file with this device's data
 * record by record (see [SyncMerge]), applies the result here, and writes it back, so a phone
 * and the web app that both sync end up with the same data and neither side's edits are lost.
 */
class SyncService(
    private val driveApiClient: DriveApiClient,
    private val fileStore: AttachmentFileStore,
    private val libraryRepository: LibraryRepository,
    private val entryRepository: EntryRepository,
    private val attachmentRepository: AttachmentRepository,
    private val tombstoneRepository: TombstoneRepository,
    private val driveSettingsRepository: DriveSettingsRepository,
    private val thumbnailEncoder: ThumbnailEncoder? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun syncNow(): Result<Unit> = runCatching {
        val folderId = driveApiClient.ensureAppFolder()

        // Photos go up first so the backup.json written below already knows their Drive ids;
        // otherwise other devices would have nothing to download them from.
        uploadPendingAttachments(folderId)
        uploadMissingThumbnails(folderId)

        val backupFile = driveApiClient.findFileByName(folderId, BACKUP_FILE_NAME)
        val remote = backupFile
            ?.let { json.decodeFromString(AppDataSnapshot.serializer(), driveApiClient.downloadText(it.id)) }
            ?: AppDataSnapshot.EMPTY
        val local = readLocalSnapshot()
        val merged = SyncMerge.merge(local, remote)
        applyToLocal(local, merged)

        val upload = SyncMerge.forUpload(merged)
        if (backupFile == null || upload != SyncMerge.forUpload(remote)) {
            driveApiClient.uploadText(
                parentId = folderId,
                fileName = BACKUP_FILE_NAME,
                mimeType = "application/json",
                content = json.encodeToString(AppDataSnapshot.serializer(), upload),
                existingFileId = backupFile?.id,
            )
        }

        val currentSettings = driveSettingsRepository.observeSettings().first()
        driveSettingsRepository.save(currentSettings.copy(rootFolderId = folderId, lastSyncAt = nowEpochMillis()))
    }

    /**
     * Returns [attachment]'s full-size bytes, downloading them from Drive and caching them
     * locally (updating the stored `localPath`) if this device doesn't have them yet — the
     * normal case for a photo added on another device. Returns null if there's nothing to
     * download from yet (no `driveFileId`) or every download attempt fails.
     *
     * Set [forceRedownload] to skip the local copy, e.g. when it turned out not to decode.
     */
    suspend fun ensureAttachmentBytes(attachment: EntryAttachment, forceRedownload: Boolean = false): ByteArray? {
        if (!forceRedownload) {
            fileStore.readBytes(attachment.localPath)?.let { return it }
        }
        val driveFileId = attachment.driveFileId ?: return null
        val bytes = downloadWithRetries(driveFileId) ?: return null
        val newLocalPath = fileStore.writeBytes(attachment.fileName, bytes)
        val current = attachmentRepository.getAttachment(attachment.id) ?: attachment
        attachmentRepository.upsertAttachment(current.copy(localPath = newLocalPath))
        return bytes
    }

    /**
     * Returns small preview bytes for list rows and field previews, avoiding the full-size
     * download where possible: the locally cached thumbnail, else one made from the local
     * original, else the thumbnail on Drive, and only as a last resort the full-size photo.
     */
    suspend fun ensurePreviewBytes(attachment: EntryAttachment, forceRedownload: Boolean = false): ByteArray? {
        if (!forceRedownload) {
            fileStore.readThumbnail(attachment.id)?.let { return it }
            fileStore.readBytes(attachment.localPath)?.let { original ->
                return makeThumbnail(original)?.also { fileStore.writeThumbnail(attachment.id, it) } ?: original
            }
        }
        attachment.thumbnailDriveFileId?.let { thumbnailId ->
            downloadWithRetries(thumbnailId)?.let { thumbnail ->
                fileStore.writeThumbnail(attachment.id, thumbnail)
                return thumbnail
            }
        }
        return ensureAttachmentBytes(attachment, forceRedownload)
    }

    private suspend fun makeThumbnail(original: ByteArray): ByteArray? {
        val encoder = thumbnailEncoder ?: return null
        return withContext(Dispatchers.Default) { encoder.encode(original) }
    }

    private suspend fun uploadPendingAttachments(folderId: String) {
        attachmentRepository.getPendingAttachments().forEach { attachment ->
            val bytes = fileStore.readBytes(attachment.localPath)
            if (bytes != null) {
                val uploaded = driveApiClient.uploadBytes(folderId, attachment.fileName, attachment.mimeType, bytes)
                attachmentRepository.markSynced(attachment.id, uploaded.id)
            }
        }
    }

    /**
     * Gives already-uploaded photos a thumbnail on Drive, using whatever full-size originals
     * this device has. Photos this device has never downloaded are left to a device that has.
     */
    private suspend fun uploadMissingThumbnails(folderId: String) {
        if (thumbnailEncoder == null) return
        val libraryIds = libraryRepository.observeLibraries().first().map { it.id }
        val candidates = entryRepository.getAllEntries(libraryIds)
            .flatMap { it.attachments }
            .filter { it.driveFileId != null && it.thumbnailDriveFileId == null }

        var uploadedCount = 0
        for (attachment in candidates) {
            if (uploadedCount >= MAX_THUMBNAILS_PER_SYNC) break
            val thumbnail = fileStore.readThumbnail(attachment.id)
                ?: fileStore.readBytes(attachment.localPath)
                    ?.let { makeThumbnail(it) }
                    ?.also { fileStore.writeThumbnail(attachment.id, it) }
                ?: continue
            val uploaded = driveApiClient.uploadBytes(folderId, "thumb_${attachment.id}.jpg", "image/jpeg", thumbnail)
            val current = attachmentRepository.getAttachment(attachment.id) ?: attachment
            attachmentRepository.upsertAttachment(current.copy(thumbnailDriveFileId = uploaded.id))
            uploadedCount++
            yield()
        }
    }

    private suspend fun readLocalSnapshot(): AppDataSnapshot {
        val libraries = libraryRepository.observeLibraries().first()
        val entries = entryRepository.getAllEntries(libraries.map { it.id })
        return AppDataSnapshot(
            libraries = libraries.map { it.toDto() },
            fields = libraries.flatMap { it.fields }.map { it.toDto() },
            entries = entries.map { it.toDto() },
            attachments = entries.flatMap { it.attachments }.map { it.toDto() },
            tombstones = tombstoneRepository.getAll().map { it.toDto() },
        )
    }

    /** Writes only what [merged] actually changed, so an idle sync touches nothing locally. */
    private suspend fun applyToLocal(local: AppDataSnapshot, merged: AppDataSnapshot) {
        val localLibraries = local.libraries.associateBy { it.id }
        val localFieldsByLibrary = local.fields.groupBy { it.libraryId }
        val mergedFieldsByLibrary = merged.fields.groupBy { it.libraryId }
        merged.libraries.forEach { library ->
            val mergedFields = mergedFieldsByLibrary[library.id].orEmpty().sortedBy { it.position }
            val localFields = localFieldsByLibrary[library.id].orEmpty().sortedBy { it.position }
            if (localLibraries[library.id] != library || localFields != mergedFields) {
                libraryRepository.upsertLibrary(library.toDomain(mergedFields.map { it.toDomain() }))
            }
        }

        val localEntries = local.entries.associateBy { it.id }
        merged.entries.forEach { entry ->
            if (localEntries[entry.id] != entry) entryRepository.upsertEntry(entry.toDomain(emptyList()))
        }

        val localAttachments = local.attachments.associateBy { it.id }
        merged.attachments.forEach { attachment ->
            if (localAttachments[attachment.id] != attachment) attachmentRepository.upsertAttachment(attachment.toDomain())
        }

        val mergedAttachmentIds = merged.attachments.map { it.id }.toSet()
        val mergedEntryIds = merged.entries.map { it.id }.toSet()
        val mergedLibraryIds = merged.libraries.map { it.id }.toSet()
        local.attachments.filterNot { it.id in mergedAttachmentIds }.forEach { attachmentRepository.deleteAttachment(it.id) }
        local.entries.filterNot { it.id in mergedEntryIds }.forEach { entryRepository.deleteEntry(it.id) }
        local.libraries.filterNot { it.id in mergedLibraryIds }.forEach { libraryRepository.deleteLibrary(it.id) }

        // The deletes above record fresh tombstones stamped "now"; put back the merged set
        // so every deletion keeps the time it originally happened.
        tombstoneRepository.replaceAll(merged.tombstones.map { it.toDomain() })
    }

    /**
     * A list screen's photo thumbnails all start downloading at once, so a transient failure
     * (a momentary network hiccup, a rate-limit response on a burst of concurrent requests) is
     * common enough to be worth a couple of quick retries rather than leaving that one thumbnail
     * permanently blank until the next full app restart.
     */
    private suspend fun downloadWithRetries(fileId: String, attempts: Int = 3): ByteArray? {
        repeat(attempts) { attempt ->
            runCatching { driveApiClient.downloadBytes(fileId) }.getOrNull()?.let { return it }
            if (attempt < attempts - 1) delay(500L * (attempt + 1))
        }
        return null
    }
}
