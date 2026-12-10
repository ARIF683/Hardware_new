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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.example.util.KhataBillPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Processes a raw bill photo strictly WITHOUT any edge-cropping or aspect-ratio truncation:
 * only applies EXIF rotation so sideways captures display upright and keeps high detail (up to 2048px)
 * in the exact original framing.
 */
internal suspend fun compressAndUploadRawBillPhoto(
    context: Context,
    uri: Uri,
    onUploadPhoto: suspend (ByteArray) -> Result<String>
): KhataPhotoSaveResult {
    val bytes = withContext(Dispatchers.IO) {
        val oriented = GeminiBillScanner.loadOrientedBitmap(context, uri, 2048) ?: return@withContext null
        val opaque = Bitmap.createBitmap(oriented.width, oriented.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(opaque)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(oriented, 0f, 0f, null)
        if (!oriented.isRecycled) oriented.recycle()
        val out = ByteArrayOutputStream()
        opaque.compress(Bitmap.CompressFormat.JPEG, 90, out)
        if (!opaque.isRecycled) opaque.recycle()
        out.toByteArray()
    }
    if (bytes == null || bytes.isEmpty()) {
        return KhataPhotoSaveResult(error = "Could not read selected bill photo.")
    }

    val uploadRes = runCatching { onUploadPhoto(bytes) }.getOrElse { Result.failure(it) }
    val remoteUrl = uploadRes.getOrNull()?.trim().orEmpty()
    if (uploadRes.isSuccess && remoteUrl.isNotBlank()) {
        return KhataPhotoSaveResult(url = remoteUrl, savedLocallyOnly = false)
    }

    // Offline fallback: store full uncropped raw bill JPEG inside app private storage
    val localUri = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "khata_raw_bills").apply { mkdirs() }
            val file = File(dir, "raw_bill_${UUID.randomUUID()}.jpg")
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
        KhataPhotoSaveResult(error = uploadRes.exceptionOrNull()?.message ?: "Raw bill upload failed.")
    }
}

data class KhataDisplayBillPhoto(
    val id: String,
    val url: String,
    val title: String,
    val subtitle: String,
    val isStandalone: Boolean
)

/**
 * Uncropped raw bill preview + picker card used in Add/Edit Khata transaction dialogs.
 * Always displays the entire uploaded bill via [ContentScale.Fit] without cropping.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RawBillPhotoPickerCard(
    billPhotoUrl: String,
    onBillPhotoChanged: (String) -> Unit,
    onUploadPhoto: suspend (ByteArray) -> Result<String>,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    emptyTitle: String = "Raw Bill Photo (Optional)",
    attachedTitle: String = "Raw Bill Photo Attached",
    previewDialogTitle: String = "Raw Bill Photo",
    testTagPrefix: String = "khata"
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = LocalExtendedColors.current
    var isProcessing by remember { mutableStateOf(false) }
    var showFullPreview by remember { mutableStateOf(false) }
    val pendingCameraUri = remember { mutableStateOf<Uri?>(null) }

    fun handlePickedUri(uri: Uri) {
        scope.launch {
            isProcessing = true
            try {
                val res = compressAndUploadRawBillPhoto(context, uri, onUploadPhoto)
                if (!res.url.isNullOrBlank()) {
                    onBillPhotoChanged(res.url)
                    if (res.savedLocallyOnly) {
                        onMessage("Bill photo saved on device (will sync when online)")
                    } else {
                        onMessage("Bill photo uploaded ✓")
                    }
                } else {
                    onMessage(res.error ?: "Could not process selected bill photo")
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

    fun launchRawCamera() {
        try {
            val dir = File(context.cacheDir, "scans").apply { mkdirs() }
            val file = File.createTempFile("khata_raw_bill_${System.currentTimeMillis()}", ".jpg", dir)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            pendingCameraUri.value = uri
            cameraLauncher.launch(uri)
        } catch (t: Throwable) {
            onMessage("Camera unavailable: ${t.message ?: "unable to launch"}")
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchRawCamera()
        else onMessage("Camera permission is needed to capture a raw bill photo.")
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
            launchRawCamera()
        } else {
            try {
                cameraPermLauncher.launch(Manifest.permission.CAMERA)
            } catch (t: Throwable) {
                onMessage("Camera permission error: ${t.message}")
            }
        }
    }

    if (showFullPreview && billPhotoUrl.isNotBlank()) {
        FullRawBillPhotoDialog(
            photoUrl = billPhotoUrl,
            title = previewDialogTitle,
            subtitle = "Uncropped original view",
            onDismiss = { showFullPreview = false }
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (billPhotoUrl.isNotBlank()) attachedTitle else emptyTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isProcessing) "Uploading bill photo..." else "Uploaded as-is without cropping",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isProcessing) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }

            if (billPhotoUrl.isNotBlank()) {
                val model = ImageModelHelper.rememberImageModel(billPhotoUrl)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 220.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showFullPreview = true }
                        .testTag("${testTagPrefix}_entry_bill_photo_preview")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                        AsyncImage(
                            model = model,
                            contentDescription = "Raw bill photo uncropped preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 220.dp)
                                .padding(4.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color.Black.copy(alpha = 0.58f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    Icons.Default.ZoomIn,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Tap to zoom", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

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
                        .testTag("${testTagPrefix}_bill_photo_gallery_button")
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(if (billPhotoUrl.isBlank()) "Gallery" else "Replace", fontSize = 11.5.sp, maxLines = 1)
                }

                OutlinedButton(
                    onClick = { openCamera() },
                    enabled = !isProcessing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .testTag("${testTagPrefix}_bill_photo_camera_button")
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Camera", fontSize = 11.5.sp, maxLines = 1)
                }

                if (billPhotoUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onBillPhotoChanged("") },
                        enabled = !isProcessing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        border = BorderStroke(1.dp, ext.danger.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .testTag("${testTagPrefix}_bill_photo_remove_button")
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Remove Raw Bill Photo",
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

/**
 * Full-screen / large zoomable viewer strictly using [ContentScale.Fit] so the raw bill
 * is displayed 100% intact as uploaded without any cropping.
 */
