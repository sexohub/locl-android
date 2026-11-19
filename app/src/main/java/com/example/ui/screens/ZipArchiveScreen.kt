package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.EphemeralCacheManager
import com.example.engine.CryptoAndArchiveEngine
import com.example.engine.CryptoFileResult
import com.example.engine.ZipCompressionPreset
import com.example.engine.ZipEntryInfo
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZipArchiveScreen(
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

    var isCreateMode by remember { mutableStateOf(true) }
    var selectedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var preset by remember { mutableStateOf(ZipCompressionPreset.NORMAL) }
    var zipUri by remember { mutableStateOf<Uri?>(null) }
    var zipName by remember { mutableStateOf<String?>(null) }
    var zipEntries by remember { mutableStateOf<List<ZipEntryInfo>>(emptyList()) }
    var isProcessing by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<CryptoFileResult?>(null) }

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
            selectedUris = emptyList()
            zipUri = null
            zipName = null
            zipEntries = emptyList()
            result = null
        }
    }

    LaunchedEffect(backgroundSignal) {
        if (backgroundSignal > 0 && isProcessing) {
            activeJob?.cancel()
            activeJob = null
            isProcessing = false
            snackbarHostState.showSnackbar("Proceso ZIP detenido al salir (0 segundo plano)")
        }
    }

    val multiFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        onSystemPickerClosed()
        if (uris.isNotEmpty()) {
            selectedUris = uris
            result = null
        }
    }

    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        onSystemPickerClosed()
        if (uri != null) {
            zipUri = uri
            result = null
            isProcessing = true
            scope.launch {
                try {
                    val info = withContext(Dispatchers.IO) {
                        EphemeralCacheManager.queryFileInfo(context, uri)
                    }
                    zipName = info.displayName
                    zipEntries = CryptoAndArchiveEngine.inspectZip(context, uri)
                } catch (e: Exception) {
                    snackbarHostState.showSnackbar(e.localizedMessage ?: "No se pudo leer el ZIP")
                } finally {
                    isProcessing = false
                }
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        onSystemPickerClosed()
        val f = result?.outputFile
        if (destUri != null && f != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.copyTempFileToUri(context, f, destUri)
                }
                snackbarHostState.showSnackbar(if (ok) "Archivo guardado" else "Error al guardar")
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Empaquetar ZIP",
                subtitle = "Compresión y extracción segura",
                onBack = {
                    activeJob?.cancel()
                    onBack()
                },
                onClearTool = {
                    activeJob?.cancel()
                    activeJob = null
                    isProcessing = false
                    result?.outputFile?.delete()
                    selectedUris = emptyList()
                    zipUri = null
                    zipName = null
                    zipEntries = emptyList()
                    result = null
                    onCacheChanged()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = isCreateMode,
                    onClick = {
                        isCreateMode = true
                        result = null
                    },
                    leadingIcon = { Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text("Crear ZIP") }
                )
                FilterChip(
                    selected = !isCreateMode,
                    onClick = {
                        isCreateMode = false
                        result = null
                    },
                    leadingIcon = { Icon(Icons.Rounded.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text("Inspeccionar / Extraer") }
                )
            }

            if (isCreateMode) {
                FilePickDropCard(
                    title = if (selectedUris.isEmpty()) "Seleccionar archivos para empaquetar"
                    else "${selectedUris.size} archivo(s) seleccionado(s)",
                    description = "Agrupa documentos o fotos en un único paquete ZIP sin subirlos a la nube.",
                    buttonText = if (selectedUris.isEmpty()) "Elegir archivos" else "Cambiar archivos",
                    icon = Icons.Rounded.FolderZip,
                    testTag = "pick_zip_inputs_button",
                    onClick = {
                        onSystemPickerOpened()
                        multiFilePicker.launch(arrayOf("*/*"))
                    }
                )

                VaultSectionCard {
                    Text("Nivel de compresión", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZipCompressionPreset.entries.forEach { p ->
                            FilterChip(
                                selected = preset == p,
                                onClick = { preset = p },
                                label = { Text(p.label) }
                            )
                        }
                    }

                    Button(
                        onClick = {
                            isProcessing = true
                            activeJob = scope.launch {
                                try {
                                    result = CryptoAndArchiveEngine.createZip(context, selectedUris, preset)
                                    onCacheChanged()
                                } catch (_: CancellationException) {
                                    // Cancelación controlada
                                } catch (e: Exception) {
                                    snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al crear ZIP")
                                } finally {
                                    isProcessing = false
                                    activeJob = null
                                }
                            }
                        },
                        enabled = selectedUris.isNotEmpty() && !isProcessing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("create_zip_button")
                    ) {
                        Text("Crear archivo ZIP")
                    }
                }
            } else {
                FilePickDropCard(
                    title = zipName ?: "Abrir archivo ZIP localmente",
                    description = "Lista el contenido sin extraer basura al disco y protege contra rutas maliciosas.",
                    buttonText = "Seleccionar ZIP",
                    icon = Icons.Rounded.Unarchive,
                    testTag = "pick_zip_inspect_button",
                    onClick = {
                        onSystemPickerOpened()
                        zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                    }
                )

                if (zipEntries.isNotEmpty()) {
                    VaultSectionCard {
                        Text(
                            text = "Contenido (${zipEntries.count { !it.isDirectory }} archivos)",
                            style = MaterialTheme.typography.titleMedium
                        )
                        zipEntries.filter { !it.isDirectory }.take(60).forEach { entry ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (entry.sizeBytes > 0) {
                                            Text(
                                                text = EphemeralCacheManager.formatBytes(entry.sizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val uri = zipUri ?: return@OutlinedButton
                                            isProcessing = true
                                            activeJob = scope.launch {
                                                try {
                                                    result = CryptoAndArchiveEngine.extractZipEntry(
                                                        context, uri, entry.name
                                                    )
                                                    onCacheChanged()
                                                } catch (_: CancellationException) {
                                                    // Cancelación controlada
                                                } catch (e: Exception) {
                                                    snackbarHostState.showSnackbar(
                                                        e.localizedMessage ?: "No se pudo extraer"
                                                    )
                                                } finally {
                                                    isProcessing = false
                                                    activeJob = null
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Extraer")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isProcessing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            result?.let { res ->
                ExportResultCard(
                    title = if (isCreateMode) "Paquete ZIP creado" else "Archivo extraído",
                    fileName = res.displayName,
                    originalBytes = if (isCreateMode) res.originalBytes else null,
                    outputBytes = res.outputBytes,
                    onSave = {
                        onSystemPickerOpened()
                        saveLauncher.launch(res.displayName)
                    },
                    onShare = {
                        onSystemPickerOpened()
                        context.startActivity(
                            EphemeralCacheManager.buildShareIntent(
                                context, res.outputFile, res.mimeType, "Compartir archivo"
                            )
                        )
                    },
                    onDiscard = {
                        res.outputFile.delete()
                        result = null
                        onCacheChanged()
                    }
                )
            }
        }
    }
}
