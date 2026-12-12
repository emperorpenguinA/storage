package com.mementostorage.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mementostorage.app.auth.GoogleAuthClient
import com.mementostorage.app.di.AppContainer
import com.mementostorage.app.domain.model.DriveAccountSettings
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import com.mementostorage.app.ui.components.PlatformBackHandler

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    authClient: GoogleAuthClient,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val authState by authClient.authState.collectAsState()
    val driveSettings by container.driveSettingsRepository.observeSettings().collectAsState(initial = DriveAccountSettings.EMPTY)
    val syncStatus by container.syncCoordinator.status.collectAsState()

    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    PlatformBackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("設定") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text("Google Drive 同期", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            if (authState.isSignedIn) {
                Text("接続中${authState.accountEmail?.let { ": $it" } ?: ""}")
                driveSettings.lastSyncAt?.let { lastSync ->
                    Text("最終同期: ${formatSyncTimestamp(lastSync)}")
                }
                Spacer(Modifier.height(12.dp))

                Text("自動同期: オン（編集を終えたときと、5分ごとに同期します）")
                Spacer(Modifier.height(4.dp))
                when {
                    syncStatus.isSyncing -> Text("同期中…")
                    syncStatus.lastError != null -> Text("前回の同期に失敗しました: ${syncStatus.lastError}", color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = {
                        scope.launch {
                            statusMessage = null
                            val result = container.syncCoordinator.syncNow()
                            statusMessage = if (result.isSuccess) "同期しました" else null
                        }
                    },
                    enabled = !busy && !syncStatus.isSyncing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("今すぐ同期")
                }

                Spacer(Modifier.height(8.dp))

                OutlinedButton(
                    onClick = { scope.launch { authClient.signOut() } },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Google アカウントを切断")
                }
            } else {
                Text("Google Drive を接続すると、スマホと Web で同じデータを自動で同期できます。")
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            statusMessage = null
                            try {
                                val result = authClient.signIn()
                                if (result.isFailure) {
                                    statusMessage = "ログインに失敗しました: ${result.exceptionOrNull()?.message}"
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Google でログイン")
                }
            }

            if (busy) {
                Spacer(Modifier.height(12.dp))
                CircularProgressIndicator()
            }
            statusMessage?.let {
                Spacer(Modifier.height(12.dp))
                Text(it)
            }
            authState.authError?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** [DriveAccountSettings.lastSyncAt] is a raw epoch-millis timestamp; format it for display. */
private fun formatSyncTimestamp(epochMillis: Long): String {
    val dateTime = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.currentSystemDefault())
    fun Int.pad() = toString().padStart(2, '0')
    return "${dateTime.year}/${dateTime.monthNumber.pad()}/${dateTime.dayOfMonth.pad()} " +
        "${dateTime.hour.pad()}:${dateTime.minute.pad()}"
}
