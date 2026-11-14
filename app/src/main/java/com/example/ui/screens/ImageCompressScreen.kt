package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.EphemeralCacheManager
import com.example.engine.CompressedImageResult
import com.example.engine.CryptoAndArchiveEngine
import com.example.engine.ImageOutputFormat
import com.example.engine.ImageProcessor
import com.example.engine.MaxImageDimension
import com.example.engine.ZipCompressionPreset
import com.example.ui.components.ExportResultCard
import com.example.ui.components.FilePickDropCard
import com.example.ui.components.ResponsiveToolBody
import com.example.ui.components.VaultSectionCard
import com.example.ui.components.VaultToolTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

private data class BatchCompressedState(
    val outputFile: File,
    val displayName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val mimeType: String,
    val note: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageCompressScreen(
    purgeSignal: Int,
    backgroundSignal: Int,
    onSystemPickerOpened: () -> Unit,
    onSystemPickerClosed: () -> Unit,
    onCacheChanged: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var selectedTotalSize by remember { mutableStateOf(0L) }
    var quality by remember { mutableFloatStateOf(78f) }
    var maxDimension by remember { mutableStateOf(MaxImageDimension.HD_1920) }
    var outputFormat by remember { mutableStateOf(ImageOutputFormat.JPEG) }
    var stripExif by remember { mutableStateOf(true) }

    var isProcessing by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var singleResult by remember { mutableStateOf<CompressedImageResult?>(null) }
    var batchResult by remember { mutableStateOf<BatchCompressedState?>(null) }

    LaunchedEffect(purgeSignal) {
        if (purgeSignal > 0) {
            selectedUris = emptyList()
            selectedTotalSize = 0L
            singleResult = null
            batchResult = null
        }
    }

    LaunchedEffect(backgroundSignal) {
        if (backgroundSignal > 0 && isProcessing) {
            activeJob?.cancel()
            activeJob = null
            isProcessing = false
            progressText = ""
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris ->
        onSystemPickerClosed()
        if (uris.isNotEmpty()) {
            selectedUris = uris
            singleResult = null
            batchResult = null
            scope.launch {
                val total = withContext(Dispatchers.IO) {
                    uris.sumOf { EphemeralCacheManager.queryFileInfo(context, it).sizeBytes }
                }
                selectedTotalSize = total
            }
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        onSystemPickerClosed()
        val fileToSave = singleResult?.outputFile ?: batchResult?.outputFile
        if (destUri != null && fileToSave != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.copyTempFileToUri(context, fileToSave, destUri)
                }
                snackbarHostState.showSnackbar(
                    if (ok) "Archivo guardado de forma local" else "No se pudo guardar el archivo"
                )
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Comprimir Fotos",
                subtitle = "100% local · Sin historial",
                onBack = {
                    activeJob?.cancel()
                    onBack()
                },
                onClearTool = {
                    activeJob?.cancel()
                    singleResult?.outputFile?.delete()
                    batchResult?.outputFile?.delete()
                    selectedUris = emptyList()
                    selectedTotalSize = 0L
                    singleResult = null
                    batchResult = null
                    onCacheChanged()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            FilePickDropCard(
                title = if (selectedUris.isEmpty()) "Elegir fotos (1 o hasta 20)"
                else "${selectedUris.size} foto(s) seleccionada(s) · ${EphemeralCacheManager.formatBytes(selectedTotalSize)}",
                description = "Selector nativo de Android sin permisos de almacenamiento.",
                buttonText = if (selectedUris.isEmpty()) "Seleccionar fotos" else "Cambiar selección",
                icon = Icons.Rounded.PhotoLibrary,
                testTag = "pick_images_button",
                onClick = {
                    onSystemPickerOpened()
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            )

            if (selectedUris.size == 1) {
                AsyncImage(
                    model = selectedUris.first(),
                    contentDescription = "Vista previa de la foto seleccionada",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(MaterialTheme.shapes.medium)
                )
            }

            VaultSectionCard {
                Text("Ajustes de compresión", style = MaterialTheme.typography.titleMedium)

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Calidad de imagen", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "${quality.roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = quality,
                        onValueChange = { quality = it },
                        valueRange = 10f..95f,
                        enabled = outputFormat != ImageOutputFormat.PNG && !isProcessing,
                        modifier = Modifier.testTag("image_quality_slider")
                    )
                    if (outputFormat == ImageOutputFormat.PNG) {
                        Text(
                            text = "PNG es formato sin pérdida; usa JPEG o WEBP para máxima reducción.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }

                Text("Lado máximo", style = MaterialTheme.typography.bodyMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MaxImageDimension.entries.forEach { preset ->
                        FilterChip(
                            selected = maxDimension == preset,
                            onClick = { maxDimension = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }

                Text("Formato de salida", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImageOutputFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = outputFormat == fmt,
                            onClick = { outputFormat = fmt },
                            label = { Text(fmt.label) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Eliminar metadatos EXIF y GPS", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Borra ubicación, modelo de cámara y fecha original.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = stripExif,
                        onCheckedChange = { stripExif = it }
                    )
                }

                Button(
                    onClick = {
                        if (selectedUris.isEmpty()) return@Button
                        isProcessing = true
                        singleResult = null
                        batchResult = null
                        val job = scope.launch {
                            try {
                                if (selectedUris.size == 1) {
                                    progressText = "Comprimiendo imagen..."
                                    val res = ImageProcessor.compressImage(
                                        context = context,
                                        uri = selectedUris.first(),
                                        quality = quality.roundToInt(),
                                        maxDimension = maxDimension,
                                        format = outputFormat,
                                        stripExif = stripExif
                                    )
                                    singleResult = res
                                } else {
                                    val zipFile = EphemeralCacheManager.createTempFile(context, "fotos_cmp", "zip")
                                    var totalIn = 0L
                                    withContext(Dispatchers.IO) {
                                        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                                            selectedUris.forEachIndexed { idx, uri ->
                                                withContext(Dispatchers.Main) {
                                                    progressText = "Procesando ${idx + 1} de ${selectedUris.size}..."
                                                }
                                                val res = ImageProcessor.compressImage(
                                                    context = context,
                                                    uri = uri,
                                                    quality = quality.roundToInt(),
                                                    maxDimension = maxDimension,
                                                    format = outputFormat,
                                                    stripExif = stripExif
                                                )
                                                totalIn += res.originalBytes
                                                zos.putNextEntry(ZipEntry("${idx + 1}_${res.displayName}"))
                                                res.outputFile.inputStream().use { it.copyTo(zos) }
                                                zos.closeEntry()
                                                res.outputFile.delete()
                                            }
                                        }
                                    }
                                    batchResult = BatchCompressedState(
                                        outputFile = zipFile,
                                        displayName = "fotos_comprimidas_locl.zip",
                                        originalBytes = totalIn,
                                        outputBytes = zipFile.length(),
                                        mimeType = "application/zip",
                                        note = "${selectedUris.size} fotos comprimidas en lote (${outputFormat.label})"
                                    )
                                }
                                onCacheChanged()
                            } catch (_: CancellationException) {
                                snackbarHostState.showSnackbar("Compresión cancelada")
                            } catch (e: Exception) {
                                snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al comprimir")
                            } finally {
                                isProcessing = false
                                progressText = ""
                            }
                        }
                        activeJob = job
                    },
                    enabled = selectedUris.isNotEmpty() && !isProcessing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 50.dp)
                        .testTag("compress_images_action")
                ) {
                    Icon(Icons.Rounded.Compress, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(
                        if (selectedUris.size > 1) "Comprimir ${selectedUris.size} fotos (ZIP)"
                        else "Comprimir foto"
                    )
                }

                if (isProcessing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)))
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            singleResult?.let { res ->
                ExportResultCard(
                    title = "Foto comprimida",
                    fileName = res.displayName,
                    originalBytes = res.originalBytes,
                    outputBytes = res.outputBytes,
                    extraNote = "${res.width} × ${res.height} px · " +
                        if (res.exifStripped) "EXIF y GPS eliminados" else "EXIF básico conservado",
                    onSave = {
                        onSystemPickerOpened()
                        saveFileLauncher.launch(res.displayName)
                    },
                    onShare = {
                        onSystemPickerOpened()
                        context.startActivity(
                            EphemeralCacheManager.buildShareIntent(
                                context, res.outputFile, res.mimeType, "Compartir foto comprimida"
                            )
                        )
                    },
                    onDiscard = {
                        res.outputFile.delete()
                        singleResult = null
                        onCacheChanged()
                    }
                )
            }

            batchResult?.let { res ->
                ExportResultCard(
                    title = "Lote comprimido",
                    fileName = res.displayName,
                    originalBytes = res.originalBytes,
                    outputBytes = res.outputBytes,
                    extraNote = res.note,
                    onSave = {
                        onSystemPickerOpened()
                        saveFileLauncher.launch(res.displayName)
                    },
                    onShare = {
                        onSystemPickerOpened()
                        context.startActivity(
                            EphemeralCacheManager.buildShareIntent(
                                context, res.outputFile, res.mimeType, "Compartir ZIP de fotos"
                            )
                        )
                    },
                    onDiscard = {
                        res.outputFile.delete()
                        batchResult = null
                        onCacheChanged()
                    }
                )
            }
        }
    }
}
