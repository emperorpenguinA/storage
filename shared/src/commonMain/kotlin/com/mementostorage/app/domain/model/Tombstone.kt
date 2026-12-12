package com.mementostorage.app.domain.model

enum class TombstoneKind {
    LIBRARY,
    ENTRY;

    companion object {
        fun fromStorageName(name: String): TombstoneKind = entries.firstOrNull { it.name == name } ?: ENTRY
    }
}

/**
 * Remembers that a library or entry was deleted (and when), so that merging with another
 * device's copy during sync removes it there too instead of bringing it back.
 */
data class Tombstone(
    val kind: TombstoneKind,
    val id: String,
    val deletedAt: Long,
)