@Composable
fun FullRawBillPhotoDialog(
    photoUrl: String,
    title: String,
    subtitle: String = "",
    onDismiss: () -> Unit
) {
    val model = ImageModelHelper.rememberImageModel(photoUrl.takeIf { it.isNotBlank() })
    var scale by remember(photoUrl) { mutableFloatStateOf(1f) }
    var offset by remember(photoUrl) { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF101318),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .heightIn(min = 420.dp, max = 760.dp)
                .testTag("khata_full_raw_bill_dialog")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title.ifBlank { "Raw Bill Photo" },
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (scale > 1.05f) {
                        TextButton(
                            onClick = {
                                scale = 1f
                                offset = Offset.Zero
                            }
                        ) {
                            Text("Reset (${(scale * 100).toInt()}%)", color = Color(0xFF90CAF9), fontSize = 12.sp)
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("khata_full_raw_bill_close")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close Bill Photo", tint = Color.White)
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black)
                        .pointerInput(photoUrl) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                    }
                                }
                            )
                        }
                        .pointerInput(photoUrl) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                scale = nextScale
                                offset = if (nextScale <= 1.01f) {
                                    Offset.Zero
                                } else {
                                    offset + pan
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (model != null) {
                        AsyncImage(
                            model = model,
                            contentDescription = "Full uncropped raw bill photo",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp)
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y
                                )
                                .testTag("khata_full_raw_bill_image")
                        )
                    } else {
                        Text("Could not display photo", color = Color.White.copy(alpha = 0.7f))
                    }
                }

                Text(
                    text = "Showing full uncropped bill · Double-tap or pinch to zoom",
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/**
 * Customer-level dialog showing all uploaded raw bill photos (both standalone customer bills
 * and bill photos attached to Khata entries) and allowing direct upload without cropping.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomerRawBillsDialog(
    partyName: String,
    standaloneBills: List<KhataBillPhoto>,
    entryBills: List<KhataDisplayBillPhoto>,
    onAddStandaloneBill: (url: String, note: String) -> Unit,
    onDeleteStandaloneBill: (billId: String) -> Unit,
    onUploadPhoto: suspend (ByteArray) -> Result<String>,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = LocalExtendedColors.current
    var noteInput by remember { mutableStateOf("") }
    var isUploading by remember { mutableStateOf(false) }
    var selectedBillForFullView by remember { mutableStateOf<KhataDisplayBillPhoto?>(null) }
    val pendingCameraUri = remember { mutableStateOf<Uri?>(null) }

    val allDisplayBills = remember(standaloneBills, entryBills) {
        val standalone = standaloneBills.reversed().map { bp ->
            KhataDisplayBillPhoto(
                id = bp.id,
                url = bp.url,
                title = bp.note.ifBlank { "Raw Customer Bill" },
                subtitle = bp.uploadedAt.ifBlank { "Standalone Bill" },
                isStandalone = true
            )
        }
        standalone + entryBills
    }

    fun handlePickedUri(uri: Uri) {
        scope.launch {
            isUploading = true
            try {
                val res = compressAndUploadRawBillPhoto(context, uri, onUploadPhoto)
                if (!res.url.isNullOrBlank()) {
                    onAddStandaloneBill(res.url, noteInput.trim())
                    noteInput = ""
                    if (res.savedLocallyOnly) {
                        onMessage("Raw bill saved on device (will sync when online)")
                    } else {
                        onMessage("Raw bill photo added to $partyName ✓")
                    }
                } else {
                    onMessage(res.error ?: "Failed to process bill photo")
                }
            } finally {
                isUploading = false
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
        if (success && uri != null) handlePickedUri(uri)
    }

    fun launchRawCamera() {
        try {
            val dir = File(context.cacheDir, "scans").apply { mkdirs() }
            val file = File.createTempFile("khata_cust_raw_bill_${System.currentTimeMillis()}", ".jpg", dir)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            pendingCameraUri.value = uri
            cameraLauncher.launch(uri)
        } catch (t: Throwable) {
            onMessage("Camera unavailable: ${t.message ?: "unable to launch"}")
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchRawCamera()
        else onMessage("Camera permission is needed to take a bill photo.")
    }

    selectedBillForFullView?.let { target ->
        FullRawBillPhotoDialog(
            photoUrl = target.url,
            title = target.title,
            subtitle = target.subtitle,
            onDismiss = { selectedBillForFullView = null }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 520.dp)
                .heightIn(max = 720.dp)
                .testTag("khata_raw_bills_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Raw Bill Photos",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                        Text(
                            text = "$partyName · ${allDisplayBills.size} uncropped ${if (allDisplayBills.size == 1) "photo" else "photos"}",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("khata_raw_bills_close")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close Raw Bills")
                    }
                }

                // Upload Box
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = noteInput,
                            onValueChange = { noteInput = it },
                            label = { Text("Bill Note / No. (Optional)") },
                            placeholder = { Text("e.g. Parchi #14 or Cement Slip") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    try {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    } catch (_: ActivityNotFoundException) {
                                        try {
                                            legacyContentLauncher.launch("image/*")
                                        } catch (_: Throwable) {
                                            onMessage("No photo picker available")
                                        }
                                    }
                                },
                                enabled = !isUploading,
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .testTag("khata_customer_raw_bill_gallery_button")
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Upload from Gallery", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                        launchRawCamera()
                                    } else {
                                        cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                enabled = !isUploading,
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .testTag("khata_customer_raw_bill_camera_button")
                            ) {
                                Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Camera", fontSize = 12.sp)
                            }
                            if (isUploading) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .align(Alignment.CenterVertically),
                                    strokeWidth = 2.5.dp
                                )
                            }
                        }
                    }
                }

                if (allDisplayBills.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No raw bill photos uploaded yet.\nPhotos appear here in full uncropped view.",
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(allDisplayBills, key = { "${it.isStandalone}_${it.id}_${it.url}" }) { item ->
                            val model = ImageModelHelper.rememberImageModel(item.url)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { selectedBillForFullView = item }
                                    .testTag("khata_raw_bill_item_${item.id}")
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.title,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = item.subtitle,
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (item.isStandalone) {
                                            IconButton(
                                                onClick = { onDeleteStandaloneBill(item.id) },
                                                modifier = Modifier.testTag("khata_delete_raw_bill_${item.id}")
                                            ) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = "Delete Raw Bill Photo",
                                                    tint = ext.danger,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 140.dp, max = 260.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AsyncImage(
                                            model = model,
                                            contentDescription = "${item.title} uncropped bill",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 140.dp, max = 260.dp)
                                                .padding(4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
