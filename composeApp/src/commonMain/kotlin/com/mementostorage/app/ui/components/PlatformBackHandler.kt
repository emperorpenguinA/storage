package com.mementostorage.app.ui.components

import androidx.compose.runtime.Composable

/** Routes the device's own back button/gesture (Android) to [onBack]; a no-op on Web. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)
