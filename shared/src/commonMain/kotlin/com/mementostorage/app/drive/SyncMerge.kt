package com.mementostorage.app.drive

import com.mementostorage.app.data.snapshot.AppDataSnapshot
import com.mementostorage.app.data.snapshot.AttachmentDto
import com.mementostorage.app.data.snapshot.TombstoneDto
import com.mementostorage.app.domain.model.SyncState
import com.mementostorage.app.domain.model.TombstoneKind

/**
 * Two-way merge of this device's data with the copy on Drive.
 *
 * Each library (together with its fields) and each entry is resolved on its own, taking
 * whichever side changed it last, so edits to different records on two devices both survive.
 * Ties keep the local copy. A tombstone removes its record unless the record was changed
 * again after the deletion; entries of a removed library, and attachments of a removed entry,
 * go with it.
 *
 * Attachments never change apart from gaining Drive ids, so both sides are combined. Their
 * `localPath` and `syncState` only mean something on the device that holds the file, so they
 * always come from [local].
 */
internal object SyncMerge {

    fun merge(local: AppDataSnapshot, remote: AppDataSnapshot): AppDataSnapshot {
        val tombstones = (local.tombstones + remote.tombstones)
            .groupBy { it.kind to it.id }
            .map { (_, sameRecord) -> sameRecord.maxBy { it.deletedAt } }
        val deletedAt = tombstones.associate { (it.kind to it.id) to it.deletedAt }
        fun isDeleted(kind: TombstoneKind, id: String, updatedAt: Long): Boolean =
            deletedAt[kind.name to id]?.let { it >= updatedAt } == true

        val localLibraries = local.libraries.associateBy { it.id }
        val remoteLibraries = remote.libraries.associateBy { it.id }
        val libraries = (localLibraries.keys + remoteLibraries.keys).mapNotNull { id ->
            val localLibrary = localLibraries[id]
            val remoteLibrary = remoteLibraries[id]
            val takeRemote = localLibrary == null || (remoteLibrary != null && remoteLibrary.updatedAt > localLibrary.updatedAt)
            val winner = if (takeRemote) remoteLibrary!! else localLibrary!!
            if (isDeleted(TombstoneKind.LIBRARY, id, winner.updatedAt)) null else winner to takeRemote
        }
        val libraryIds = libraries.map { it.first.id }.toSet()
        val fields = libraries.flatMap { (library, takeRemote) ->
            (if (takeRemote) remote.fields else local.fields).filter { it.libraryId == library.id }
        }

        val localEntries = local.entries.associateBy { it.id }
        val remoteEntries = remote.entries.associateBy { it.id }
        val entries = (localEntries.keys + remoteEntries.keys).mapNotNull { id ->
            val localEntry = localEntries[id]
            val remoteEntry = remoteEntries[id]
            val winner = when {
                localEntry == null -> remoteEntry!!
                remoteEntry != null && remoteEntry.updatedAt > localEntry.updatedAt -> remoteEntry
                else -> localEntry
            }
            winner.takeIf { it.libraryId in libraryIds && !isDeleted(TombstoneKind.ENTRY, id, it.updatedAt) }
        }
        val entryIds = entries.map { it.id }.toSet()

        val localAttachments = local.attachments.associateBy { it.id }
        val remoteAttachments = remote.attachments.associateBy { it.id }
        val attachments = (localAttachments.keys + remoteAttachments.keys).mapNotNull { id ->
            val localAttachment = localAttachments[id]
            val remoteAttachment = remoteAttachments[id]
            val base = localAttachment ?: remoteAttachment!!.copy(localPath = "", syncState = SyncState.PENDING.name)
            val driveFileId = localAttachment?.driveFileId ?: remoteAttachment?.driveFileId
            base.copy(
                driveFileId = driveFileId,
                thumbnailDriveFileId = localAttachment?.thumbnailDriveFileId ?: remoteAttachment?.thumbnailDriveFileId,
                syncState = if (driveFileId != null) SyncState.SYNCED.name else base.syncState,
            ).takeIf { it.entryId in entryIds }
        }

        return AppDataSnapshot(
            libraries = libraries.map { it.first },
            fields = fields,
            entries = entries,
            attachments = attachments,
            driveSettings = local.driveSettings,
            tombstones = tombstones,
        )
    }

    /**
     * What gets written to Drive: device-only details dropped and every list in a fixed order,
     * so comparing it with what's already on Drive tells whether an upload is needed at all.
     */
    fun forUpload(snapshot: AppDataSnapshot): AppDataSnapshot = AppDataSnapshot(
        libraries = snapshot.libraries.sortedBy { it.id },
        fields = snapshot.fields.sortedWith(compareBy({ it.libraryId }, { it.position }, { it.id })),
        entries = snapshot.entries.sortedBy { it.id },
        attachments = snapshot.attachments.map(AttachmentDto::withoutDeviceDetails).sortedBy { it.id },
        driveSettings = null,
        tombstones = snapshot.tombstones.sortedWith(compareBy<TombstoneDto>({ it.kind }, { it.id })),
    )
}

private fun AttachmentDto.withoutDeviceDetails(): AttachmentDto = copy(
    localPath = "",
    syncState = if (driveFileId != null) SyncState.SYNCED.name else SyncState.PENDING.name,
)
