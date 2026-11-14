package com.example.engine

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.example.core.EphemeralCacheManager
import java.io.File

enum class VideoResolutionPreset(val label: String, val heightPx: Int?) {
    ORIGINAL("Original", null),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480)
}

enum class VideoBitratePreset(val label: String, val bitrateBps: Int) {
    LIGHT("Ligero (1.2 Mbps)", 1_200_000),
    BALANCED("Equilibrado (2.5 Mbps)", 2_500_000),
    HIGH("Alta calidad (5 Mbps)", 5_000_000)
}

enum class VideoCodecPreset(val label: String, val mimeType: String) {
    H264("H.264 (Universal)", MimeTypes.VIDEO_H264),
    H265("H.265 / HEVC (Máx. ahorro)", MimeTypes.VIDEO_H265)
}

data class VideoMetadataInfo(
    val displayName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int
)

data class VideoCompressResult(
    val outputFile: File,
    val displayName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val durationMs: Long
)

class VideoCompressor(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeTransformer: Transformer? = null
    private var progressRunnable: Runnable? = null

    fun inspectVideo(uri: Uri): VideoMetadataInfo {
        val info = EphemeralCacheManager.queryFileInfo(context, uri)
        val retriever = MediaMetadataRetriever()
        var duration = 0L
        var w = 0
        var h = 0
        try {
            retriever.setDataSource(context, uri)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            // Fallback to basic file info
        } finally {
            runCatching { retriever.release() }
        }
        return VideoMetadataInfo(
            displayName = info.displayName,
            sizeBytes = info.sizeBytes,
            durationMs = duration,
            width = w,
            height = h
        )
    }

    @OptIn(UnstableApi::class)
    fun startCompression(
        uri: Uri,
        originalName: String,
        originalSize: Long,
        resolution: VideoResolutionPreset,
        bitrate: VideoBitratePreset,
        codec: VideoCodecPreset,
        removeAudio: Boolean,
        onProgress: (Int) -> Unit,
        onCompleted: (VideoCompressResult) -> Unit,
        onError: (String) -> Unit
    ) {
        cancel()

        val outputFile = EphemeralCacheManager.createTempFile(context, "vid_cmp", "mp4")
        val baseName = originalName.substringBeforeLast('.').ifBlank { "video" }
        val finalName = "${baseName}_locl.mp4"

        val mediaItem = MediaItem.fromUri(uri)
        val videoEffects = mutableListOf<Effect>()
        resolution.heightPx?.let { targetHeight ->
            videoEffects += Presentation.createForHeight(targetHeight)
        }

        val editedMediaItem = EditedMediaItem.Builder(mediaItem)
            .setRemoveAudio(removeAudio)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(bitrate.bitrateBps)
                    .build()
            )
            .setEnableFallback(true)
            .build()

        val startTime = System.currentTimeMillis()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(codec.mimeType)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    stopProgressPolling()
                    activeTransformer = null
                    onProgress(100)
                    onCompleted(
                        VideoCompressResult(
                            outputFile = outputFile,
                            displayName = finalName,
                            originalBytes = originalSize,
                            outputBytes = outputFile.length(),
                            durationMs = System.currentTimeMillis() - startTime
                        )
                    )
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    stopProgressPolling()
                    activeTransformer = null
                    runCatching { outputFile.delete() }
                    val msg = exportException.localizedMessage
                        ?: "No se pudo comprimir este vídeo en el dispositivo."
                    onError(msg)
                }
            })
            .build()

        activeTransformer = transformer
        transformer.start(editedMediaItem, outputFile.absolutePath)

        val progressHolder = ProgressHolder()
        val runnable = object : Runnable {
            override fun run() {
                val t = activeTransformer ?: return
                val state = t.getProgress(progressHolder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(progressHolder.progress.coerceIn(0, 99))
                }
                if (state != Transformer.PROGRESS_STATE_NOT_STARTED) {
                    mainHandler.postDelayed(this, 250)
                }
            }
        }
        progressRunnable = runnable
        mainHandler.post(runnable)
    }

    fun cancel() {
        stopProgressPolling()
        activeTransformer?.let {
            runCatching { it.cancel() }
        }
        activeTransformer = null
    }

    private fun stopProgressPolling() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
    }
}
