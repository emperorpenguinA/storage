package com.mementostorage.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mementostorage.app.di.AppContainer
import com.mementostorage.app.domain.model.EntryAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val FULL_SCREEN_MAX_PX = 1600

/**
 * A small square preview of a PHOTO field's attachment. It loads the small thumbnail (see
 * [com.mementostorage.app.drive.SyncService.ensurePreviewBytes]) rather than the full-size
 * photo, and shows a placeholder icon while loading or if nothing can be shown.
 *
 * [enlargeOnClick] and [enlargeOnLongClick] each open the photo full-screen in a dialog (tap
 * the dialog's background or its close button to dismiss) on a plain tap or a long-press,
 * respectively; only then is the full-size photo fetched. [onClick] fires on a plain tap
 * alongside (or instead of, if [enlargeOnClick] is left off) enlarging — pass the list row's
 * own "open this record" callback there so a list thumbnail keeps tapping-opens-the-record
 * behavior while a long-press enlarges it instead of the two gestures fighting over which
 * element owns the touch.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoThumbnail(
    container: AppContainer,
    attachment: EntryAttachment?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    enlargeOnClick: Boolean = false,
    enlargeOnLongClick: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    var preview by remember(attachment?.id) { mutableStateOf<ImageBitmap?>(null) }
    var showFullScreen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val previewPx = remember(size, density) {
        with(density) { (size.toPx() * 2).toInt() }.coerceIn(96, THUMBNAIL_MAX_PX)
    }

    LaunchedEffect(attachment?.id, attachment?.localPath, attachment?.thumbnailDriveFileId, attachment?.driveFileId, previewPx) {
        val currentAttachment = attachment
        if (currentAttachment == null) {
            preview = null
            return@LaunchedEffect
        }
        preview = container.imageBitmapCache.get(currentAttachment.id, previewPx)
            ?: loadBitmap(previewPx) { force -> container.syncService.ensurePreviewBytes(currentAttachment, force) }
                ?.also { container.imageBitmapCache.put(currentAttachment.id, previewPx, it) }
    }

    val decoded = preview
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .let {
                when {
                    decoded == null -> it
                    enlargeOnLongClick -> it.combinedClickable(
                        onClick = { if (enlargeOnClick) showFullScreen = true else onClick?.invoke() },
                        onLongClick = { showFullScreen = true },
                    )
                    enlargeOnClick -> it.clickable { showFullScreen = true }
                    onClick != null -> it.clickable(onClick = onClick)
                    else -> it
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (decoded != null) {
            Image(
                bitmap = decoded,
                contentDescription = attachment?.fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size),
            )
        } else {
            Icon(
                Icons.Default.Photo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showFullScreen && decoded != null && attachment != null) {
        FullScreenPhotoDialog(container, attachment, preview = decoded, onDismiss = { showFullScreen = false })
    }
}

/** Shows [preview] stretched right away, then swaps in the full-size photo once it has loaded. */
@Composable
private fun FullScreenPhotoDialog(container: AppContainer, attachment: EntryAttachment, preview: ImageBitmap, onDismiss: () -> Unit) {
    var full by remember(attachment.id) { mutableStateOf(container.imageBitmapCache.get(attachment.id, FULL_SCREEN_MAX_PX)) }
    var loading by remember(attachment.id) { mutableStateOf(full == null) }
    LaunchedEffect(attachment.id) {
        if (full != null) return@LaunchedEffect
        full = loadBitmap(FULL_SCREEN_MAX_PX) { force -> container.syncService.ensureAttachmentBytes(attachment, force) }
            ?.also { container.imageBitmapCache.put(attachment.id, FULL_SCREEN_MAX_PX, it) }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.9f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = full ?: preview,
                contentDescription = attachment.fileName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            if (loading) {
                CircularProgressIndicator(color = Color.White)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Default.Close, contentDescription = "閉じる", tint = Color.White)
            }
        }
    }
}

/**
 * Fetches bytes with [fetch] and decodes them off the main thread. If bytes arrive but don't
 * decode (e.g. a stale, corrupt local copy), it fetches once more bypassing local copies.
 */
private suspend fun loadBitmap(
    maxDimensionPx: Int,
    fetch: suspend (forceRedownload: Boolean) -> ByteArray?,
): ImageBitmap? {
    suspend fun decode(bytes: ByteArray) = withContext(Dispatchers.Default) { decodeImageBitmapOrNull(bytes, maxDimensionPx) }
    val firstBytes = fetch(false) ?: return null
    return decode(firstBytes) ?: fetch(true)?.let { decode(it) }
}
