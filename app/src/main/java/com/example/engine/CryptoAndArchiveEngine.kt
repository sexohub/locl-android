package com.example.engine

import android.content.Context
import android.net.Uri
import com.example.core.EphemeralCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.log2

enum class HashAlgorithm(val label: String, val jcaName: String) {
    SHA256("SHA-256", "SHA-256"),
    SHA512("SHA-512", "SHA-512"),
    MD5("MD5", "MD5")
}

enum class ZipCompressionPreset(val label: String, val level: Int) {
    FAST("Rápido", Deflater.BEST_SPEED),
    NORMAL("Normal", Deflater.DEFAULT_COMPRESSION),
    MAX("Máximo", Deflater.BEST_COMPRESSION)
}

data class ZipEntryInfo(
    val name: String,
    val sizeBytes: Long,
    val compressedBytes: Long,
    val isDirectory: Boolean
)

data class CryptoFileResult(
    val outputFile: File,
    val displayName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val mimeType: String
)

object CryptoAndArchiveEngine {

    private val MAGIC_HEADER = "LOCL01".toByteArray(Charsets.US_ASCII)
    private val LEGACY_MAGIC_HEADER = "BVDA01".toByteArray(Charsets.US_ASCII)
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    private val SPANISH_DICE_WORDS = listOf(
        "acero", "agua", "aire", "alamo", "aldea", "alerta", "aliento", "altura",
        "amable", "ambar", "ancla", "anillo", "antena", "arbol", "arena", "aroma",
        "astro", "atlas", "aurora", "avena", "bahia", "balcon", "bambu", "banco",
        "barco", "barro", "baston", "bateria", "beso", "blanco", "bloque", "bobina",
        "bosque", "boton", "brasa", "brisa", "bronce", "brujula", "bucle", "buho",
        "cable", "cabra", "cadena", "cafe", "caja", "calma", "calor", "camino",
        "campo", "canal", "canela", "canto", "caoba", "capa", "caracol", "carbon",
        "carta", "casa", "cascada", "casco", "castillo", "cauce", "cedro", "celda",
        "ceniza", "cerca", "cerro", "cesta", "chispas", "ciclo", "cielo", "ciervo",
        "cifra", "cima", "cinta", "ciruela", "ciudad", "claro", "clave", "clima",
        "cloro", "cobre", "codigo", "cofre", "cohete", "colina", "color", "cometa",
        "compas", "concha", "condor", "coral", "cordel", "corona", "corteza", "costa",
        "crater", "crema", "cristal", "cromo", "cruce", "cuadro", "cuarzo", "cubo",
        "cuerda", "cueva", "cumbre", "cuna", "cupula", "dardo", "datos", "dedal",
        "delta", "denso", "deseo", "diario", "diente", "disco", "doble", "dolar",
        "domo", "dorado", "dragon", "ducha", "duna", "duque", "eco", "efecto",
        "eje", "elenco", "enigma", "enlace", "ensayo", "envio", "epoca", "equipo",
        "erizo", "escala", "escudo", "esfera", "espiga", "espuma", "esquina", "estado",
        "estela", "estrella", "etapa", "eterno", "exito", "fabrica", "faro", "felino",
        "fibra", "fieltro", "fiesta", "figura", "filo", "filtro", "finca", "firma",
        "flama", "flecha", "flor", "flujo", "foco", "fogon", "folio", "fondo",
        "forma", "forja", "fortin", "fosil", "fragua", "fresa", "frio", "fronda",
        "fruta", "fuego", "fuente", "fuerza", "funda", "fusion", "gacela", "gafa",
        "galaxia", "galeon", "gallo", "gama", "gancho", "garza", "gema", "genio"
    )

    suspend fun encryptFile(
        context: Context,
        uri: Uri,
        passwordChars: CharArray
    ): CryptoFileResult = withContext(Dispatchers.IO) {
        if (passwordChars.isEmpty()) error("Introduce una contraseña para cifrar.")
        val info = EphemeralCacheManager.queryFileInfo(context, uri)
        val rawStream = context.contentResolver.openInputStream(uri)
            ?: error("No se pudo leer el archivo seleccionado.")

        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }

