package com.mementostorage.app.ui.components

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Decodes an encoded image (JPEG/PNG/etc.) into a bitmap Compose can draw, or null if it can't
 * be decoded. [maxDimensionPx] caps the decoded bitmap's longest edge — camera photos are
 * routinely 3000-5000px on a side, and decoding one at full resolution just to shrink it down
 * to a 48dp list thumbnail wastes both CPU and memory badly enough to visibly stall scrolling.
 * Pass a generous cap (or a very large one) when the caller actually needs detail, e.g. a
 * full-screen preview.
 */
expect fun decodeImageBitmapOrNull(bytes: ByteArray, maxDimensionPx: Int): ImageBitmap?

/** Longest edge of the thumbnails uploaded next to each photo; enough for a list row or field preview. */
const val THUMBNAIL_MAX_PX = 480

/**
 * Re-encodes a photo as a small JPEG whose longest edge is at most [maxDimensionPx], already
 * upright (EXIF orientation applied), or null if it can't be decoded.
 */
expect fun encodeThumbnailJpegOrNull(bytes: ByteArray, maxDimensionPx: Int): ByteArray?
