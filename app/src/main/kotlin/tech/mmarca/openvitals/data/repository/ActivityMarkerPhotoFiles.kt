package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.math.roundToInt

internal const val MaxMarkerPhotos = 12
internal const val MaxMarkerPhotoBytes = 512 * 1024
private const val MaxPhotoInputBytes = 16 * 1024 * 1024
private const val MaxPhotoInputDimension = 12_000
private const val MaxPhotoInputPixels = 48_000_000L
private const val MaxMarkerPhotoDimension = 1_600
private const val MarkerPhotoDirectory = "activity_marker_photos"
private const val MarkerPhotoCaptureDirectory = "marker_photo_capture"

/** Retained photos are never exposed by FileProvider. Only the temporary camera target is shared. */
internal class ActivityMarkerPhotoFiles(context: Context) {
    val retainedDirectory = File(context.filesDir, MarkerPhotoDirectory)
    val captureDirectory = File(context.cacheDir, MarkerPhotoCaptureDirectory)

    fun retainedFile(photoId: String): File? = photoId.takeIf(String::isMarkerPhotoId)
        ?.let { File(retainedDirectory, "$it.jpg") }

    fun captureFile(captureId: String): File? = captureId.takeIf(String::isMarkerPhotoId)
        ?.let { File(captureDirectory, "$it.jpg") }

    fun retain(input: InputStream, photoId: String = UUID.randomUUID().toString()): String =
        retainEncoded(photoId) { encodeMarkerPhoto(input.readMarkerPhotoInput()) }

    private fun retainEncoded(photoId: String, encode: () -> ByteArray): String {
        val target = requireNotNull(retainedFile(photoId))
        require(!target.exists())
        val encoded = encode()
        val file = AtomicFile(target)
        val output = file.startWrite()
        try {
            output.write(encoded)
            file.finishWrite(output)
            check(target.length() == encoded.size.toLong()) { "Unable to retain marker photo." }
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
        return photoId
    }

    fun read(photoId: String): ByteArray? {
        val file = retainedFile(photoId) ?: return null
        return runCatching {
            val bytes = file.inputStream().use { it.readNBytesCompat(MaxMarkerPhotoBytes + 1) }
            if (bytes.isEmpty() || bytes.size > MaxMarkerPhotoBytes) return null
            bytes.takeIf { it.hasRetainedJpegBounds() }
        }.getOrNull()
    }

    fun preview(photoId: String): Bitmap? {
        val bytes = read(photoId) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = 2
        })
    }
}

private fun ByteArray.hasRetainedJpegBounds(): Boolean {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(this, 0, size, bounds)
    return bounds.outMimeType == "image/jpeg" && bounds.outWidth in 1..MaxMarkerPhotoDimension &&
        bounds.outHeight in 1..MaxMarkerPhotoDimension
}

private fun InputStream.readMarkerPhotoInput(): ByteArray =
    readNBytesCompat(MaxPhotoInputBytes + 1).also {
        require(it.isNotEmpty() && it.size <= MaxPhotoInputBytes) { "Marker photo input is too large or empty." }
    }

// InputStream.readNBytes is not available on all supported Android versions.
private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (output.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (read <= 0) break
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

private fun encodeMarkerPhoto(bytes: ByteArray): ByteArray {
    val decoded = if (Build.VERSION.SDK_INT >= 28) decodeMarkerPhoto(bytes) else decodeLegacyMarkerPhoto(bytes)
    try {
        val scale = photoScale(decoded.width, decoded.height)
        val width = (decoded.width * scale).roundToInt().coerceAtLeast(1)
        val height = (decoded.height * scale).roundToInt().coerceAtLeast(1)
        val raster = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            // Draw only pixels onto a fresh sRGB raster; never copy source metadata or trailing bytes.
            Canvas(raster).apply {
                drawColor(Color.WHITE)
                scale(width.toFloat() / decoded.width, height.toFloat() / decoded.height)
                drawBitmap(decoded, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            }
            for (quality in listOf(85, 70, 55, 40, 25)) {
                val output = ByteArrayOutputStream()
                check(raster.compress(Bitmap.CompressFormat.JPEG, quality, output))
                if (output.size() <= MaxMarkerPhotoBytes) return output.toByteArray()
            }
            throw IllegalArgumentException("Marker photo is too large after encoding.")
        } finally {
            raster.recycle()
        }
    } finally {
        decoded.recycle()
    }
}

@androidx.annotation.RequiresApi(28)
private fun decodeMarkerPhoto(bytes: ByteArray): Bitmap = ImageDecoder.decodeBitmap(
    ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),
) { decoder, info, _ ->
    val (width, height) = info.size.let { it.width to it.height }
    requireSafePhotoSize(width, height)
    val ratio = photoScale(width, height)
    decoder.setTargetSize((width * ratio).roundToInt().coerceAtLeast(1), (height * ratio).roundToInt().coerceAtLeast(1))
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
}

private fun decodeLegacyMarkerPhoto(bytes: ByteArray): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    requireSafePhotoSize(options.outWidth, options.outHeight)
    options.inSampleSize = Integer.highestOneBit((maxOf(options.outWidth, options.outHeight) / MaxMarkerPhotoDimension).coerceAtLeast(1))
    options.inJustDecodeBounds = false
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    val orientation = runCatching {
        ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val transform = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
        }
    }
    if (transform.isIdentity) return bitmap
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
        .also { if (it !== bitmap) bitmap.recycle() }
}

private fun requireSafePhotoSize(width: Int, height: Int) {
    require(width in 1..MaxPhotoInputDimension && height in 1..MaxPhotoInputDimension &&
        width.toLong() * height <= MaxPhotoInputPixels) { "Marker photo pixel dimensions are unsupported." }
}

private fun photoScale(width: Int, height: Int): Float =
    (MaxMarkerPhotoDimension.toFloat() / maxOf(width, height)).coerceAtMost(1f)
