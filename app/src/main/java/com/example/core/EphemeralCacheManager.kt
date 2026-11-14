package com.example.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale
import java.util.UUID

data class PickedFileInfo(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String?
)

object EphemeralCacheManager {
    private const val DIR_NAME = "boveda_ephemeral"

    private fun ephemeralDir(context: Context): File {
        val dir = File(context.cacheDir, DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun createTempFile(context: Context, prefix: String, extension: String): File {
        val cleanExt = extension.trimStart('.').ifBlank { "bin" }
        val token = UUID.randomUUID().toString().take(8)
        return File(ephemeralDir(context), "${prefix}_${token}.${cleanExt}")
    }

    fun wipeAll(context: Context): Long {
        var freed = 0L
        val dir = File(context.cacheDir, DIR_NAME)
        if (dir.exists()) {
            freed += calculateDirSize(dir)
            dir.deleteRecursively()
        }
        val imageCache = File(context.cacheDir, "image_cache")
        if (imageCache.exists()) {
            freed += calculateDirSize(imageCache)
            imageCache.deleteRecursively()
        }
        return freed
    }

    fun currentEphemeralBytes(context: Context): Long {
        val dir = File(context.cacheDir, DIR_NAME)
        return if (dir.exists()) calculateDirSize(dir) else 0L
    }

    private fun calculateDirSize(dir: File): Long {
        var total = 0L
        dir.listFiles()?.forEach { file ->
            total += if (file.isDirectory) calculateDirSize(file) else file.length()
        }
        return total
    }

    fun queryFileInfo(context: Context, uri: Uri): PickedFileInfo {
        val resolver = context.contentResolver
        var name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "archivo"
        var size = -1L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.let { if (it.isNotBlank()) name = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }

        if (size < 0L) {
            size = runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }

        if (size < 0L) {
            size = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        total += read
                    }
                    total
                } ?: 0L
            }.getOrDefault(0L)
        }

        val mime = resolver.getType(uri)
        return PickedFileInfo(
            uri = uri,
            displayName = name,
            sizeBytes = size.coerceAtLeast(0L),
            mimeType = mime
        )
    }

    fun copyTempFileToUri(context: Context, source: File, destinationUri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                source.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 16 * 1024)
                }
            } ?: return false
            true
        }.getOrDefault(false)
    }

    fun buildShareIntent(context: Context, file: File, mimeType: String, title: String): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, title)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun savingsPercent(original: Long, output: Long): Int {
        if (original <= 0L) return 0
        val diff = ((original - output).toDouble() / original.toDouble()) * 100.0
        return diff.toInt()
    }
}
