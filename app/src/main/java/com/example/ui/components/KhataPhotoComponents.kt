package com.example.ui.components

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.ui.theme.LocalExtendedColors
import com.example.util.GeminiBillScanner
import com.example.util.ImageModelHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

internal data class KhataPhotoSaveResult(
    val url: String? = null,
    val savedLocallyOnly: Boolean = false,
    val warning: String? = null,
    val error: String? = null
)

internal suspend fun compressAndUploadKhataPhoto(
    context: Context,
    uri: Uri,
    onUploadPhoto: suspend (ByteArray) -> Result<String>
): KhataPhotoSaveResult {
    val bytes = withContext(Dispatchers.IO) {
        val oriented = GeminiBillScanner.loadOrientedBitmap(context, uri, 640) ?: return@withContext null
        val opaque = Bitmap.createBitmap(oriented.width, oriented.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(opaque)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(oriented, 0f, 0f, null)
        if (!oriented.isRecycled) oriented.recycle()
        val out = ByteArrayOutputStream()
        opaque.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (!opaque.isRecycled) opaque.recycle()
        out.toByteArray()
    }
    if (bytes == null || bytes.isEmpty()) {
        return KhataPhotoSaveResult(error = "Could not read selected photo.")
    }

    val uploadRes = runCatching { onUploadPhoto(bytes) }.getOrElse { Result.failure(it) }
    val remoteUrl = uploadRes.getOrNull()?.trim().orEmpty()
    if (uploadRes.isSuccess && remoteUrl.isNotBlank()) {
        return KhataPhotoSaveResult(url = remoteUrl, savedLocallyOnly = false)
    }

    // Offline / non-configured upload fallback: persist compressed portrait in app private files
    val localUri = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "khata_photos").apply { mkdirs() }
            val file = File(dir, "party_${UUID.randomUUID()}.jpg")
            file.writeBytes(bytes)
            Uri.fromFile(file).toString()
        }.getOrNull()
    }
    return if (!localUri.isNullOrBlank()) {
        KhataPhotoSaveResult(
            url = localUri,
            savedLocallyOnly = true,
            warning = uploadRes.exceptionOrNull()?.message
        )
    } else {
        KhataPhotoSaveResult(error = uploadRes.exceptionOrNull()?.message ?: "Photo upload failed.")
    }
}

