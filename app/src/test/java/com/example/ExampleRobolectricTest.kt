package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.EphemeralCacheManager
import com.example.engine.AudioConverter
import com.example.engine.CryptoAndArchiveEngine
import com.example.engine.FormatConverter
import com.example.engine.HashAlgorithm
import com.example.engine.TextConversionMode
import com.example.engine.ZipCompressionPreset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches locl`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("locl", appName)
    }

    @Test
    fun `ephemeral cache manager creates and wipes temporary files`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tmp = EphemeralCacheManager.createTempFile(context, "test", "txt")
        tmp.writeText("secreto")
        assertTrue(tmp.exists())
        assertTrue(EphemeralCacheManager.currentEphemeralBytes(context) > 0L)

        val freed = EphemeralCacheManager.wipeAll(context)
        assertTrue(freed > 0L)
        assertEquals(0L, EphemeralCacheManager.currentEphemeralBytes(context))
    }

    @Test
    fun `aes 256 gcm encrypt and decrypt roundtrip`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "secret_doc.txt").apply {
            writeText("Contenido confidencial 100% offline")
        }
        val sourceUri = Uri.fromFile(source)

        val encrypted = CryptoAndArchiveEngine.encryptFile(
            context = context,
            uri = sourceUri,
            passwordChars = "ClaveSegura2026!".toCharArray()
        )
        assertTrue(encrypted.outputFile.exists())

        val decrypted = CryptoAndArchiveEngine.decryptFile(
            context = context,
            uri = Uri.fromFile(encrypted.outputFile),
            passwordChars = "ClaveSegura2026!".toCharArray()
        )
        assertEquals("secret_doc.txt", decrypted.displayName)
        assertEquals("Contenido confidencial 100% offline", decrypted.outputFile.readText())

        // Multi-chunk (>64 KB) streaming roundtrip & wrong-password check
        val largeData = ByteArray(160 * 1024) { (it % 251).toByte() }
        val largeSource = File(context.cacheDir, "large_blob.bin").apply { writeBytes(largeData) }
        val encLarge = CryptoAndArchiveEngine.encryptFile(
            context = context,
            uri = Uri.fromFile(largeSource),
            passwordChars = "ClaveLarga99!".toCharArray()
        )
        val decLarge = CryptoAndArchiveEngine.decryptFile(
            context = context,
            uri = Uri.fromFile(encLarge.outputFile),
            passwordChars = "ClaveLarga99!".toCharArray()
        )
        assertEquals("large_blob.bin", decLarge.displayName)
        assertTrue(largeData.contentEquals(decLarge.outputFile.readBytes()))

        var failedWrongPwd = false
        try {
            CryptoAndArchiveEngine.decryptFile(
                context = context,
                uri = Uri.fromFile(encLarge.outputFile),
                passwordChars = "ClaveIncorrecta".toCharArray()
            )
        } catch (_: IllegalStateException) {
            failedWrongPwd = true
        }
        assertTrue(failedWrongPwd)

        EphemeralCacheManager.wipeAll(context)
        source.delete()
        largeSource.delete()
    }

    @Test
    fun `format converter csv json and base64 roundtrip`() {
        val csv = "nombre,rol\nAna,Admin\nLuis,User"
        val json = FormatConverter.convertStructuredText(csv, TextConversionMode.CSV_TO_JSON)
        assertTrue(json.contains("\"nombre\": \"Ana\""))

        val backToCsv = FormatConverter.convertStructuredText(json, TextConversionMode.JSON_TO_CSV)
        assertTrue(backToCsv.contains("Ana,Admin"))

        val b64 = FormatConverter.convertStructuredText("Hola Bóveda", TextConversionMode.BASE64_ENCODE)
        val decoded = FormatConverter.convertStructuredText(b64, TextConversionMode.BASE64_DECODE)
        assertEquals("Hola Bóveda", decoded)
    }

    @Test
    fun `password generator and sha256 hash`() {
        val (pwd, bits) = CryptoAndArchiveEngine.generatePassword(
            length = 16,
            includeUpper = true,
            includeLower = true,
            includeDigits = true,
            includeSymbols = true
        )
        assertEquals(16, pwd.length)
        assertTrue(bits >= 80)

        val hash = CryptoAndArchiveEngine.computeTextHash("boveda", HashAlgorithm.SHA256)
        assertEquals(64, hash.length)
    }

    @Test
    fun `jump3r encodes stereo and mono pcm sine waves to valid mp3 frames`() {
        val sampleRate = 44100
        val frames = sampleRate / 2 // 0.5 seconds
        val stereoPcm = ByteArray(frames * 4)
        for (i in 0 until frames) {
            val sample = (sin(2.0 * PI * 440.0 * i / sampleRate) * 16000.0).roundToInt().toShort()
            val lo = (sample.toInt() and 0xFF).toByte()
            val hi = ((sample.toInt() shr 8) and 0xFF).toByte()
            val idx = i * 4
            stereoPcm[idx] = lo
            stereoPcm[idx + 1] = hi
            stereoPcm[idx + 2] = lo
            stereoPcm[idx + 3] = hi
        }

        val stereoMp3 = AudioConverter.encodePcmBytesToMp3(
            pcm16LittleEndian = stereoPcm,
            sampleRate = sampleRate,
            channels = 2,
            bitrateKbps = 192
        )
        assertTrue(stereoMp3.size > 1000)
        // Verify MPEG audio sync word (11 set bits: 0xFF followed by 0xE0 mask)
        val hasSync = (0 until stereoMp3.size - 1).any { idx ->
            (stereoMp3[idx].toInt() and 0xFF) == 0xFF &&
                (stereoMp3[idx + 1].toInt() and 0xE0) == 0xE0
        }
        assertTrue(hasSync)

        val monoPcm = ByteArray(frames * 2)
        for (i in 0 until frames) {
            val sample = (sin(2.0 * PI * 880.0 * i / sampleRate) * 12000.0).roundToInt().toShort()
            monoPcm[i * 2] = (sample.toInt() and 0xFF).toByte()
            monoPcm[i * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
        }
        val monoMp3 = AudioConverter.encodePcmBytesToMp3(
            pcm16LittleEndian = monoPcm,
            sampleRate = sampleRate,
            channels = 1,
            bitrateKbps = 128
        )
        assertTrue(monoMp3.size > 800)
    }

    @Test
    fun `zip create inspect extract roundtrip and path traversal guard`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val f1 = File(context.cacheDir, "uno.txt").apply { writeText("Archivo uno") }
        val f2 = File(context.cacheDir, "dos.txt").apply { writeText("Archivo dos") }

        val zipped = CryptoAndArchiveEngine.createZip(
            context = context,
            uris = listOf(Uri.fromFile(f1), Uri.fromFile(f2)),
            preset = ZipCompressionPreset.NORMAL
        )
        assertTrue(zipped.outputFile.exists())

        val entries = CryptoAndArchiveEngine.inspectZip(context, Uri.fromFile(zipped.outputFile))
        assertEquals(2, entries.size)
        assertTrue(entries.any { it.name == "uno.txt" })
        assertTrue(entries.any { it.name == "dos.txt" })

        val extracted = CryptoAndArchiveEngine.extractZipEntry(
            context = context,
            zipUri = Uri.fromFile(zipped.outputFile),
            targetEntryName = "dos.txt"
        )
        assertEquals("dos.txt", extracted.displayName)
        assertEquals("Archivo dos", extracted.outputFile.readText())

        var blockedTraversal = false
        try {
            CryptoAndArchiveEngine.extractZipEntry(
                context = context,
                zipUri = Uri.fromFile(zipped.outputFile),
                targetEntryName = "../evil.txt"
            )
        } catch (_: IllegalStateException) {
            blockedTraversal = true
        }
        assertTrue(blockedTraversal)

        EphemeralCacheManager.wipeAll(context)
        f1.delete()
        f2.delete()
    }
}
