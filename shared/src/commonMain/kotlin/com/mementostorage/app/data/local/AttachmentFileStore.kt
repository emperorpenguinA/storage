package com.mementostorage.app.data.local

/**
 * Reads/writes the binary content a PHOTO field points at. [EntryAttachment.localPath] is an
 * opaque key into this store — a filesystem path on Android, an IndexedDB key on wasmJs.
 *
 * Thumbnails are cached separately under a key derived from the attachment id, so they can be
 * found again without storing another device-specific path in the database.
 */
interface AttachmentFileStore {
    suspend fun readBytes(localPath: String): ByteArray?
    suspend fun writeBytes(fileName: String, bytes: ByteArray): String
    suspend fun readThumbnail(attachmentId: String): ByteArray?
    suspend fun writeThumbnail(attachmentId: String, bytes: ByteArray)
}
