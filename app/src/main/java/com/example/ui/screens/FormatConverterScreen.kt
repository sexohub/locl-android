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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.core.EphemeralCacheManager
import com.example.engine.ConversionOutput
import com.example.engine.FormatConverter
import com.example.engine.ImageOutputFormat
import com.example.engine.ImageProcessor
import com.example.engine.MaxImageDimension
import com.example.engine.TextConversionMode
import com.example.ui.components.ExportResultCard
import com.example.ui.components.FilePickDropCard
import com.example.ui.components.ResponsiveToolBody
import com.example.ui.components.VaultSectionCard
import com.example.ui.components.VaultToolTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ConverterTab(val label: String) {
    AUDIO("Audio"),
    IMG_TO_PDF("Imgs → PDF"),
    PDF_TO_IMG("PDF → Imgs"),
    IMG_FORMAT("Img ↔ Img"),
    DATA_TEXT("JSON / CSV / Texto")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FormatConverterScreen(
    purgeSignal: Int,
    backgroundSignal: Int,
    onSystemPickerOpened: () -> Unit,
    onSystemPickerClosed: () -> Unit,
    onCacheChanged: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var activeTab by remember { mutableStateOf(ConverterTab.AUDIO) }
    var isProcessing by remember { mutableStateOf(false) }
    var fileResult by remember { mutableStateOf<ConversionOutput?>(null) }
    var localClearSignal by remember { mutableIntStateOf(0) }

    // Img -> PDF
    var pdfImagesUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var fitA4 by remember { mutableStateOf(true) }

    // PDF -> Img
    var selectedPdfUri by remember { mutableStateOf<Uri?>(null) }
    var selectedPdfName by remember { mutableStateOf<String?>(null) }
    var pdfImgFormat by remember { mutableStateOf(ImageOutputFormat.PNG) }

    // Img <-> Img
    var singleImgUri by remember { mutableStateOf<Uri?>(null) }
    var singleImgName by remember { mutableStateOf<String?>(null) }
    var targetImgFormat by remember { mutableStateOf(ImageOutputFormat.WEBP) }

    // Data/Text
    var rawTextInput by remember { mutableStateOf("") }
    var textOutput by remember { mutableStateOf("") }

    LaunchedEffect(purgeSignal) {
        if (purgeSignal > 0) {
            pdfImagesUris = emptyList()
            selectedPdfUri = null
            selectedPdfName = null
            singleImgUri = null
            singleImgName = null
            rawTextInput = ""
            textOutput = ""
            fileResult = null
        }
    }

    val multiImgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        onSystemPickerClosed()
        if (uris.isNotEmpty()) {
            pdfImagesUris = uris
            fileResult = null
        }
    }

    val singleImgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        onSystemPickerClosed()
        if (uri != null) {
            singleImgUri = uri
            fileResult = null
            scope.launch {
                singleImgName = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.queryFileInfo(context, uri).displayName
                }
            }
        }
    }

    val pdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        onSystemPickerClosed()
        if (uri != null) {
            selectedPdfUri = uri
            fileResult = null
            scope.launch {
                selectedPdfName = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.queryFileInfo(context, uri).displayName
                }
            }
        }
    }

    val textFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        onSystemPickerClosed()
        if (uri != null) {
            scope.launch {
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                }
                rawTextInput = content.take(120_000)
                textOutput = ""
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        onSystemPickerClosed()
        val f = fileResult?.outputFile
        if (destUri != null && f != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.copyTempFileToUri(context, f, destUri)
                }
                snackbarHostState.showSnackbar(if (ok) "Archivo convertido guardado" else "No se pudo guardar")
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Convertir Formatos",
                subtitle = "Audio · PDF · Imágenes · JSON/CSV",
                onBack = onBack,
                onClearTool = {
                    fileResult?.outputFile?.delete()
                    fileResult = null
                    pdfImagesUris = emptyList()
                    selectedPdfUri = null
                    selectedPdfName = null
                    singleImgUri = null
                    singleImgName = null
                    rawTextInput = ""
                    textOutput = ""
                    localClearSignal++
                    onCacheChanged()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ConverterTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = {
                            activeTab = tab
                            fileResult = null
                        },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("converter_tab_${tab.name}")
                    )
                }
            }

            when (activeTab) {
                ConverterTab.AUDIO -> {
                    AudioConverterSection(
                        purgeSignal = purgeSignal,
                        clearSignal = localClearSignal,
                        backgroundSignal = backgroundSignal,
                        snackbarHostState = snackbarHostState,
                        onSystemPickerOpened = onSystemPickerOpened,
                        onSystemPickerClosed = onSystemPickerClosed,
                        onResultReady = { output ->
                            fileResult?.outputFile?.delete()
                            fileResult = output
                        },
                        onClearResult = {
                            fileResult?.outputFile?.delete()
                            fileResult = null
                        },
                        onCacheChanged = onCacheChanged
                    )
                }

                ConverterTab.IMG_TO_PDF -> {
                    FilePickDropCard(
                        title = if (pdfImagesUris.isEmpty()) "Combinar imágenes en PDF"
                        else "${pdfImagesUris.size} imagen(es) listas para PDF",
                        description = "Ideal para documentos escaneados o recibos privados sin subirlos a la nube.",
                        buttonText = "Elegir imágenes",
                        icon = Icons.Rounded.PictureAsPdf,
                        onClick = {
                            onSystemPickerOpened()
                            multiImgPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )

                    VaultSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Ajustar a página A4", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Si se desactiva, cada página conserva el tamaño exacto de la foto.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = fitA4, onCheckedChange = { fitA4 = it })
                        }

                        Button(
                            onClick = {
                                isProcessing = true
                                scope.launch {
                                    try {
                                        fileResult = FormatConverter.imagesToPdf(context, pdfImagesUris, fitA4)
                                        onCacheChanged()
                                    } catch (e: Exception) {
                                        snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al crear PDF")
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            },
                            enabled = pdfImagesUris.isNotEmpty() && !isProcessing,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 50.dp)
                        ) {
                            Text("Generar PDF offline")
                        }
                    }
                }

                ConverterTab.PDF_TO_IMG -> {
                    FilePickDropCard(
                        title = selectedPdfName ?: "Extraer páginas de PDF a imagen",
                        description = "Renderizado nativo con PdfRenderer. Exporta imagen única o paquete ZIP.",
                        buttonText = "Seleccionar archivo PDF",
                        icon = Icons.Rounded.PictureAsPdf,
                        onClick = {
                            onSystemPickerOpened()
                            pdfPicker.launch(arrayOf("application/pdf"))
                        }
                    )

                    VaultSectionCard {
                        Text("Formato de imagen de salida", style = MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ImageOutputFormat.entries.forEach { fmt ->
                                FilterChip(
                                    selected = pdfImgFormat == fmt,
                                    onClick = { pdfImgFormat = fmt },
                                    label = { Text(fmt.label) }
                                )
                            }
                        }

                        Button(
                            onClick = {
                                val uri = selectedPdfUri ?: return@Button
                                isProcessing = true
                                scope.launch {
                                    try {
                                        fileResult = FormatConverter.pdfToImages(context, uri, pdfImgFormat)
                                        onCacheChanged()
                                    } catch (e: Exception) {
                                        snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al renderizar PDF")
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            },
                            enabled = selectedPdfUri != null && !isProcessing,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 50.dp)
                        ) {
                            Text("Convertir páginas")
                        }
                    }
                }

                ConverterTab.IMG_FORMAT -> {
                    FilePickDropCard(
                        title = singleImgName ?: "Convertir formato de imagen",
                        description = "Convierte entre PNG, JPEG y WEBP eliminando metadatos.",
                        buttonText = "Seleccionar imagen",
                        icon = Icons.Rounded.Image,
                        onClick = {
                            onSystemPickerOpened()
                            singleImgPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )

                    VaultSectionCard {
                        Text("Convertir a:", style = MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ImageOutputFormat.entries.forEach { fmt ->
                                FilterChip(
                                    selected = targetImgFormat == fmt,
                                    onClick = { targetImgFormat = fmt },
                                    label = { Text(fmt.label) }
                                )
                            }
                        }

                        Button(
                            onClick = {
                                val uri = singleImgUri ?: return@Button
                                isProcessing = true
                                scope.launch {
                                    try {
                                        val res = ImageProcessor.compressImage(
                                            context = context,
                                            uri = uri,
                                            quality = 92,
                                            maxDimension = MaxImageDimension.ORIGINAL,
                                            format = targetImgFormat,
                                            stripExif = true
                                        )
                                        fileResult = ConversionOutput(
                                            outputFile = res.outputFile,
                                            displayName = res.displayName,
                                            originalBytes = res.originalBytes,
                                            outputBytes = res.outputBytes,
                                            mimeType = res.mimeType,
                                            detailNote = "Convertida a ${targetImgFormat.label} (${res.width}×${res.height} px)"
                                        )
                                        onCacheChanged()
                                    } catch (e: Exception) {
                                        snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al convertir")
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            },
                            enabled = singleImgUri != null && !isProcessing,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 50.dp)
                        ) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("Convertir a ${targetImgFormat.label}")
                        }
                    }
                }

                ConverterTab.DATA_TEXT -> {
                    VaultSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Entrada de texto / datos", style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(
                                onClick = {
                                    onSystemPickerOpened()
                                    textFilePicker.launch(arrayOf("text/*", "application/json", "*/*"))
                                }
                            ) {
                                Text("Cargar archivo")
                            }
                        }

                        OutlinedTextField(
                            value = rawTextInput,
                            onValueChange = { rawTextInput = it },
                            label = { Text("Pega JSON, CSV, Base64 o texto plano") },
                            minLines = 5,
                            maxLines = 9,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("converter_text_input")
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextConversionMode.entries.forEach { mode ->
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            FormatConverter.convertStructuredText(rawTextInput, mode)
                                        }.onSuccess {
                                            textOutput = it
                                        }.onFailure { err ->
                                            scope.launch {
                                                snackbarHostState.showSnackbar(err.localizedMessage ?: "Formato inválido")
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(mode.label)
                                }
                            }
                        }

                        Button(
                            onClick = {
                                isProcessing = true
                                scope.launch {
                                    try {
                                        fileResult = FormatConverter.textToPdf(
                                            context = context,
                                            title = "Documento Privado",
                                            bodyText = textOutput.ifBlank { rawTextInput }
                                        )
                                        onCacheChanged()
                                    } catch (e: Exception) {
                                        snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al exportar PDF")
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            },
                            enabled = rawTextInput.isNotBlank() && !isProcessing,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("Exportar texto a PDF")
                        }
                    }

                    if (textOutput.isNotEmpty()) {
                        VaultSectionCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Resultado transformado", style = MaterialTheme.typography.titleMedium)
                                OutlinedButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(textOutput))
                                        scope.launch { snackbarHostState.showSnackbar("Copiado al portapapeles") }
                                    }
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Copiar")
                                }
                            }
                            OutlinedTextField(
                                value = textOutput,
                                onValueChange = {},
                                readOnly = true,
                                minLines = 5,
                                maxLines = 10,
                                textStyle = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            if (isProcessing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            fileResult?.let { res ->
                ExportResultCard(
                    title = "Conversión completada",
                    fileName = res.displayName,
                    originalBytes = res.originalBytes,
                    outputBytes = res.outputBytes,
                    extraNote = res.detailNote,
                    onSave = {
                        onSystemPickerOpened()
                        saveLauncher.launch(res.displayName)
                    },
                    onShare = {
                        onSystemPickerOpened()
                        context.startActivity(
                            EphemeralCacheManager.buildShareIntent(
                                context, res.outputFile, res.mimeType, "Compartir archivo convertido"
                            )
                        )
                    },
                    onDiscard = {
                        res.outputFile.delete()
                        fileResult = null
                        onCacheChanged()
                    }
                )
            }
        }
    }
}
