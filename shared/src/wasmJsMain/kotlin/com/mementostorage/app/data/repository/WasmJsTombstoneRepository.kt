package com.mementostorage.app.data.repository

import com.mementostorage.app.data.local.WasmJsLocalStore
import com.mementostorage.app.data.snapshot.TombstoneDto
import com.mementostorage.app.data.snapshot.toDomain
import com.mementostorage.app.data.snapshot.toDto
import com.mementostorage.app.domain.model.Tombstone
import com.mementostorage.app.domain.model.TombstoneKind
import com.mementostorage.app.domain.repository.TombstoneRepository
import com.mementostorage.app.util.nowEpochMillis

class WasmJsTombstoneRepository(private val store: WasmJsLocalStore) : TombstoneRepository {

    override suspend fun getAll(): List<Tombstone> = store.snapshot.value.tombstones.map { it.toDomain() }

    override suspend fun replaceAll(tombstones: List<Tombstone>) {
        store.update { snapshot -> snapshot.copy(tombstones = tombstones.map { it.toDto() }) }
    }
}

internal fun List<TombstoneDto>.withTombstone(kind: TombstoneKind, id: String): List<TombstoneDto> =
    filterNot { it.kind == kind.name && it.id == id } + TombstoneDto(kind.name, id, nowEpochMillis())
