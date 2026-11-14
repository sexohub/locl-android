package com.example.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VideoSettings
import androidx.compose.ui.graphics.vector.ImageVector

enum class ToolCategory(val label: String) {
    ALL("Todos"),
    MEDIA("Multimedia"),
    CONVERSION("Conversión"),
    PRIVACY("Privacidad"),
    SECURITY("Seguridad")
}

enum class AccentRole {
    PRIMARY,
    SECONDARY,
    TERTIARY
}

enum class VaultTool(
    val route: String,
    val title: String,
    val subtitle: String,
    val formatBadge: String,
    val category: ToolCategory,
    val icon: ImageVector,
    val accent: AccentRole
) {
    IMAGE_COMPRESS(
        route = "tool_image_compress",
        title = "Comprimir Fotos",
        subtitle = "Reduce peso, ajusta resolución y borra rastros EXIF al instante.",
        formatBadge = "JPG · WEBP · PNG",
        category = ToolCategory.MEDIA,
        icon = Icons.Rounded.Compress,
        accent = AccentRole.PRIMARY
    ),
    VIDEO_COMPRESS(
        route = "tool_video_compress",
        title = "Comprimir Vídeos",
        subtitle = "Transcodifica en primer plano a H.264/H.265 y silencia audio.",
        formatBadge = "MP4 · H.265 · 720p",
        category = ToolCategory.MEDIA,
        icon = Icons.Rounded.VideoSettings,
        accent = AccentRole.SECONDARY
    ),
    FORMAT_CONVERTER(
        route = "tool_format_converter",
        title = "Convertir Formatos",
        subtitle = "Audio (OPUS → MP3/M4A/WAV), PDF ↔ Imágenes y JSON/CSV offline.",
        formatBadge = "AUDIO · PDF · IMG",
        category = ToolCategory.CONVERSION,
        icon = Icons.Rounded.SwapHoriz,
        accent = AccentRole.TERTIARY
    ),
    METADATA_SCRUBBER(
        route = "tool_metadata_scrubber",
        title = "Limpiar Metadatos",
        subtitle = "Inspecciona GPS, cámara y fecha ocultos y púrgalos de raíz.",
        formatBadge = "EXIF · GPS · XMP",
        category = ToolCategory.PRIVACY,
        icon = Icons.Rounded.CleaningServices,
        accent = AccentRole.PRIMARY
    ),
    FILE_ENCRYPTOR(
        route = "tool_file_encryptor",
        title = "Cifrar Archivos",
        subtitle = "Protección local AES-256-GCM con clave derivada PBKDF2.",
        formatBadge = "AES-256-GCM",
        category = ToolCategory.SECURITY,
        icon = Icons.Rounded.EnhancedEncryption,
        accent = AccentRole.SECONDARY
    ),
    ZIP_ARCHIVE(
        route = "tool_zip_archive",
        title = "Empaquetar ZIP",
        subtitle = "Crea o inspecciona y extrae archivos ZIP sin salir del teléfono.",
        formatBadge = "ZIP · EXTRACTOR",
        category = ToolCategory.CONVERSION,
        icon = Icons.Rounded.Archive,
        accent = AccentRole.TERTIARY
    ),
    EPHEMERAL_NOTES(
        route = "tool_ephemeral_notes",
        title = "Bloc en RAM",
        subtitle = "Notas efímeras que jamás tocan el disco y se incineran al salir.",
        formatBadge = "VOLÁTIL · PDF",
        category = ToolCategory.PRIVACY,
        icon = Icons.Rounded.EditNote,
        accent = AccentRole.PRIMARY
    ),
    SECURITY_UTILS(
        route = "tool_security_utils",
        title = "Claves y Hashes",
        subtitle = "Genera contraseñas seguras y verifica firmas SHA-256 / MD5.",
        formatBadge = "SHA-256 · CSPRNG",
        category = ToolCategory.SECURITY,
        icon = Icons.Rounded.Key,
        accent = AccentRole.SECONDARY
    )
}
