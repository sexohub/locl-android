package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import com.example.core.EphemeralCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

data class ConversionOutput(
    val outputFile: File,
    val displayName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val mimeType: String,
    val detailNote: String
)

enum class TextConversionMode(val label: String) {
    JSON_PRETTY("Formatear JSON"),
    JSON_MINIFY("Minificar JSON"),
    CSV_TO_JSON("CSV → JSON"),
    JSON_TO_CSV("JSON → CSV"),
    BASE64_ENCODE("Texto → Base64"),
    BASE64_DECODE("Base64 → Texto")
}

object FormatConverter {

    suspend fun imagesToPdf(
        context: Context,
        uris: List<Uri>,
        fitA4: Boolean
    ): ConversionOutput = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) error("Selecciona al menos una imagen.")

        val pdf = PdfDocument()
        var totalInputBytes = 0L

        try {
            uris.forEachIndexed { index, uri ->
                currentCoroutineContext().ensureActive()
                totalInputBytes += EphemeralCacheManager.queryFileInfo(context, uri).sizeBytes
                val bitmap = decodeScaledBitmap(context, uri, maxEdge = 2200)
                    ?: error("No se pudo leer la imagen #${index + 1}.")

                val pageWidth = if (fitA4) 595 else bitmap.width
                val pageHeight = if (fitA4) 842 else bitmap.height
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create()
                val page = pdf.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                if (fitA4) {
                    val margin = 24f
                    val availW = pageWidth - margin * 2
                    val availH = pageHeight - margin * 2
                    val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
                    val drawW = (bitmap.width * scale).roundToInt()
                    val drawH = (bitmap.height * scale).roundToInt()
                    val left = ((pageWidth - drawW) / 2f).roundToInt()
                    val top = ((pageHeight - drawH) / 2f).roundToInt()
                    val dest = Rect(left, top, left + drawW, top + drawH)
                    canvas.drawBitmap(bitmap, null, dest, Paint(Paint.FILTER_BITMAP_FLAG))
                } else {
                    canvas.drawBitmap(bitmap, 0f, 0f, null)
                }

                pdf.finishPage(page)
                bitmap.recycle()
            }

            val outFile = EphemeralCacheManager.createTempFile(context, "img_pdf", "pdf")
            FileOutputStream(outFile).use { pdf.writeTo(it) }

            ConversionOutput(
                outputFile = outFile,
                displayName = "documento_locl.pdf",
                originalBytes = totalInputBytes,
                outputBytes = outFile.length(),
                mimeType = "application/pdf",
                detailNote = "${uris.size} página(s) combinadas sin metadatos"
            )
        } finally {
            pdf.close()
        }
    }

    suspend fun pdfToImages(
        context: Context,
        pdfUri: Uri,
        format: ImageOutputFormat,
        renderScale: Float = 2.0f
    ): ConversionOutput = withContext(Dispatchers.IO) {
        val info = EphemeralCacheManager.queryFileInfo(context, pdfUri)
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: error("No se pudo abrir el archivo PDF.")

        pfd.use { descriptor ->
            val renderer = PdfRenderer(descriptor)
            renderer.use { pdf ->
                val count = pdf.pageCount
                if (count <= 0) error("El PDF no contiene páginas.")

                val compressFmt = when (format) {
                    ImageOutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
                    ImageOutputFormat.PNG -> Bitmap.CompressFormat.PNG
                    ImageOutputFormat.WEBP -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
                        else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                    }
                }

                val baseName = info.displayName.substringBeforeLast('.').ifBlank { "documento" }

                if (count == 1) {
                    val page = pdf.openPage(0)
                    val w = (page.width * renderScale).roundToInt().coerceAtLeast(100)
                    val h = (page.height * renderScale).roundToInt().coerceAtLeast(100)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()

                    val outFile = EphemeralCacheManager.createTempFile(context, "pdf_p1", format.extension)
                    FileOutputStream(outFile).use { bmp.compress(compressFmt, 92, it) }
                    bmp.recycle()

                    return@withContext ConversionOutput(
                        outputFile = outFile,
                        displayName = "${baseName}_pag1.${format.extension}",
                        originalBytes = info.sizeBytes,
                        outputBytes = outFile.length(),
                        mimeType = format.mimeType,
                        detailNote = "1 página renderizada (${w}x${h} px)"
                    )
                }

                val zipFile = EphemeralCacheManager.createTempFile(context, "pdf_imgs", "zip")
                try {
                    ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                        for (i in 0 until count) {
                            currentCoroutineContext().ensureActive()
                            val page = pdf.openPage(i)
                            val w = (page.width * renderScale).roundToInt().coerceAtLeast(100)
                            val h = (page.height * renderScale).roundToInt().coerceAtLeast(100)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            page.close()

                            zos.putNextEntry(ZipEntry("${baseName}_pag_${i + 1}.${format.extension}"))
                            bmp.compress(compressFmt, 92, zos)
                            zos.closeEntry()
                            bmp.recycle()
                        }
                    }
                } catch (t: Throwable) {
                    zipFile.delete()
                    throw t
                }

                ConversionOutput(
                    outputFile = zipFile,
                    displayName = "${baseName}_paginas_${format.extension}.zip",
                    originalBytes = info.sizeBytes,
                    outputBytes = zipFile.length(),
                    mimeType = "application/zip",
                    detailNote = "$count páginas exportadas en archivo ZIP"
                )
            }
        }
    }

    suspend fun textToPdf(
        context: Context,
        title: String,
        bodyText: String
    ): ConversionOutput = withContext(Dispatchers.IO) {
        if (bodyText.isBlank()) error("El texto está vacío.")

        val pageWidth = 595
        val pageHeight = 842
        val margin = 44f
        val contentWidth = (pageWidth - margin * 2).toInt()

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 18f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val fullLayout = StaticLayout.Builder
            .obtain(bodyText, 0, bodyText.length, bodyPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.15f)
            .build()

        val pdf = PdfDocument()
        try {
            var lineIdx = 0
            var pageNum = 1
            val totalLines = fullLayout.lineCount

            while (lineIdx < totalLines) {
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                val page = pdf.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                var yCursor = margin
                if (pageNum == 1 && title.isNotBlank()) {
                    canvas.drawText(title.take(60), margin, yCursor + 18f, titlePaint)
                    yCursor += 38f
                }

                val maxBottom = pageHeight - margin
                while (lineIdx < totalLines) {
                    val lineHeight = fullLayout.getLineBottom(lineIdx) - fullLayout.getLineTop(lineIdx)
                    if (yCursor + lineHeight > maxBottom) break

                    val lineStart = fullLayout.getLineStart(lineIdx)
                    val lineEnd = fullLayout.getLineEnd(lineIdx)
                    val lineText = bodyText.substring(lineStart, lineEnd).trimEnd('\n', '\r')
                    canvas.drawText(lineText, margin, yCursor - fullLayout.getLineAscent(lineIdx), bodyPaint)
                    yCursor += lineHeight
                    lineIdx++
                }

                pdf.finishPage(page)
                pageNum++
            }

            val outFile = EphemeralCacheManager.createTempFile(context, "txt_pdf", "pdf")
            FileOutputStream(outFile).use { pdf.writeTo(it) }

            val safeTitle = title.trim().ifBlank { "nota_privada" }
                .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .take(32)

            ConversionOutput(
                outputFile = outFile,
                displayName = "${safeTitle}.pdf",
                originalBytes = bodyText.toByteArray(Charsets.UTF_8).size.toLong(),
                outputBytes = outFile.length(),
                mimeType = "application/pdf",
                detailNote = "${pageNum - 1} página(s) generadas offline"
            )
        } finally {
            pdf.close()
        }
    }

    fun convertStructuredText(input: String, mode: TextConversionMode): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) error("Introduce texto o carga un archivo primero.")

        return when (mode) {
            TextConversionMode.JSON_PRETTY -> {
                when {
                    trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
                    trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
                    else -> error("El contenido no es un objeto o arreglo JSON válido.")
                }
            }
            TextConversionMode.JSON_MINIFY -> {
                when {
                    trimmed.startsWith("{") -> JSONObject(trimmed).toString()
                    trimmed.startsWith("[") -> JSONArray(trimmed).toString()
                    else -> error("El contenido no es JSON válido.")
                }
            }
            TextConversionMode.CSV_TO_JSON -> csvToJson(trimmed)
            TextConversionMode.JSON_TO_CSV -> jsonToCsv(trimmed)
            TextConversionMode.BASE64_ENCODE -> {
                Base64.encodeToString(input.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            }
            TextConversionMode.BASE64_DECODE -> {
                val bytes = Base64.decode(trimmed, Base64.DEFAULT)
                String(bytes, Charsets.UTF_8)
            }
        }
    }

    private fun csvToJson(csv: String): String {
        val lines = csv.lines().filter { it.isNotBlank() }
        if (lines.size < 2) error("El CSV necesita al menos una fila de encabezados y una de datos.")
        val headers = parseCsvLine(lines.first())
        val array = JSONArray()
        for (i in 1 until lines.size) {
            val cols = parseCsvLine(lines[i])
            val obj = JSONObject()
            headers.forEachIndexed { idx, header ->
                obj.put(header, cols.getOrElse(idx) { "" })
            }
            array.put(obj)
        }
        return array.toString(2)
    }

    private fun jsonToCsv(jsonStr: String): String {
        val array = JSONArray(jsonStr)
        if (array.length() == 0) return ""
        val keys = linkedSetOf<String>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val iter = obj.keys()
            while (iter.hasNext()) keys.add(iter.next())
        }
        val keyList = keys.toList()
        val sb = StringBuilder()
        sb.append(keyList.joinToString(",") { escapeCsv(it) }).append('\n')
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val row = keyList.joinToString(",") { key ->
                escapeCsv(if (obj.has(key) && !obj.isNull(key)) obj.get(key).toString() else "")
            }
            sb.append(row).append('\n')
        }
        return sb.toString().trimEnd()
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    result += current.toString().trim()
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        result += current.toString().trim()
        return result
    }

    private fun escapeCsv(value: String): String {
        return if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        var longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / 2 >= maxEdge) {
            longest /= 2
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}
