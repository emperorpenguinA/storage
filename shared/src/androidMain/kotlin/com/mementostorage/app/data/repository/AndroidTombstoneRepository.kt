package com.mementostorage.app.data.repository

import com.mementostorage.app.db.AppDatabase
import com.mementostorage.app.domain.model.Tombstone
import com.mementostorage.app.domain.model.TombstoneKind
import com.mementostorage.app.domain.repository.TombstoneRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidTombstoneRepository(
    private val database: AppDatabase,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : TombstoneRepository {

    override suspend fun getAll(): List<Tombstone> = withContext(ioDispatcher) {
        database.tombstoneQueries.selectAllTombstones().executeAsList().map {
            Tombstone(TombstoneKind.fromStorageName(it.kind), it.id, it.deletedAt)
        }
    }

    override suspend fun replaceAll(tombstones: List<Tombstone>) {
        withContext(ioDispatcher) {
            database.transaction {
                database.tombstoneQueries.deleteAllTombstones()
                tombstones.forEach { database.tombstoneQueries.upsertTombstone(it.kind.name, it.id, it.deletedAt) }
            }
        }
    }
}
