package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import com.example.core.EphemeralCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

enum class ImageOutputFormat(val label: String, val extension: String, val mimeType: String) {
    JPEG("JPEG", "jpg", "image/jpeg"),
    WEBP("WEBP", "webp", "image/webp"),
    PNG("PNG", "png", "image/png")
}

enum class MaxImageDimension(val label: String, val maxPx: Int?) {
    ORIGINAL("Original", null),
    HD_1920("1920 px", 1920),
    COMPACT_1280("1280 px", 1280),
    MINI_800("800 px", 800)
}

data class CompressedImageResult(
    val outputFile: File,
    val displayName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val exifStripped: Boolean
)

data class ExifTagItem(
    val tag: String,
    val label: String,
    val value: String,
    val isSensitive: Boolean
)

data class ExifInspectionResult(
    val fileName: String,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val tags: List<ExifTagItem>,
    val hasGps: Boolean
)

object ImageProcessor {

    suspend fun compressImage(
        context: Context,
        uri: Uri,
        quality: Int,
        maxDimension: MaxImageDimension,
        format: ImageOutputFormat,
        stripExif: Boolean
    ): CompressedImageResult = withContext(Dispatchers.IO) {
        val info = EphemeralCacheManager.queryFileInfo(context, uri)
        val orientation = readExifOrientation(context, uri)

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val rawW = boundsOpts.outWidth.coerceAtLeast(1)
        val rawH = boundsOpts.outHeight.coerceAtLeast(1)
        val targetMax = maxDimension.maxPx
        val inSample = if (targetMax != null) {
            calculateInSampleSize(rawW, rawH, targetMax)
        } else {
            1
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = inSample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: error("No se pudo decodificar la imagen seleccionada.")

        val oriented = applyOrientationMatrix(decoded, orientation)
        if (oriented !== decoded) decoded.recycle()

        val scaled = if (targetMax != null && max(oriented.width, oriented.height) > targetMax) {
            val scale = targetMax.toFloat() / max(oriented.width, oriented.height).toFloat()
            val nw = (oriented.width * scale).roundToInt().coerceAtLeast(1)
            val nh = (oriented.height * scale).roundToInt().coerceAtLeast(1)
            val s = oriented.scale(nw, nh)
            if (s !== oriented) oriented.recycle()
            s
        } else {
            oriented
        }

        val outFile = EphemeralCacheManager.createTempFile(context, "img_cmp", format.extension)
        val compressFormat = when (format) {
            ImageOutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
            ImageOutputFormat.PNG -> Bitmap.CompressFormat.PNG
            ImageOutputFormat.WEBP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (quality >= 100) Bitmap.CompressFormat.WEBP_LOSSLESS
                    else Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }
        }

        FileOutputStream(outFile).use { fos ->
            val ok = scaled.compress(compressFormat, quality.coerceIn(5, 100), fos)
            if (!ok) error("Error al codificar la imagen.")
        }

        val outW = scaled.width
        val outH = scaled.height
        scaled.recycle()

        if (!stripExif && format == ImageOutputFormat.JPEG) {
            copySafeBasicExif(context, uri, outFile)
        }

        val baseName = info.displayName.substringBeforeLast('.').ifBlank { "imagen" }
        val finalName = "${baseName}_locl.${format.extension}"

        CompressedImageResult(
            outputFile = outFile,
            displayName = finalName,
            originalBytes = info.sizeBytes,
            outputBytes = outFile.length(),
            width = outW,
            height = outH,
            mimeType = format.mimeType,
            exifStripped = stripExif
        )
    }

    suspend fun inspectExif(context: Context, uri: Uri): ExifInspectionResult = withContext(Dispatchers.IO) {
        val info = EphemeralCacheManager.queryFileInfo(context, uri)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }

        val tags = mutableListOf<ExifTagItem>()
        var hasGps = false

        context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val latLong = exif.latLong
            if (latLong != null) {
                hasGps = true
                tags += ExifTagItem(
                    tag = "GPS",
                    label = "Ubicación GPS exacta",
                    value = String.format(java.util.Locale.US, "%.5f, %.5f", latLong[0], latLong[1]),
                    isSensitive = true
                )
            }

            val candidates = listOf(
                Triple(ExifInterface.TAG_MAKE, "Fabricante", true),
                Triple(ExifInterface.TAG_MODEL, "Modelo de dispositivo", true),
                Triple(ExifInterface.TAG_DATETIME_ORIGINAL, "Fecha y hora original", true),
                Triple(ExifInterface.TAG_DATETIME, "Fecha de modificación", true),
                Triple(ExifInterface.TAG_SOFTWARE, "Software / App", true),
                Triple(ExifInterface.TAG_LENS_MODEL, "Lente", true),
                Triple(ExifInterface.TAG_USER_COMMENT, "Comentario interno", true),
                Triple(ExifInterface.TAG_ARTIST, "Autor / Artista", true),
                Triple(ExifInterface.TAG_GPS_ALTITUDE, "Altitud GPS", true),
                Triple(ExifInterface.TAG_EXPOSURE_TIME, "Exposición", false),
                Triple(ExifInterface.TAG_F_NUMBER, "Apertura f/", false),
                Triple(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "ISO", false),
                Triple(ExifInterface.TAG_ORIENTATION, "Orientación", false),
            )

            for ((tag, label, sensitive) in candidates) {
                val value = exif.getAttribute(tag)
                if (!value.isNullOrBlank()) {
                    tags += ExifTagItem(tag, label, value, sensitive)
                }
            }
        }

        ExifInspectionResult(
            fileName = info.displayName,
            fileSizeBytes = info.sizeBytes,
            width = boundsOpts.outWidth.coerceAtLeast(0),
            height = boundsOpts.outHeight.coerceAtLeast(0),
            tags = tags,
            hasGps = hasGps
        )
    }

    suspend fun scrubAllMetadata(
        context: Context,
        uri: Uri,
        outputFormat: ImageOutputFormat = ImageOutputFormat.JPEG,
        quality: Int = 95
    ): CompressedImageResult = withContext(Dispatchers.IO) {
        // Re-encoding bitmap pixels strips all EXIF, GPS, XMP, ICC comments, and thumbnails
        compressImage(
            context = context,
            uri = uri,
            quality = quality,
            maxDimension = MaxImageDimension.ORIGINAL,
            format = outputFormat,
            stripExif = true
        )
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun copySafeBasicExif(context: Context, sourceUri: Uri, outFile: File) {
        runCatching {
            val src = context.contentResolver.openInputStream(sourceUri)?.use { ExifInterface(it) } ?: return
            val dst = ExifInterface(outFile.absolutePath)
            val safeTags = listOf(
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_F_NUMBER,
                ExifInterface.TAG_EXPOSURE_TIME
            )
            safeTags.forEach { tag ->
                src.getAttribute(tag)?.let { dst.setAttribute(tag, it) }
            }
            dst.saveAttributes()
        }
    }

    private fun applyOrientationMatrix(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        var longest = max(width, height)
        while (longest / 2 >= maxDim) {
            longest /= 2
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
