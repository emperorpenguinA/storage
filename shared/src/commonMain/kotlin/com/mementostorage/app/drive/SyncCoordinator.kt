package com.mementostorage.app.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class SyncStatus(
    val isSyncing: Boolean = false,
    val lastError: String? = null,
)

/**
 * Decides when [SyncService.syncNow] runs: once when [runAutoSync] starts, again shortly after
 * each [requestSync] (bursts of requests collapse into one sync), and every [periodMillis] to
 * pick up changes made on other devices. Only one sync ever runs at a time.
 */
class SyncCoordinator(
    private val syncService: SyncService,
    private val periodMillis: Long = 5 * 60_000L,
    private val debounceMillis: Long = 3_000L,
) {
    private val mutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    fun requestSync() {
        requests.trySend(Unit)
    }

    suspend fun syncNow(): Result<Unit> = mutex.withLock {
        _status.update { it.copy(isSyncing = true) }
        // Parsing and merging backup.json is CPU work; keep it off Android's main thread.
        val result = withContext(Dispatchers.Default) { syncService.syncNow() }
        _status.value = SyncStatus(
            isSyncing = false,
            lastError = result.exceptionOrNull()?.let { it.message ?: it.toString() },
        )
        result
    }

    /** Runs until cancelled — callers tie it to the user being signed in. */
    suspend fun runAutoSync() {
        while (true) {
            syncNow()
            withTimeoutOrNull(periodMillis) { requests.receive() }
            while (withTimeoutOrNull(debounceMillis) { requests.receive() } != null) Unit
        }
    }
}
