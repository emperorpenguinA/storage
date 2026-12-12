package com.mementostorage.app.ui.components

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface

actual fun decodeImageBitmapOrNull(bytes: ByteArray, maxDimensionPx: Int): ImageBitmap? = runCatching {
    Image.makeFromEncoded(bytes).scaledDownTo(maxDimensionPx).toComposeImageBitmap()
}.getOrNull()

actual fun encodeThumbnailJpegOrNull(bytes: ByteArray, maxDimensionPx: Int): ByteArray? = runCatching {
    Image.makeFromEncoded(bytes).scaledDownTo(maxDimensionPx).encodeToData(EncodedImageFormat.JPEG, 80)?.bytes
}.getOrNull()

/**
 * Camera photos routinely decode to multi-megapixel images; drawing the full-size decode
 * scaled down onto a small raster surface avoids holding that in memory just to shrink it
 * for a thumbnail, mirroring the Android side's BitmapFactory.Options.inSampleSize downscale.
 */
private fun Image.scaledDownTo(maxDimensionPx: Int): Image {
    val longestEdge = maxOf(width, height)
    if (longestEdge <= maxDimensionPx) return this
    val scale = maxDimensionPx.toFloat() / longestEdge
    val targetWidth = (width * scale).toInt().coerceAtLeast(1)
    val targetHeight = (height * scale).toInt().coerceAtLeast(1)
    val surface = Surface.makeRasterN32Premul(targetWidth, targetHeight)
    surface.canvas.drawImageRect(
        this,
        Rect.makeWH(width.toFloat(), height.toFloat()),
        Rect.makeWH(targetWidth.toFloat(), targetHeight.toFloat()),
    )
    return surface.makeImageSnapshot()
}
