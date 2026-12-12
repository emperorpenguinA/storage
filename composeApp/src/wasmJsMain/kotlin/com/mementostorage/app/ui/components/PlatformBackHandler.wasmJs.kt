package com.mementostorage.app.ui.components

import androidx.compose.runtime.Composable

// The app keeps its own in-memory back stack and never touches browser history, so the
// browser's back button has nothing in-app to map to.
@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit
