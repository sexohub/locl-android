package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.EphemeralCacheManager
import com.example.engine.CompressedImageResult
import com.example.engine.ExifInspectionResult
import com.example.engine.ImageOutputFormat
import com.example.engine.ImageProcessor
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

@Composable
fun MetadataScrubberScreen(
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

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var inspection by remember { mutableStateOf<ExifInspectionResult?>(null) }
    var scrubbedResult by remember { mutableStateOf<CompressedImageResult?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeJob?.cancel()
            activeJob = null
        }
    }

    LaunchedEffect(purgeSignal) {
        if (purgeSignal > 0) {
            activeJob?.cancel()
            activeJob = null
            isProcessing = false
            selectedUri = null
            inspection = null
            scrubbedResult = null
        }
    }

    LaunchedEffect(backgroundSignal) {
        if (backgroundSignal > 0 && isProcessing) {
            activeJob?.cancel()
            activeJob = null
            isProcessing = false
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        onSystemPickerClosed()
        if (uri != null) {
            selectedUri = uri
            scrubbedResult = null
            isProcessing = true
            scope.launch {
                try {
                    inspection = ImageProcessor.inspectExif(context, uri)
                } catch (e: Exception) {
                    snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al inspeccionar foto")
                } finally {
                    isProcessing = false
                }
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg")
    ) { destUri ->
        onSystemPickerClosed()
        val f = scrubbedResult?.outputFile
        if (destUri != null && f != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.copyTempFileToUri(context, f, destUri)
                }
                snackbarHostState.showSnackbar(if (ok) "Imagen limpia guardada" else "No se pudo guardar")
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Limpiar Metadatos",
                subtitle = "Auditoría EXIF, GPS y dispositivo",
                onBack = {
                    activeJob?.cancel()
                    onBack()
                },
                onClearTool = {
                    activeJob?.cancel()
                    activeJob = null
                    isProcessing = false
                    scrubbedResult?.outputFile?.delete()
                    selectedUri = null
                    inspection = null
                    scrubbedResult = null
                    onCacheChanged()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            FilePickDropCard(
                title = inspection?.fileName ?: "Analizar foto antes de compartir",
                description = "Detecta coordenadas GPS ocultas, modelo de teléfono, fecha y etiquetas XMP.",
                buttonText = if (inspection == null) "Seleccionar foto" else "Analizar otra foto",
                icon = Icons.Rounded.Photo,
                testTag = "pick_exif_photo_button",
                onClick = {
                    onSystemPickerOpened()
                    photoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            )

            if (isProcessing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            inspection?.let { info ->
                val sensitiveCount = info.tags.count { it.isSensitive }
                VaultSectionCard(
                    borderColor = if (info.hasGps) MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.outlineVariant
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                info.hasGps -> Icons.Rounded.GpsFixed
                                sensitiveCount > 0 -> Icons.Rounded.Warning
                                else -> Icons.Rounded.CheckCircle
                            },
                            contentDescription = null,
                            tint = when {
                                info.hasGps -> MaterialTheme.colorScheme.error
                                sensitiveCount > 0 -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                        Column {
                            Text(
                                text = when {
                                    info.hasGps -> "¡Atención! Ubicación GPS detectada"
                                    sensitiveCount > 0 -> "$sensitiveCount metadato(s) identificable(s)"
                                    info.tags.isEmpty() -> "Sin etiquetas EXIF detectadas"
                                    else -> "Solo metadatos técnicos básicos"
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${info.width} × ${info.height} px · ${EphemeralCacheManager.formatBytes(info.fileSizeBytes)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (info.tags.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            info.tags.forEach { tag ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (tag.isSensitive) {
                                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (tag.isSensitive) MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                                        else MaterialTheme.colorScheme.outlineVariant
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = tag.label,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(0.48f)
                                        )
                                        Text(
                                            text = tag.value,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (tag.isSensitive) MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(0.52f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val uri = selectedUri ?: return@Button
                            isProcessing = true
                            activeJob = scope.launch {
                                try {
                                    scrubbedResult = ImageProcessor.scrubAllMetadata(
                                        context = context,
                                        uri = uri,
                                        outputFormat = ImageOutputFormat.JPEG,
                                        quality = 95
                                    )
                                    onCacheChanged()
                                } catch (_: CancellationException) {
                                    // Cancelación controlada
                                } catch (e: Exception) {
                                    snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al limpiar")
                                } finally {
                                    isProcessing = false
                                    activeJob = null
                                }
                            }
                        },
                        enabled = !isProcessing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("scrub_metadata_button")
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Purgar todos los metadatos")
                    }
                }
            }

            scrubbedResult?.let { res ->
                ExportResultCard(
                    title = "Imagen limpia · 0 rastros EXIF",
                    fileName = res.displayName,
                    originalBytes = res.originalBytes,
                    outputBytes = res.outputBytes,
                    extraNote = "GPS, cámara, software y fecha eliminados por completo.",
                    onSave = {
                        onSystemPickerOpened()
                        saveLauncher.launch(res.displayName)
                    },
                    onShare = {
                        onSystemPickerOpened()
                        context.startActivity(
                            EphemeralCacheManager.buildShareIntent(
                                context, res.outputFile, res.mimeType, "Compartir foto sin metadatos"
                            )
                        )
                    },
                    onDiscard = {
                        res.outputFile.delete()
                        scrubbedResult = null
                        onCacheChanged()
                    }
                )
            }
        }
    }
}
