package com.mementostorage.app.drive

import com.mementostorage.app.data.snapshot.AppDataSnapshot
import com.mementostorage.app.data.snapshot.AttachmentDto
import com.mementostorage.app.data.snapshot.EntryDto
import com.mementostorage.app.data.snapshot.FieldDto
import com.mementostorage.app.data.snapshot.LibraryDto
import com.mementostorage.app.data.snapshot.TombstoneDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncMergeTest {

    private fun library(id: String = "lib", name: String = "鉱石", updatedAt: Long = 1) =
        LibraryDto(id = id, name = name, description = "", iconKey = "folder", createdAt = 1, updatedAt = updatedAt)

    private fun field(id: String, libraryId: String = "lib", name: String = "名前", position: Int = 0) =
        FieldDto(id = id, libraryId = libraryId, name = name, type = "TEXT", position = position, isRequired = false)

    private fun entry(id: String, value: String, updatedAt: Long, libraryId: String = "lib") =
        EntryDto(id = id, libraryId = libraryId, values = mapOf("f1" to value), createdAt = 1, updatedAt = updatedAt)

    private fun attachment(
        id: String,
        entryId: String,
        localPath: String = "",
        driveFileId: String? = null,
        thumbnailDriveFileId: String? = null,
        syncState: String = if (driveFileId != null) "SYNCED" else "PENDING",
    ) = AttachmentDto(
        id = id,
        entryId = entryId,
        fieldId = "photo",
        fileName = "$id.jpg",
        localPath = localPath,
        mimeType = "image/jpeg",
        driveFileId = driveFileId,
        syncState = syncState,
        createdAt = 1,
        thumbnailDriveFileId = thumbnailDriveFileId,
    )

    private fun snapshot(
        libraries: List<LibraryDto> = listOf(library()),
        fields: List<FieldDto> = listOf(field("f1")),
        entries: List<EntryDto> = emptyList(),
        attachments: List<AttachmentDto> = emptyList(),
        tombstones: List<TombstoneDto> = emptyList(),
    ) = AppDataSnapshot(libraries, fields, entries, attachments, tombstones = tombstones)

    @Test
    fun editsToDifferentEntriesOnEachDeviceAreBothKept() {
        val local = snapshot(entries = listOf(entry("a", "phone edit", updatedAt = 20), entry("b", "old", updatedAt = 10)))
        val remote = snapshot(entries = listOf(entry("a", "old", updatedAt = 10), entry("b", "web edit", updatedAt = 30)))

        val merged = SyncMerge.merge(local, remote)

        assertEquals(
            mapOf("a" to "phone edit", "b" to "web edit"),
            merged.entries.associate { it.id to it.values.getValue("f1") },
        )
    }

    @Test
    fun theLaterEditOfTheSameEntryWins() {
        val local = snapshot(entries = listOf(entry("a", "phone", updatedAt = 50)))
        val remote = snapshot(entries = listOf(entry("a", "web", updatedAt = 40)))

        assertEquals("phone", SyncMerge.merge(local, remote).entries.single().values["f1"])
        assertEquals("phone", SyncMerge.merge(remote, local).entries.single().values["f1"])
    }

    @Test
    fun recordsOnlyOnOneSideAreAdded() {
        val local = snapshot(entries = listOf(entry("a", "phone only", updatedAt = 1)))
        val remote = snapshot(
            libraries = listOf(library(), library(id = "lib2", name = "本")),
            fields = listOf(field("f1"), field("g1", libraryId = "lib2")),
            entries = listOf(entry("b", "web only", updatedAt = 1, libraryId = "lib2")),
        )

        val merged = SyncMerge.merge(local, remote)

        assertEquals(setOf("lib", "lib2"), merged.libraries.map { it.id }.toSet())
        assertEquals(setOf("a", "b"), merged.entries.map { it.id }.toSet())
        assertEquals(setOf("f1", "g1"), merged.fields.map { it.id }.toSet())
    }

    @Test
    fun anEntryDeletedOnOneDeviceIsRemovedEverywhere() {
        val local = snapshot(tombstones = listOf(TombstoneDto("ENTRY", "a", deletedAt = 100)))
        val remote = snapshot(
            entries = listOf(entry("a", "x", updatedAt = 50)),
            attachments = listOf(attachment("p", entryId = "a", driveFileId = "d1")),
        )

        val merged = SyncMerge.merge(local, remote)

        assertEquals(emptyList(), merged.entries)
        assertEquals(emptyList(), merged.attachments)
        assertEquals(listOf(TombstoneDto("ENTRY", "a", 100)), merged.tombstones)
    }

    @Test
    fun anEntryEditedAfterItWasDeletedElsewhereSurvives() {
        val local = snapshot(tombstones = listOf(TombstoneDto("ENTRY", "a", deletedAt = 100)))
        val remote = snapshot(entries = listOf(entry("a", "edited later", updatedAt = 200)))

        assertEquals("edited later", SyncMerge.merge(local, remote).entries.single().values["f1"])
    }

    @Test
    fun aDeletedLibraryTakesItsEntriesAndAttachmentsWithIt() {
        val local = snapshot(libraries = emptyList(), fields = emptyList(), tombstones = listOf(TombstoneDto("LIBRARY", "lib", deletedAt = 100)))
        val remote = snapshot(
            entries = listOf(entry("a", "x", updatedAt = 150)),
            attachments = listOf(attachment("p", entryId = "a", driveFileId = "d1")),
        )

        val merged = SyncMerge.merge(local, remote)

        assertEquals(emptyList(), merged.libraries)
        assertEquals(emptyList(), merged.fields)
        assertEquals(emptyList(), merged.entries)
        assertEquals(emptyList(), merged.attachments)
    }

    @Test
    fun fieldsComeFromWhicheverSideChangedTheLibraryLast() {
        val local = snapshot(libraries = listOf(library(updatedAt = 10)), fields = listOf(field("f1", name = "名前")))
        val remote = snapshot(
            libraries = listOf(library(updatedAt = 20)),
            fields = listOf(field("f1", name = "名称"), field("f2", name = "産地", position = 1)),
        )

        val merged = SyncMerge.merge(local, remote)

        assertEquals(listOf("名称", "産地"), merged.fields.sortedBy { it.position }.map { it.name })
    }

    @Test
    fun attachmentsKeepThisDevicesFileButGainDriveIdsFromTheOtherSide() {
        val local = snapshot(
            entries = listOf(entry("a", "x", updatedAt = 1)),
            attachments = listOf(attachment("p", entryId = "a", localPath = "/data/p.jpg", driveFileId = "d1")),
        )
        val remote = snapshot(
            entries = listOf(entry("a", "x", updatedAt = 1)),
            attachments = listOf(
                attachment("p", entryId = "a", localPath = "idb-key", driveFileId = "d1", thumbnailDriveFileId = "t1"),
                attachment("q", entryId = "a", localPath = "elsewhere", driveFileId = "d2"),
                attachment("r", entryId = "a", localPath = "elsewhere"),
            ),
        )

        val merged = SyncMerge.merge(local, remote).attachments.associateBy { it.id }

        assertEquals("/data/p.jpg", merged.getValue("p").localPath)
        assertEquals("t1", merged.getValue("p").thumbnailDriveFileId)
        assertEquals("", merged.getValue("q").localPath)
        assertEquals("SYNCED", merged.getValue("q").syncState)
        assertEquals("", merged.getValue("r").localPath)
        assertEquals("PENDING", merged.getValue("r").syncState)
        assertNull(merged.getValue("r").driveFileId)
    }

    @Test
    fun tombstonesFromBothSidesAreCombinedKeepingTheLatestTime() {
        val local = snapshot(tombstones = listOf(TombstoneDto("ENTRY", "a", 5), TombstoneDto("ENTRY", "b", 9)))
        val remote = snapshot(tombstones = listOf(TombstoneDto("ENTRY", "a", 7)))

        assertEquals(
            setOf(TombstoneDto("ENTRY", "a", 7), TombstoneDto("ENTRY", "b", 9)),
            SyncMerge.merge(local, remote).tombstones.toSet(),
        )
    }

    @Test
    fun syncingAgainWithNothingChangedNeedsNoUpload() {
        val remote = snapshot(
            entries = listOf(entry("a", "x", updatedAt = 1)),
            attachments = listOf(attachment("p", entryId = "a", localPath = "", driveFileId = "d1", thumbnailDriveFileId = "t1")),
            tombstones = listOf(TombstoneDto("ENTRY", "z", 3)),
        )
        // This device already holds the same data, with its own file path for the photo.
        val local = remote.copy(attachments = remote.attachments.map { it.copy(localPath = "/data/p.jpg") })

        val merged = SyncMerge.merge(local, remote)

        assertEquals(SyncMerge.forUpload(remote), SyncMerge.forUpload(merged))
    }

    @Test
    fun twoDevicesConvergeAfterEachHasSynced() {
        val phone = snapshot(
            entries = listOf(entry("a", "phone", updatedAt = 30), entry("c", "phone new", updatedAt = 5)),
            tombstones = listOf(TombstoneDto("ENTRY", "d", 40)),
        )
        val web = snapshot(entries = listOf(entry("a", "web", updatedAt = 20), entry("b", "web new", updatedAt = 5), entry("d", "gone", updatedAt = 10)))

        // The phone syncs first against an empty Drive, then the web, then the phone again.
        val drive1 = SyncMerge.forUpload(SyncMerge.merge(phone, AppDataSnapshot.EMPTY))
        val webAfter = SyncMerge.merge(web, drive1)
        val drive2 = SyncMerge.forUpload(webAfter)
        val phoneAfter = SyncMerge.merge(phone, drive2)

        assertEquals(SyncMerge.forUpload(webAfter), SyncMerge.forUpload(phoneAfter))
        assertEquals(setOf("a", "b", "c"), phoneAfter.entries.map { it.id }.toSet())
        assertEquals("phone", phoneAfter.entries.single { it.id == "a" }.values["f1"])
    }
}
