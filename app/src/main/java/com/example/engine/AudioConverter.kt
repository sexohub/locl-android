package com.example.engine

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import com.example.core.EphemeralCacheManager
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

enum class AudioOutputFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val subtitle: String
) {
    MP3("MP3", "mp3", "audio/mpeg", "Universal (LAME)"),
    M4A("M4A (AAC)", "m4a", "audio/mp4", "Ligero y rápido"),
    WAV("WAV (PCM)", "wav", "audio/wav", "Sin pérdida"),
    OGG_OPUS("OGG (Opus)", "ogg", "audio/ogg", "Alta eficiencia")
}

enum class AudioBitrateOption(val label: String, val kbps: Int) {
    K128("128 kbps", 128),
    K192("192 kbps", 192),
    K320("320 kbps", 320)
}

data class AudioTrackMetadata(
    val displayName: String,
    val sizeBytes: Long,
    val sourceMime: String,
    val sampleRate: Int,
    val channelCount: Int,
    val durationMs: Long
)

object AudioConverter {

    suspend fun inspectAudio(context: Context, uri: Uri): AudioTrackMetadata = withContext(Dispatchers.IO) {
        val info = EphemeralCacheManager.queryFileInfo(context, uri)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val trackIdx = findAudioTrackIndex(extractor)
                ?: error("No se encontró ninguna pista de audio compatible en este archivo.")
            val format = extractor.getTrackFormat(trackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: "audio/*"
            val sampleRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
            val channels = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
            val durationUs = format.getLongOrDefault(MediaFormat.KEY_DURATION, 0L)

            AudioTrackMetadata(
                displayName = info.displayName,
                sizeBytes = info.sizeBytes,
                sourceMime = mime,
                sampleRate = sampleRate,
                channelCount = channels,
                durationMs = (durationUs / 1000L).coerceAtLeast(0L)
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    suspend fun convertAudio(
        context: Context,
        uri: Uri,
        targetFormat: AudioOutputFormat,
        bitrate: AudioBitrateOption,
        onProgress: (Int) -> Unit
    ): ConversionOutput = withContext(Dispatchers.IO) {
        if (targetFormat == AudioOutputFormat.OGG_OPUS && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            error("La exportación a OGG (Opus) requiere Android 10 o superior. Usa MP3, M4A o WAV.")
        }

        val info = EphemeralCacheManager.queryFileInfo(context, uri)
        val pcmFile = EphemeralCacheManager.createTempFile(context, "aud_pcm", "pcm")

        try {
            onProgress(2)
            val pcmSpec = decodeToPcmFile(context, uri, pcmFile) { decodePct ->
                onProgress((decodePct * 0.5f).roundToInt().coerceIn(2, 50))
            }

            currentCoroutineContext().ensureActive()

            val outFile = EphemeralCacheManager.createTempFile(context, "aud_out", targetFormat.extension)
            val baseName = info.displayName.substringBeforeLast('.').ifBlank { "audio" }
            val finalName = "${baseName}_locl.${targetFormat.extension}"

            try {
                when (targetFormat) {
                    AudioOutputFormat.MP3 -> {
                        encodePcmFileToMp3(
                            pcmFile = pcmFile,
                            mp3File = outFile,
                            sampleRate = pcmSpec.sampleRate,
                            channels = pcmSpec.channels,
                            bitrateKbps = bitrate.kbps
                        ) { encPct ->
                            onProgress(50 + (encPct * 0.5f).roundToInt())
                        }
                    }
                    AudioOutputFormat.WAV -> {
                        writeWavFromPcm(
                            pcmFile = pcmFile,
                            wavFile = outFile,
                            sampleRate = pcmSpec.sampleRate,
                            channels = pcmSpec.channels
                        )
                        onProgress(100)
                    }
                    AudioOutputFormat.M4A -> {
                        encodePcmWithMediaCodec(
                            pcmFile = pcmFile,
                            outFile = outFile,
                            sampleRate = pcmSpec.sampleRate,
                            channels = pcmSpec.channels,
                            bitrateBps = bitrate.kbps * 1000,
                            mimeType = MediaFormat.MIMETYPE_AUDIO_AAC,
                            muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                        ) { encPct ->
                            onProgress(50 + (encPct * 0.5f).roundToInt())
                        }
                    }
                    AudioOutputFormat.OGG_OPUS -> {
                        val opusRate = normalizeOpusSampleRate(pcmSpec.sampleRate)
                        val sourcePcm = if (opusRate != pcmSpec.sampleRate) {
                            val resampled = EphemeralCacheManager.createTempFile(context, "aud_rs", "pcm")
                            resamplePcm16(pcmFile, resampled, pcmSpec.sampleRate, opusRate, pcmSpec.channels)
                            resampled
                        } else {
                            pcmFile
                        }
                        try {
                            @Suppress("NewApi")
                            encodePcmWithMediaCodec(
                                pcmFile = sourcePcm,
                                outFile = outFile,
                                sampleRate = opusRate,
                                channels = pcmSpec.channels.coerceIn(1, 2),
                                bitrateBps = bitrate.kbps * 1000,
                                mimeType = MediaFormat.MIMETYPE_AUDIO_OPUS,
                                muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
                            ) { encPct ->
                                onProgress(50 + (encPct * 0.5f).roundToInt())
                            }
                        } finally {
                            if (sourcePcm !== pcmFile) sourcePcm.delete()
                        }
                    }
                }
            } catch (t: Throwable) {
                outFile.delete()
                throw t
            }

            onProgress(100)
            val bitInfo = if (targetFormat == AudioOutputFormat.WAV) "PCM 16-bit" else bitrate.label
            ConversionOutput(
                outputFile = outFile,
                displayName = finalName,
                originalBytes = info.sizeBytes,
                outputBytes = outFile.length(),
                mimeType = targetFormat.mimeType,
                detailNote = "${targetFormat.label} · $bitInfo · ${pcmSpec.sampleRate} Hz · " +
                    if (pcmSpec.channels == 1) "Mono" else "Estéreo"
            )
        } finally {
            pcmFile.delete()
        }
    }

    fun encodePcmBytesToMp3(
        pcm16LittleEndian: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitrateKbps: Int
    ): ByteArray {
        val (lame, id3, gfp) = createWiredLame(sampleRate, channels, bitrateKbps)
        val out = java.io.ByteArrayOutputStream()
        try {
            val ch = channels.coerceIn(1, 2)
            val bytesPerFrame = ch * 2
            val totalFrames = pcm16LittleEndian.size / bytesPerFrame
            val chunkFrames = 4096
            val left = IntArray(chunkFrames)
            val right = IntArray(chunkFrames)
            val mp3Buf = ByteArray(7200 + chunkFrames * 3)

            var frameOffset = 0
            while (frameOffset < totalFrames) {
                val count = minOf(chunkFrames, totalFrames - frameOffset)
                var byteIdx = frameOffset * bytesPerFrame
                for (i in 0 until count) {
                    val lLo = pcm16LittleEndian[byteIdx].toInt() and 0xFF
                    val lHi = pcm16LittleEndian[byteIdx + 1].toInt()
                    val lSample = (lHi shl 24) or (lLo shl 16)
                    left[i] = lSample
                    if (ch == 2) {
                        val rLo = pcm16LittleEndian[byteIdx + 2].toInt() and 0xFF
                        val rHi = pcm16LittleEndian[byteIdx + 3].toInt()
                        right[i] = (rHi shl 24) or (rLo shl 16)
                    } else {
                        right[i] = lSample
                    }
                    byteIdx += bytesPerFrame
                }
                val encoded = lame.lame_encode_buffer_int(gfp, left, right, count, mp3Buf, 0, mp3Buf.size)
                if (encoded > 0) out.write(mp3Buf, 0, encoded)
                frameOffset += count
            }

            val flushed = lame.lame_encode_flush(gfp, mp3Buf, 0, mp3Buf.size)
            if (flushed > 0) out.write(mp3Buf, 0, flushed)
            return out.toByteArray()
        } finally {
            runCatching { lame.lame_close(gfp) }
            @Suppress("UNUSED_EXPRESSION")
            id3
        }
    }

    private data class PcmSpec(val sampleRate: Int, val channels: Int)

    private suspend fun decodeToPcmFile(
        context: Context,
        uri: Uri,
        pcmOutFile: File,
        onProgress: (Int) -> Unit
    ): PcmSpec {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val trackIdx = findAudioTrackIndex(extractor)
                ?: error("El archivo no contiene una pista de audio legible.")
            extractor.selectTrack(trackIdx)

            val inputFormat = extractor.getTrackFormat(trackIdx)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("Formato de audio desconocido.")
            val durationUs = inputFormat.getLongOrDefault(MediaFormat.KEY_DURATION, 0L)
            var currentSampleRate = inputFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var rawChannels = inputFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceAtLeast(1)
            var currentPcmEncoding = inputFormat.getIntegerOrDefault(
                MediaFormat.KEY_PCM_ENCODING,
                AudioFormat.ENCODING_PCM_16BIT
            )

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            BufferedOutputStream(FileOutputStream(pcmOutFile)).use { bos ->
                while (!outputDone) {
                    currentCoroutineContext().ensureActive()

                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val pts = extractor.sampleTime
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                if (durationUs > 0L && pts >= 0L) {
                                    onProgress(((pts * 100L) / durationUs).toInt().coerceIn(0, 99))
                                }
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = decoder.outputFormat
                            currentSampleRate = outFmt.getIntegerOrDefault(
                                MediaFormat.KEY_SAMPLE_RATE,
                                currentSampleRate
                            )
                            rawChannels = outFmt.getIntegerOrDefault(
                                MediaFormat.KEY_CHANNEL_COUNT,
                                rawChannels
                            ).coerceAtLeast(1)
                            currentPcmEncoding = outFmt.getIntegerOrDefault(
                                MediaFormat.KEY_PCM_ENCODING,
                                currentPcmEncoding
                            )
                        }
                        outIdx >= 0 -> {
                            val outBuf = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                writeNormalizedPcm16(outBuf, bufferInfo.size, currentPcmEncoding, rawChannels, bos)
                            }
                            decoder.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }

            if (pcmOutFile.length() == 0L) {
                error("No se pudo decodificar audio de este archivo.")
            }

            onProgress(100)
            return PcmSpec(sampleRate = currentSampleRate, channels = rawChannels.coerceIn(1, 2))
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun writeNormalizedPcm16(
        src: ByteBuffer,
        sizeBytes: Int,
        pcmEncoding: Int,
        rawChannels: Int,
        out: BufferedOutputStream
    ) {
        if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val floatBuf = src.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val totalSamples = sizeBytes / 4
            if (rawChannels <= 2) {
                val outBytes = ByteArray(totalSamples * 2)
                for (i in 0 until totalSamples) {
                    val f = floatBuf.get(i).coerceIn(-1f, 1f)
                    val s = (f * 32767f).roundToInt().toShort()
                    outBytes[i * 2] = (s.toInt() and 0xFF).toByte()
                    outBytes[i * 2 + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
                }
                out.write(outBytes)
            } else {
                val frames = totalSamples / rawChannels
                val outBytes = ByteArray(frames * 4)
                for (frame in 0 until frames) {
                    val base = frame * rawChannels
                    val l = (floatBuf.get(base).coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    val r = (floatBuf.get(base + 1).coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    outBytes[frame * 4] = (l.toInt() and 0xFF).toByte()
                    outBytes[frame * 4 + 1] = ((l.toInt() shr 8) and 0xFF).toByte()
                    outBytes[frame * 4 + 2] = (r.toInt() and 0xFF).toByte()
                    outBytes[frame * 4 + 3] = ((r.toInt() shr 8) and 0xFF).toByte()
                }
                out.write(outBytes)
            }
        } else if (rawChannels <= 2) {
            val chunk = ByteArray(sizeBytes)
            src.get(chunk)
            out.write(chunk)
        } else {
            val chunk = ByteArray(sizeBytes)
            src.get(chunk)
            val frameSize = rawChannels * 2
            val frames = sizeBytes / frameSize
            val outBytes = ByteArray(frames * 4)
            for (frame in 0 until frames) {
                val base = frame * frameSize
                outBytes[frame * 4] = chunk[base]
                outBytes[frame * 4 + 1] = chunk[base + 1]
                outBytes[frame * 4 + 2] = chunk[base + 2]
                outBytes[frame * 4 + 3] = chunk[base + 3]
            }
            out.write(outBytes)
        }
    }

    private suspend fun encodePcmFileToMp3(
        pcmFile: File,
        mp3File: File,
        sampleRate: Int,
        channels: Int,
        bitrateKbps: Int,
        onProgress: (Int) -> Unit
    ) {
        val (lame, id3, gfp) = createWiredLame(sampleRate, channels, bitrateKbps)
        val ch = channels.coerceIn(1, 2)
        val bytesPerFrame = ch * 2
        val chunkFrames = 4096
        val pcmChunk = ByteArray(chunkFrames * bytesPerFrame)
        val left = IntArray(chunkFrames)
        val right = IntArray(chunkFrames)
        val mp3Buf = ByteArray(7200 + chunkFrames * 3)
        val totalBytes = pcmFile.length().coerceAtLeast(1L)
        var processedBytes = 0L

        try {
            BufferedInputStream(FileInputStream(pcmFile)).use { bis ->
                BufferedOutputStream(FileOutputStream(mp3File)).use { bos ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = readFullOrEof(bis, pcmChunk)
                        if (read <= 0) break

                        val frames = read / bytesPerFrame
                        var idx = 0
                        for (i in 0 until frames) {
                            val lLo = pcmChunk[idx].toInt() and 0xFF
                            val lHi = pcmChunk[idx + 1].toInt()
                            val lSample = (lHi shl 24) or (lLo shl 16)
                            left[i] = lSample
                            if (ch == 2) {
                                val rLo = pcmChunk[idx + 2].toInt() and 0xFF
                                val rHi = pcmChunk[idx + 3].toInt()
                                right[i] = (rHi shl 24) or (rLo shl 16)
                            } else {
                                right[i] = lSample
                            }
                            idx += bytesPerFrame
                        }

                        if (frames > 0) {
                            val encoded = lame.lame_encode_buffer_int(gfp, left, right, frames, mp3Buf, 0, mp3Buf.size)
                            if (encoded > 0) bos.write(mp3Buf, 0, encoded)
                        }

                        processedBytes += read
                        onProgress(((processedBytes * 98L) / totalBytes).toInt().coerceIn(0, 98))
                    }

                    val flushed = lame.lame_encode_flush(gfp, mp3Buf, 0, mp3Buf.size)
                    if (flushed > 0) bos.write(mp3Buf, 0, flushed)
                }
            }
            onProgress(100)
        } finally {
            runCatching { lame.lame_close(gfp) }
            @Suppress("UNUSED_EXPRESSION")
            id3
        }
    }

    private fun createWiredLame(
        sampleRate: Int,
        channels: Int,
        bitrateKbps: Int
    ): Triple<Lame, ID3Tag, de.sciss.jump3r.mp3.LameGlobalFlags> {
        val lame = Lame()
        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        val gfp = lame.lame_init()
        val ch = channels.coerceIn(1, 2)
        gfp.num_channels = ch
        gfp.in_samplerate = sampleRate
        gfp.out_samplerate = sampleRate
        gfp.mode = if (ch == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        gfp.brate = bitrateKbps
        gfp.quality = 2
        id3.id3tag_init(gfp)
        gfp.write_id3tag_automatic = false
        val initRc = lame.lame_init_params(gfp)
        if (initRc < 0) error("No se pudo inicializar el codificador MP3.")
        return Triple(lame, id3, gfp)
    }

    private fun writeWavFromPcm(
        pcmFile: File,
        wavFile: File,
        sampleRate: Int,
        channels: Int
    ) {
        val pcmLen = pcmFile.length()
        val byteRate = sampleRate.toLong() * channels * 2L
        val blockAlign = (channels * 2).toShort()

        FileOutputStream(wavFile).use { fos ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt((36L + pcmLen).coerceAtMost(0xFFFFFFFFL).toInt())
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16) // PCM fmt chunk size
            header.putShort(1) // PCM format = 1
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate.toInt())
            header.putShort(blockAlign)
            header.putShort(16) // bits per sample
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(pcmLen.coerceAtMost(0xFFFFFFFFL).toInt())
            fos.write(header.array())

            BufferedInputStream(FileInputStream(pcmFile)).use { bis ->
                bis.copyTo(fos, bufferSize = 16 * 1024)
            }
        }
    }

    private suspend fun encodePcmWithMediaCodec(
        pcmFile: File,
        outFile: File,
        sampleRate: Int,
        channels: Int,
        bitrateBps: Int,
        mimeType: String,
        muxerFormat: Int,
        onProgress: (Int) -> Unit
    ) {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            val format = MediaFormat.createAudioFormat(mimeType, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                if (mimeType == MediaFormat.MIMETYPE_AUDIO_AAC) {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                }
            }

            encoder = try {
                MediaCodec.createEncoderByType(mimeType).apply {
                    configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            } catch (e: Exception) {
                error("Este dispositivo no soporta la codificación local a $mimeType. Prueba con MP3 o WAV.")
            }

            muxer = MediaMuxer(outFile.absolutePath, muxerFormat)
            var trackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()
            val totalBytes = pcmFile.length().coerceAtLeast(1L)
            val bytesPerSecond = (sampleRate.toLong() * channels * 2L).coerceAtLeast(1L)
            var bytesReadTotal = 0L
            var inputDone = false
            var outputDone = false
            val tempReadBuf = ByteArray(8192)

            BufferedInputStream(FileInputStream(pcmFile)).use { bis ->
                while (!outputDone) {
                    currentCoroutineContext().ensureActive()

                    if (!inputDone) {
                        val inIdx = encoder.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = encoder.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            val maxRead = minOf(tempReadBuf.size, inBuf.remaining())
                            val read = bis.read(tempReadBuf, 0, maxRead)
                            if (read < 0) {
                                val ptsUs = (bytesReadTotal * 1_000_000L) / bytesPerSecond
                                encoder.queueInputBuffer(
                                    inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                inBuf.put(tempReadBuf, 0, read)
                                val ptsUs = (bytesReadTotal * 1_000_000L) / bytesPerSecond
                                bytesReadTotal += read
                                encoder.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                onProgress(((bytesReadTotal * 98L) / totalBytes).toInt().coerceIn(0, 98))
                            }
                        }
                    }

                    val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            if (outBuf != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0) {
                                if (muxerStarted && trackIndex >= 0) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                                }
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
            if (!muxerStarted || outFile.length() == 0L) {
                error("No se pudieron generar tramas de audio para $mimeType en este dispositivo.")
            }
            onProgress(100)
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun normalizeOpusSampleRate(srcRate: Int): Int {
        val validOpusRates = intArrayOf(8000, 12000, 16000, 24000, 48000)
        if (srcRate in validOpusRates) return srcRate
        return 48000
    }

    private suspend fun resamplePcm16(
        srcPcm: File,
        dstPcm: File,
        srcRate: Int,
        dstRate: Int,
        channels: Int
    ) {
        val bytesPerFrame = channels * 2
        val totalSrcFrames = (srcPcm.length() / bytesPerFrame).toInt()
        if (totalSrcFrames <= 0) return

        val chunkSrcFrames = 16384
        val srcChunkBytes = ByteArray(chunkSrcFrames * bytesPerFrame)
        val outStream = BufferedOutputStream(FileOutputStream(dstPcm))

        outStream.use { bos ->
            BufferedInputStream(FileInputStream(srcPcm)).use { bis ->
                var srcOffsetFrames = 0
                while (srcOffsetFrames < totalSrcFrames) {
                    currentCoroutineContext().ensureActive()
                    val readBytes = readFullOrEof(bis, srcChunkBytes)
                    if (readBytes <= 0) break
                    val framesRead = readBytes / bytesPerFrame
                    if (framesRead <= 0) break

                    val srcShorts = ShortArray(framesRead * channels)
                    ByteBuffer.wrap(srcChunkBytes, 0, framesRead * bytesPerFrame)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer()
                        .get(srcShorts)

                    val dstFrames = ((framesRead.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
                    val outBuf = ByteBuffer.allocate(dstFrames * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)

                    for (i in 0 until dstFrames) {
                        val srcPos = (i.toDouble() * srcRate) / dstRate
                        val idx0 = srcPos.toInt().coerceIn(0, framesRead - 1)
                        val idx1 = (idx0 + 1).coerceIn(0, framesRead - 1)
                        val frac = (srcPos - idx0).toFloat()
                        for (c in 0 until channels) {
                            val s0 = srcShorts[idx0 * channels + c].toFloat()
                            val s1 = srcShorts[idx1 * channels + c].toFloat()
                            val interp = (s0 + (s1 - s0) * frac).roundToInt().coerceIn(-32768, 32767).toShort()
                            outBuf.putShort(interp)
                        }
                    }
                    bos.write(outBuf.array())
                    srcOffsetFrames += framesRead
                }
            }
        }
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun readFullOrEof(input: BufferedInputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) break
            offset += read
        }
        return offset
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int {
        return if (containsKey(key)) getInteger(key) else default
    }

    private fun MediaFormat.getLongOrDefault(key: String, default: Long): Long {
        return if (containsKey(key)) getLong(key) else default
    }
}