@Composable
fun KhataPartyAvatar(
    name: String,
    photoUrl: String,
    accentColor: Color,
    size: Dp = 42.dp,
    showEmptyCameraBadge: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val imageModel = ImageModelHelper.rememberImageModel(photoUrl.takeIf { it.isNotBlank() })
    var imageLoadFailed by remember(photoUrl) { mutableStateOf(false) }
    val initial = name.trim().take(1).uppercase().ifBlank { "?" }
    val fontSize = (size.value * 0.38f).coerceIn(13f, 44f).sp

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.16f))
                .border(
                    width = if (imageModel != null && !imageLoadFailed) 1.5.dp else 1.dp,
                    color = accentColor.copy(alpha = if (imageModel != null && !imageLoadFailed) 0.55f else 0.28f),
                    shape = CircleShape
                )
                .then(
                    if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
                )
        ) {
            Text(
                text = initial,
                fontWeight = FontWeight.ExtraBold,
                color = accentColor,
                fontSize = fontSize
            )
            if (imageModel != null && !imageLoadFailed) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = "${name.ifBlank { "Customer" }} photo",
                    contentScale = ContentScale.Crop,
                    onError = { imageLoadFailed = true },
                    onSuccess = { imageLoadFailed = false },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (showEmptyCameraBadge && (imageModel == null || imageLoadFailed)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(20.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.AddAPhoto,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KhataAccountPhotoPickerCard(
    partyName: String,
    partyType: String,
    photoUrl: String,
    onPhotoChanged: (String) -> Unit,
    onUploadPhoto: suspend (ByteArray) -> Result<String>,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = LocalExtendedColors.current
    var isProcessing by remember { mutableStateOf(false) }
    val pendingCameraUri = remember { mutableStateOf<Uri?>(null) }

    val partyLabel = when {
        partyType.equals("SUPPLIER", ignoreCase = true) -> "Supplier"
        partyType.equals("CONTRACTOR", ignoreCase = true) -> "Contractor"
        else -> "Customer"
    }

    fun handlePickedUri(uri: Uri) {
        scope.launch {
            isProcessing = true
            try {
                val res = compressAndUploadKhataPhoto(context, uri, onUploadPhoto)
                if (!res.url.isNullOrBlank()) {
                    onPhotoChanged(res.url)
                    if (res.savedLocallyOnly) {
                        onMessage("Saved photo on device (will cloud-sync when online)")
                    } else {
                        onMessage("$partyLabel photo attached")
                    }
                } else {
                    onMessage(res.error ?: "Could not process selected photo")
                }
            } finally {
                isProcessing = false
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) handlePickedUri(uri)
    }

    val legacyContentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) handlePickedUri(uri)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri.value
        if (success && uri != null) {
            handlePickedUri(uri)
        }
    }

    fun launchCameraCapture() {
        try {
            val dir = File(context.cacheDir, "scans").apply { mkdirs() }
            val file = File.createTempFile("khata_party_${System.currentTimeMillis()}", ".jpg", dir)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            pendingCameraUri.value = uri
            cameraLauncher.launch(uri)
        } catch (t: Throwable) {
            onMessage("Camera unavailable: ${t.message ?: "unable to launch"}")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            onMessage("Camera permission is needed to take a $partyLabel photo.")
        }
    }

    fun openGallery() {
        try {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (_: ActivityNotFoundException) {
            try {
                legacyContentLauncher.launch("image/*")
            } catch (_: Throwable) {
                onMessage("No photo picker available on this device")
            }
        }
    }

    fun openCamera() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCameraCapture()
        } else {
            try {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } catch (t: Throwable) {
                onMessage("Camera permission error: ${t.message}")
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                KhataPartyAvatar(
                    name = partyName,
                    photoUrl = photoUrl,
                    accentColor = MaterialTheme.colorScheme.primary,
                    size = 64.dp,
                    showEmptyCameraBadge = photoUrl.isBlank(),
                    onClick = if (!isProcessing) ({ openGallery() }) else null
                )
                if (isProcessing) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
                        modifier = Modifier.size(64.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        }
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (photoUrl.isNotBlank()) "$partyLabel Photo Added" else "$partyLabel Photo (Optional)",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        isProcessing -> "Uploading photo..."
                        photoUrl.isNotBlank() -> "Visible in Khata list & party ledger"
                        else -> "Add a portrait from gallery or camera"
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { openGallery() },
                        enabled = !isProcessing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .testTag("khata_photo_gallery_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(if (photoUrl.isBlank()) "Gallery" else "Change", fontSize = 11.5.sp, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = { openCamera() },
                        enabled = !isProcessing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .testTag("khata_photo_camera_button")
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Camera", fontSize = 11.5.sp, maxLines = 1)
                    }

                    if (photoUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onPhotoChanged("") },
                            enabled = !isProcessing,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            border = BorderStroke(1.dp, ext.danger.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("khata_photo_remove_button")
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Remove Photo",
                                tint = ext.danger,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Remove", fontSize = 11.5.sp, color = ext.danger, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun KhataPhotoViewerDialog(
    partyName: String,
    partyType: String,
    phone: String,
    photoUrl: String,
    onPhotoUpdated: (String) -> Unit,
    onUploadPhoto: suspend (ByteArray) -> Result<String>,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 440.dp)
                .testTag("khata_photo_viewer_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = partyName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = listOfNotNull(
                                partyType.takeIf { it.isNotBlank() },
                                phone.takeIf { it.isNotBlank() }
                            ).joinToString(" · "),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("khata_photo_viewer_close")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close Photo Preview")
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                val imageModel = ImageModelHelper.rememberImageModel(photoUrl.takeIf { it.isNotBlank() })
                if (imageModel != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                    ) {
                        AsyncImage(
                            model = imageModel,
                            contentDescription = "$partyName photo preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    KhataPartyAvatar(
                        name = partyName,
                        photoUrl = "",
                        accentColor = MaterialTheme.colorScheme.primary,
                        size = 112.dp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "No customer photo added yet",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                KhataAccountPhotoPickerCard(
                    partyName = partyName,
                    partyType = partyType,
                    photoUrl = photoUrl,
                    onPhotoChanged = onPhotoUpdated,
                    onUploadPhoto = onUploadPhoto,
                    onMessage = onMessage
                )
            }
        }
    }
}