        val key = deriveAesKey(passwordChars, salt)
        passwordChars.fill('\u0000')

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))

        val outFile = EphemeralCacheManager.createTempFile(context, "enc", "locl")
        val nameBytes = info.displayName.toByteArray(Charsets.UTF_8)

        try {
            rawStream.use { input ->
                DataOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { dos ->
                    dos.write(MAGIC_HEADER)
                    dos.write(salt)
                    dos.write(iv)
                    dos.writeInt(nameBytes.size)
                    dos.write(nameBytes)

                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            cipher.update(buffer, 0, read)?.let { dos.write(it) }
                        }
                    }
                    val finalBlock = cipher.doFinal()
                    if (finalBlock.isNotEmpty()) {
                        dos.write(finalBlock)
                    }
                }
            }
        } catch (t: Throwable) {
            outFile.delete()
            throw t
        }

        CryptoFileResult(
            outputFile = outFile,
            displayName = "${info.displayName}.locl",
            originalBytes = info.sizeBytes,
            outputBytes = outFile.length(),
            mimeType = "application/octet-stream"
        )
    }

    suspend fun decryptFile(
        context: Context,
        uri: Uri,
        passwordChars: CharArray
    ): CryptoFileResult = withContext(Dispatchers.IO) {
        if (passwordChars.isEmpty()) error("Introduce la contraseña para descifrar.")
        val info = EphemeralCacheManager.queryFileInfo(context, uri)
        val rawStream = context.contentResolver.openInputStream(uri)
            ?: error("No se pudo abrir el archivo cifrado.")

        rawStream.use { stream ->
            val dis = DataInputStream(BufferedInputStream(stream))
            val magic = ByteArray(MAGIC_HEADER.size)
            dis.readFully(magic)
            if (!magic.contentEquals(MAGIC_HEADER) && !magic.contentEquals(LEGACY_MAGIC_HEADER)) {
                error("Este archivo no tiene formato válido de locl (.locl).")
            }
            val salt = ByteArray(SALT_LEN).also { dis.readFully(it) }
            val iv = ByteArray(IV_LEN).also { dis.readFully(it) }
            val nameLen = dis.readInt()
            if (nameLen <= 0 || nameLen > 1024) {
                error("Encabezado de archivo dañado.")
            }
            val nameBytes = ByteArray(nameLen).also { dis.readFully(it) }
            val originalName = String(nameBytes, Charsets.UTF_8)

            val key = deriveAesKey(passwordChars, salt)
            passwordChars.fill('\u0000')

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))

            val ext = originalName.substringAfterLast('.', "bin")
            val outFile = EphemeralCacheManager.createTempFile(context, "dec", ext)

            try {
                BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = dis.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            cipher.update(buffer, 0, read)?.let { bos.write(it) }
                        }
                    }
                    val finalPlain = try {
                        cipher.doFinal()
                    } catch (_: AEADBadTagException) {
                        error("Contraseña incorrecta o archivo modificado.")
                    }
                    if (finalPlain.isNotEmpty()) {
                        bos.write(finalPlain)
                    }
                }
            } catch (t: Throwable) {
                outFile.delete()
                throw t
            }

            CryptoFileResult(
                outputFile = outFile,
                displayName = originalName,
                originalBytes = info.sizeBytes,
                outputBytes = outFile.length(),
                mimeType = "*/*"
            )
        }
    }

    suspend fun createZip(
        context: Context,
        uris: List<Uri>,
        preset: ZipCompressionPreset
    ): CryptoFileResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) error("Selecciona al menos un archivo.")
        val outFile = EphemeralCacheManager.createTempFile(context, "pack", "zip")
        var totalInput = 0L
        val usedNames = hashSetOf<String>()

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
                zos.setLevel(preset.level)
                uris.forEachIndexed { idx, uri ->
                    currentCoroutineContext().ensureActive()
                    val info = EphemeralCacheManager.queryFileInfo(context, uri)
                    totalInput += info.sizeBytes
                    var entryName = info.displayName.replace('/', '_').ifBlank { "archivo_${idx + 1}" }
                    if (!usedNames.add(entryName)) {
                        val base = entryName.substringBeforeLast('.')
                        val ext = entryName.substringAfterLast('.', "")
                        entryName = if (ext.isNotEmpty() && base != entryName) {
                            "${base}_${idx + 1}.$ext"
                        } else {
                            "${entryName}_${idx + 1}"
                        }
                        usedNames.add(entryName)
                    }

                    zos.putNextEntry(ZipEntry(entryName))
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            if (read > 0) zos.write(buf, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }
        } catch (t: Throwable) {
            outFile.delete()
            throw t
        }

        CryptoFileResult(
            outputFile = outFile,
            displayName = "archivo_locl.zip",
            originalBytes = totalInput,
            outputBytes = outFile.length(),
            mimeType = "application/zip"
        )
    }

    suspend fun inspectZip(context: Context, zipUri: Uri): List<ZipEntryInfo> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ZipEntryInfo>()
        context.contentResolver.openInputStream(zipUri)?.use { stream ->
            ZipInputStream(BufferedInputStream(stream)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    currentCoroutineContext().ensureActive()
                    list += ZipEntryInfo(
                        name = entry.name,
                        sizeBytes = entry.size.coerceAtLeast(0L),
                        compressedBytes = entry.compressedSize.coerceAtLeast(0L),
                        isDirectory = entry.isDirectory
                    )
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } ?: error("No se pudo abrir el archivo ZIP.")
        list
    }

    suspend fun extractZipEntry(
        context: Context,
        zipUri: Uri,
        targetEntryName: String
    ): CryptoFileResult = withContext(Dispatchers.IO) {
        val safeBase = File(targetEntryName).name
        if (safeBase.isBlank() || targetEntryName.contains("..")) {
            error("Nombre de entrada no seguro en el ZIP.")
        }
        val ext = safeBase.substringAfterLast('.', "bin")
        val outFile = EphemeralCacheManager.createTempFile(context, "unzip", ext)
        var found = false

        try {
            context.contentResolver.openInputStream(zipUri)?.use { stream ->
                ZipInputStream(BufferedInputStream(stream)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        currentCoroutineContext().ensureActive()
                        if (entry.name == targetEntryName && !entry.isDirectory) {
                            FileOutputStream(outFile).use { fos ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = zis.read(buf)
                                    if (read < 0) break
                                    if (read > 0) fos.write(buf, 0, read)
                                }
                            }
                            found = true
                            break
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            if (!found) error("No se encontró la entrada dentro del ZIP.")
        } catch (t: Throwable) {
            outFile.delete()
            throw t
        }

        CryptoFileResult(
            outputFile = outFile,
            displayName = safeBase,
            originalBytes = outFile.length(),
            outputBytes = outFile.length(),
            mimeType = "*/*"
        )
    }

    fun generatePassword(
        length: Int,
        includeUpper: Boolean,
        includeLower: Boolean,
        includeDigits: Boolean,
        includeSymbols: Boolean
    ): Pair<String, Int> {
        val upper = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val lower = "abcdefghijkmnopqrstuvwxyz"
        val digits = "23456789"
        val symbols = "!@#\$%^&*()-_=+[]{}:?"

        val pools = mutableListOf<String>()
        if (includeUpper) pools += upper
        if (includeLower) pools += lower
        if (includeDigits) pools += digits
        if (includeSymbols) pools += symbols
        if (pools.isEmpty()) pools += lower

        val random = SecureRandom()
        val allChars = pools.joinToString("")
        val chars = CharArray(length.coerceIn(6, 64))

        for (i in chars.indices) {
            val source = if (i < pools.size) pools[i] else allChars
            chars[i] = source[random.nextInt(source.length)]
        }

        for (i in chars.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }

        val entropyBits = (chars.size * log2(allChars.length.toDouble())).toInt()
        return String(chars) to entropyBits
    }

    fun generatePassphrase(wordCount: Int, separator: String = "-"): Pair<String, Int> {
        val random = SecureRandom()
        val count = wordCount.coerceIn(3, 10)
        val words = (1..count).map {
            SPANISH_DICE_WORDS[random.nextInt(SPANISH_DICE_WORDS.size)]
        }
        val entropyBits = (count * log2(SPANISH_DICE_WORDS.size.toDouble())).toInt()
        return words.joinToString(separator) to entropyBits
    }

    fun computeTextHash(text: String, algorithm: HashAlgorithm): String {
        val digest = MessageDigest.getInstance(algorithm.jcaName)
        val hashBytes = digest.digest(text.toByteArray(Charsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }

    suspend fun computeFileHash(
        context: Context,
        uri: Uri,
        algorithm: HashAlgorithm
    ): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance(algorithm.jcaName)
        val buffer = ByteArray(16 * 1024)
        context.contentResolver.openInputStream(uri)?.use { input ->
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                currentCoroutineContext().ensureActive()
                digest.update(buffer, 0, read)
            }
        } ?: error("No se pudo leer el archivo.")
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun deriveAesKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_BITS)
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }
}
