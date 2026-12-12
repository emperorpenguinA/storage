package com.mementostorage.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mementostorage.app.auth.rememberGoogleAuthClient
import com.mementostorage.app.di.rememberAppContainer
import com.mementostorage.app.ui.screens.EntryEditorScreen
import com.mementostorage.app.ui.screens.EntryListScreen
import com.mementostorage.app.ui.screens.LibraryEditorScreen
import com.mementostorage.app.ui.screens.LibraryListScreen
import com.mementostorage.app.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

/**
 * Root composable, identical on Android and web. Navigation is a plain in-memory back stack
 * (no navigation-compose dependency) since a handful of screens don't need deep-linking or
 * saved-instance-state restoration to be useful.
 */
@Composable
fun App() {
    MaterialTheme(typography = rememberJapaneseTypography()) {
        Surface(modifier = Modifier) {
            val authClient = rememberGoogleAuthClient()
            val container = rememberAppContainer(authClient)
            val authState by authClient.authState.collectAsState()
            val scope = rememberCoroutineScope()

            // Keeps this device and Drive in step for as long as the user stays signed in.
            LaunchedEffect(authState.isSignedIn) {
                if (authState.isSignedIn) container.syncCoordinator.runAutoSync()
            }

            var backStack by remember { mutableStateOf(listOf<Screen>(Screen.LibraryList)) }
            fun push(screen: Screen) {
                backStack = backStack + screen
            }
            fun pop() {
                if (backStack.size <= 1) return
                val leaving = backStack.last()
                backStack = backStack.dropLast(1)
                if (leaving is Screen.EntryEditor || leaving is Screen.LibraryEditor) {
                    container.syncCoordinator.requestSync()
                }
            }

            Column(modifier = Modifier.fillMaxSize()) {
                if (authState.sessionExpired) {
                    ReconnectBanner(onReconnect = { scope.launch { authClient.signIn() } })
                }
                Box(modifier = Modifier.weight(1f)) {
                    when (val screen = backStack.last()) {
                        is Screen.LibraryList -> LibraryListScreen(
                            container = container,
                            onOpenLibrary = { push(Screen.EntryList(it)) },
                            onCreateLibrary = { push(Screen.LibraryEditor(libraryId = null)) },
                            onEditLibrary = { push(Screen.LibraryEditor(libraryId = it)) },
                            onOpenSettings = { push(Screen.Settings) },
                        )

                        is Screen.LibraryEditor -> LibraryEditorScreen(
                            container = container,
                            libraryId = screen.libraryId,
                            onDone = { pop() },
                        )

                        is Screen.EntryList -> EntryListScreen(
                            container = container,
                            libraryId = screen.libraryId,
                            onBack = { pop() },
                            onEditSchema = { push(Screen.LibraryEditor(libraryId = screen.libraryId)) },
                            onOpenEntry = { entryId -> push(Screen.EntryEditor(libraryId = screen.libraryId, entryId = entryId)) },
                            onCreateEntry = { push(Screen.EntryEditor(libraryId = screen.libraryId, entryId = null)) },
                        )

                        is Screen.EntryEditor -> EntryEditorScreen(
                            container = container,
                            libraryId = screen.libraryId,
                            entryId = screen.entryId,
                            onDone = { pop() },
                        )

                        is Screen.Settings -> SettingsScreen(
                            container = container,
                            authClient = authClient,
                            onBack = { pop() },
                        )
                    }
                }
            }
        }
    }
}

/** Shown when the Google session lapsed (Web: about every hour); sync is paused until reconnecting. */
@Composable
private fun ReconnectBanner(onReconnect: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Google との接続が切れたため、同期を止めています",
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReconnect) { Text("再接続") }
        }
    }
}
