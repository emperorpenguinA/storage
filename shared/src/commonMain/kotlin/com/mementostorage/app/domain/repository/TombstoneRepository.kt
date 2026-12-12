package com.mementostorage.app.domain.repository

import com.mementostorage.app.domain.model.Tombstone

/**
 * Deletion records for sync. Repositories add one whenever a library or entry is deleted;
 * [replaceAll] lets a sync install the merged set from all devices.
 */
interface TombstoneRepository {
    suspend fun getAll(): List<Tombstone>
    suspend fun replaceAll(tombstones: List<Tombstone>)
}
