package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import androidx.compose.runtime.LaunchedEffect
import com.example.data.model.Item
import com.example.ui.StockViewModel
import com.example.ui.components.ValuePickerDialog
import com.example.ui.theme.DangerRed
import com.example.ui.theme.SuccessGreen
import com.example.util.GeminiBillScanner
import com.example.util.ImageModelHelper
import com.example.util.SmartScanHelper
import com.example.util.SmartScanHelper.findActivity
import com.example.util.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

@Composable
fun ItemFormDialog(
    itemToEdit: Item?,
    viewModel: StockViewModel,
    startWithSmartScan: Boolean = false,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val allItems by viewModel.allItems.collectAsState()
    val isEdit = itemToEdit != null

    var name by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.name ?: "") }
    var code by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.code ?: "") }
    var barcode by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.barcode ?: "") }
    var type by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.type ?: "") }
    var brand by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.brand ?: "") }
    var size by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.size ?: "") }
    var unit by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.unit ?: "pcs") }
    var mrp by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.mrp?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var cost by remember(itemToEdit?.id) { mutableStateOf(if (isEdit) (itemToEdit?.cost?.takeIf { it > 0 }?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") else "") }
    var price by remember(itemToEdit?.id) { mutableStateOf(if (isEdit) (itemToEdit?.price?.takeIf { it > 0 }?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") else "") }
    var openingQty by remember(itemToEdit?.id) {
        mutableStateOf(
            if (isEdit) {
                itemToEdit?.qty?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: ""
            } else ""
        )
    }
    var lowStock by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.low?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "0") }
    var aliases by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.aliases ?: "") }
    var secondaryUnit by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.secondaryUnit ?: "") }
    var conversionFactor by remember(itemToEdit?.id) { mutableStateOf(if ((itemToEdit?.conversionFactor ?: 1.0) > 1.0) itemToEdit?.conversionFactor?.toInt()?.toString() ?: "" else "") }
    var secondaryPrice by remember(itemToEdit?.id) { mutableStateOf(if ((itemToEdit?.secondaryPrice ?: 0.0) > 0.0) (itemToEdit?.secondaryPrice?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") else "") }
    var shelfLocation by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.shelfLocation ?: "") }
    var nfcTagId by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.nfcTagId ?: "") }
    var imageUrl by remember(itemToEdit?.id) { mutableStateOf(itemToEdit?.imageUrl) }
    var isUploadingImage by remember(itemToEdit?.id) { mutableStateOf(false) }

    var isScanningHardware by remember(itemToEdit?.id) { mutableStateOf(false) }
    var scannedSummaryNote by remember(itemToEdit?.id) { mutableStateOf<String?>(null) }
    var scannedErrorNote by remember(itemToEdit?.id) { mutableStateOf<String?>(null) }
    var lastScannedPhotoUri by remember(itemToEdit?.id) { mutableStateOf<Uri?>(null) }
    val hardwareCameraUri = remember { mutableStateOf<Uri?>(null) }
    var autoScanTriggered by remember(itemToEdit?.id, startWithSmartScan) { mutableStateOf(false) }

    fun formatCleanNum(value: Double): String =
        if (value <= 0.0) ""
        else if (value % 1.0 == 0.0) value.toLong().toString()
        else java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

    fun processScannedHardwareUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        lastScannedPhotoUri = uris.firstOrNull()
        scope.launch {
            isScanningHardware = true
            scannedErrorNote = null
            scannedSummaryNote = null
            try {
                val bitmaps = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri -> GeminiBillScanner.loadOrientedBitmap(context, uri) }
                }
                if (bitmaps.isEmpty()) {
                    scannedErrorNote = "Could not load scanned hardware image."
                    return@launch
                }
                val parsed = GeminiBillScanner.parseHardwareDetails(
                    bitmaps = bitmaps,
                    inventoryItems = allItems,
                    context = context
                )
                if (parsed.name.isNotBlank()) name = parsed.name
                if (parsed.code.isNotBlank()) code = parsed.code
                if (parsed.barcode.isNotBlank()) barcode = parsed.barcode
                if (parsed.type.isNotBlank()) type = parsed.type
                if (parsed.brand.isNotBlank()) brand = parsed.brand
                if (parsed.size.isNotBlank()) size = parsed.size
                if (parsed.unit.isNotBlank()) unit = parsed.unit
                if (parsed.mrp > 0.0) mrp = formatCleanNum(parsed.mrp)
                if (parsed.cost > 0.0) cost = formatCleanNum(parsed.cost)
                if (parsed.price > 0.0) price = formatCleanNum(parsed.price)
                if (parsed.secondaryUnit.isNotBlank()) secondaryUnit = parsed.secondaryUnit
                if (parsed.conversionFactor > 1.0) conversionFactor = formatCleanNum(parsed.conversionFactor)
                if (parsed.aliases.isNotBlank()) aliases = parsed.aliases

                scannedSummaryNote = parsed.notes.ifBlank {
                    "Hardware details captured${if (parsed.brand.isNotBlank()) " (${parsed.brand})" else ""} — review fields & tap Save."
                }
                haptics.confirm()
                viewModel.showToast("✨ Hardware details captured!")
            } catch (e: Exception) {
                scannedErrorNote = e.message ?: "Failed to read hardware details."
                viewModel.showToast("Scan failed: ${e.message}")
            } finally {
                isScanningHardware = false
            }
        }
    }

    val hardwareDocScannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val uris = SmartScanHelper.extractScannedUrisSafely(result.data)
            processScannedHardwareUris(uris)
        }
    }

    val hardwareCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = hardwareCameraUri.value
        if (success && uri != null) {
            processScannedHardwareUris(listOf(uri))
        }
    }

    fun launchHardwareCameraFallback() {
        try {
            val scansDir = File(context.cacheDir, "scans").apply { mkdirs() }
            val cacheFile = File.createTempFile("hw_scan_${System.currentTimeMillis()}", ".jpg", scansDir)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", cacheFile)
            hardwareCameraUri.value = uri
            hardwareCameraLauncher.launch(uri)
        } catch (t: Throwable) {
            viewModel.showToast("Camera error: ${t.message ?: "unable to launch camera"}")
        }
    }

    val hardwareCameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchHardwareCameraFallback()
        } else {
            viewModel.showToast("Camera permission is required to capture hardware details.")
        }
    }

    fun launchHardwareCameraWithPerm() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchHardwareCameraFallback()
        } else {
            try {
                hardwareCameraPermLauncher.launch(Manifest.permission.CAMERA)
            } catch (t: Throwable) {
                viewModel.showToast("Camera permission error: ${t.message}")
            }
        }
    }

    fun launchHardwareSmartScan() {
        val activity = context.findActivity()
        if (activity == null) {
            launchHardwareCameraWithPerm()
            return
        }
        SmartScanHelper.requestStartScanIntent(
            activity = activity,
            pageLimit = 2,
            onIntentSenderReady = { intentSender ->
                try {
                    hardwareDocScannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                } catch (_: Throwable) {
                    viewModel.showToast("Smart Scanner unavailable; opening Camera instead.")
                    launchHardwareCameraWithPerm()
                }
            },
            onFallbackRequired = { reason ->
                viewModel.showToast("$reason — opening Camera instead.")
                launchHardwareCameraWithPerm()
            }
        )
    }

    LaunchedEffect(startWithSmartScan) {
        if (startWithSmartScan && !autoScanTriggered) {
            autoScanTriggered = true
            launchHardwareSmartScan()
        }
    }

    // Android Photo Picker
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isUploadingImage = true
                try {
                    val bytes = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            // Compress image to reasonable resolution (max 1024x1024)
                            val originalBitmap = BitmapFactory.decodeStream(input)
                            if (originalBitmap != null) {
                                val maxDimension = 1024
                                val width = originalBitmap.width
                                val height = originalBitmap.height
                                val scale = if (width > maxDimension || height > maxDimension) {
                                    maxDimension.toFloat() / maxOf(width, height)
                                } else 1.0f

                                val scaledBitmap = if (scale < 1.0f) {
                                    Bitmap.createScaledBitmap(
                                        originalBitmap,
                                        (width * scale).toInt(),
                                        (height * scale).toInt(),
                                        true
                                    )
                                } else originalBitmap

                                // Always draw on clean white background canvas to guarantee zero black pixels or alpha artifacts
                                val whiteBg = Bitmap.createBitmap(scaledBitmap.width, scaledBitmap.height, Bitmap.Config.ARGB_8888)
                                val canvas = android.graphics.Canvas(whiteBg)
                                canvas.drawColor(android.graphics.Color.WHITE)
                                canvas.drawBitmap(scaledBitmap, 0f, 0f, null)

                                val outputStream = ByteArrayOutputStream()
                                whiteBg.compress(Bitmap.CompressFormat.JPEG, 85, outputStream)
                                outputStream.toByteArray()
                            } else null
                        }
                    }

                    if (bytes != null && bytes.isNotEmpty()) {
                        val result = viewModel.uploadItemImage(bytes)
                        if (result.isSuccess) {
                            imageUrl = result.getOrNull()
                            viewModel.showToast("Image uploaded successfully!")
                        } else {
                            viewModel.showToast("Upload failed: ${result.exceptionOrNull()?.message}")
                        }
                    } else {
                        viewModel.showToast("Could not read image file")
                    }
                } catch (e: Exception) {
                    viewModel.showToast("Error processing image: ${e.message}")
                } finally {
                    isUploadingImage = false
                }
            }
        }
    }

    // Extract existing values from DB
    val typeSuggestions = remember(allItems) {
        allItems.map { it.type.trim() }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
    }
    val brandSuggestions = remember(allItems) {
        allItems.map { it.brand.trim() }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
    }
    val sizeSuggestions = remember(allItems) {
        allItems.map { it.size.trim() }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
    }
    val unitSuggestions = remember(allItems) {
        val defaultUnits = listOf("pcs", "kg", "g", "L", "ml", "box", "pack", "bag", "m", "ft", "cm", "set", "pair", "dozen", "roll", "sheet")
        val existing = allItems.map { it.unit.trim() }.filter { it.isNotBlank() }
        val all = (defaultUnits + existing).distinct()
        all.map { u -> Pair(u, allItems.count { it.unit.trim().equals(u, ignoreCase = true) }) }.sortedByDescending { it.second }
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
                .widthIn(max = 540.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(vertical = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (isEdit) "Edit item" else "New item",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(10.dp))

                // ML Kit Smart Document Scanner for Hardware Labels, Boxes & Spec Tags
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.DocumentScanner,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Smart Scan Box / Label",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Auto-crop & fill name, brand, size, MRP & barcode",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Button(
                                onClick = { launchHardwareSmartScan() },
                                enabled = !isScanningHardware,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("item_form_smart_scan_button")
                            ) {
                                if (isScanningHardware) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text("Scan", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (isScanningHardware) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Reading hardware specs, MRP & packaging details...",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else if (!scannedSummaryNote.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = scannedSummaryNote ?: "",
                                    fontSize = 11.sp,
                                    color = SuccessGreen,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            val scanUri = lastScannedPhotoUri
                            if (scanUri != null && !isUploadingImage) {
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            isUploadingImage = true
                                            try {
                                                val bytes = withContext(Dispatchers.IO) {
                                                    val bmp = GeminiBillScanner.loadOrientedBitmap(context, scanUri, 1024)
                                                    if (bmp != null) {
                                                        val bos = ByteArrayOutputStream()
                                                        bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                                                        bos.toByteArray()
                                                    } else null
                                                }
                                                if (bytes != null && bytes.isNotEmpty()) {
                                                    val res = viewModel.uploadItemImage(bytes)
                                                    if (res.isSuccess) {
                                                        imageUrl = res.getOrNull()
                                                        viewModel.showToast("Scanned crop attached as item photo ✓")
                                                    } else {
                                                        viewModel.showToast("Upload failed: ${res.exceptionOrNull()?.message}")
                                                    }
                                                }
                                            } catch (e: Exception) {
                                                viewModel.showToast("Image attach error: ${e.message}")
                                            } finally {
                                                isUploadingImage = false
                                            }
                                        }
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 34.dp)
                                ) {
                                    Text("Use Scanned Crop as Item Photo", fontSize = 11.sp)
                                }
                            }
                        } else if (!scannedErrorNote.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = scannedErrorNote ?: "",
                                fontSize = 11.sp,
                                color = DangerRed
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Image Picker & Preview Card
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isUploadingImage) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                            } else if (!imageUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = ImageModelHelper.rememberImageModel(imageUrl),
                                    contentDescription = "Item Photo",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        Icons.Default.Image,
                                        contentDescription = "No photo",
                                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Text(
                                        text = "NO IMAGE",
                                        fontSize = 9.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (!imageUrl.isNullOrBlank()) "Product photo added" else "Product photo (Optional)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (isUploadingImage) "Uploading to Cloudinary..." else "Select image from gallery",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    enabled = !isUploadingImage,
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (imageUrl.isNullOrBlank()) "Add Photo" else "Change", fontSize = 12.sp)
                                }

                                if (!imageUrl.isNullOrBlank()) {
                                    OutlinedButton(
                                        onClick = { imageUrl = null },
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text("Remove", fontSize = 12.sp, color = DangerRed)
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Item name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("SKU") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = barcode,
                    onValueChange = { barcode = it },
                    label = { Text("Barcode") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Type Dropdown (ExposedDropdownMenuBox)
                ExposedDbDropdownField(
                    label = "Type",
                    value = type,
                    placeholder = "Select or enter type",
                    onValueChange = { type = it },
                    optionsWithCount = typeSuggestions
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Brand Dropdown (ExposedDropdownMenuBox)
                ExposedDbDropdownField(
                    label = "Brand",
                    value = brand,
                    placeholder = "Select or enter brand",
                    onValueChange = { brand = it },
                    optionsWithCount = brandSuggestions
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Size Dropdown (ExposedDropdownMenuBox)
                ExposedDbDropdownField(
                    label = "Size",
                    value = size,
                    placeholder = "Select or enter size",
                    onValueChange = { size = it },
                    optionsWithCount = sizeSuggestions
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Unit Dropdown (ExposedDropdownMenuBox)
                ExposedDbDropdownField(
                    label = "Unit",
                    value = unit,
                    placeholder = "Select or enter unit",
                    onValueChange = { unit = it },
                    optionsWithCount = unitSuggestions
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = mrp,
                    onValueChange = { mrp = it },
                    label = { Text("MRP (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = cost,
                    onValueChange = { cost = it },
                    label = { Text("Purchase Cost (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it },
                    label = { Text("Selling Price (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = openingQty,
                    onValueChange = { openingQty = it },
                    label = { Text(if (isEdit) "Stock quantity" else "Opening quantity") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = lowStock,
                    onValueChange = { lowStock = it },
                    label = { Text("Low-stock alert at (0 = off)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = aliases,
                    onValueChange = { aliases = it },
                    label = { Text("Aliases (separated by |)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(14.dp))

                // --- Multi-Unit & Packaging Converter Section ---
                Text(
                    text = "📦 MULTI-UNIT & PACKAGING (CARTON ➔ PIECES)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    OutlinedTextField(
                        value = secondaryUnit,
                        onValueChange = { secondaryUnit = it },
                        label = { Text("Bulk Packaging", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        placeholder = { Text("carton, box, roll", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                    )
                    OutlinedTextField(
                        value = conversionFactor,
                        onValueChange = { conversionFactor = it },
                        label = { Text("1 Unit = ? ${unit.ifBlank { "pcs" }}", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        placeholder = { Text("e.g. 24", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                    )
                }

                if (secondaryUnit.isNotBlank() && (conversionFactor.toDoubleOrNull() ?: 0.0) > 1.0) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = secondaryPrice,
                        onValueChange = { secondaryPrice = it },
                        label = { Text("Price per $secondaryUnit (₹)") },
                        placeholder = { Text("Wholesale price per $secondaryUnit") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val factorNum = conversionFactor.toDoubleOrNull() ?: 1.0
                        val secPriceNum = secondaryPrice.toDoubleOrNull() ?: 0.0
                        val calcPerPc = if (secPriceNum > 0.0 && factorNum > 0) secPriceNum / factorNum else 0.0
                        Text(
                            text = "💡 1 $secondaryUnit = ${factorNum.toInt()} ${unit.ifBlank { "pcs" }}" + (if (calcPerPc > 0.0) " (₹${"%.2f".format(calcPerPc)} / ${unit.ifBlank { "pc" }})" else ""),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(8.dp),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // --- Shelf Bin & NFC Tag Section ---
                Text(
                    text = "🏷️ SHELF BIN & NFC / RFID LOCATION",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    OutlinedTextField(
                        value = shelfLocation,
                        onValueChange = { shelfLocation = it },
                        label = { Text("Shelf / Bin", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        placeholder = { Text("Rack 2, Bin C", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                    )
                    OutlinedTextField(
                        value = nfcTagId,
                        onValueChange = { nfcTagId = it },
                        label = { Text("NFC Tag", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        placeholder = { Text("04:A2:9B", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    Button(
                        onClick = {
                            if (name.trim().isEmpty()) {
                                haptics.reject()
                                viewModel.showToast("Enter item name")
                                return@Button
                            }
                            haptics.confirm()
                            val parsedQty = openingQty.trim().toDoubleOrNull()
                            val finalQty = parsedQty ?: (if (isEdit) itemToEdit?.qty ?: 0.0 else 0.0)
                            val factor = conversionFactor.trim().toDoubleOrNull() ?: 1.0
                            val secPrice = secondaryPrice.trim().toDoubleOrNull() ?: 0.0

                            viewModel.saveItem(
                                id = itemToEdit?.id,
                                name = name.trim(),
                                code = code.trim(),
                                barcode = barcode.trim(),
                                type = type.trim(),
                                brand = brand.trim(),
                                size = size.trim(),
                                unit = unit.ifBlank { "pcs" },
                                mrp = mrp.replace("₹", "").replace(",", "").trim().toDoubleOrNull(),
                                cost = cost.replace("₹", "").replace(",", "").trim().toDoubleOrNull() ?: 0.0,
                                price = price.replace("₹", "").replace(",", "").trim().toDoubleOrNull() ?: 0.0,
                                low = lowStock.trim().toDoubleOrNull() ?: 0.0,
                                aliases = aliases.trim(),
                                openingQty = finalQty,
                                imageUrl = imageUrl,
                                nfcTagId = nfcTagId.trim().ifBlank { null },
                                shelfLocation = shelfLocation.trim().ifBlank { null },
                                secondaryUnit = secondaryUnit.trim().ifBlank { null },
                                conversionFactor = if (factor > 0) factor else 1.0,
                                secondaryPrice = secPrice
                            )
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Save")
                    }
                }
            }
        }
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExposedDbDropdownField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    optionsWithCount: List<Pair<String, Int>>,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    // Filter options as user types
    val filteredOptions = remember(optionsWithCount, value) {
        val q = value.trim().lowercase()
        if (q.isEmpty()) optionsWithCount
        else optionsWithCount.filter { it.first.lowercase().contains(q) }
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onValueChange(it)
                expanded = true
            },
            label = { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
            placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryEditable)
        )

        if (filteredOptions.isNotEmpty()) {
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.heightIn(max = 240.dp)
            ) {
                filteredOptions.forEach { (option, count) ->
                    DropdownMenuItem(
                        text = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = option,
                                    fontWeight = if (option.equals(value.trim(), ignoreCase = true)) FontWeight.Bold else FontWeight.Normal
                                )
                                if (count > 0) {
                                    Text(
                                        text = "$count in DB",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        onClick = {
                            onValueChange(option)
                            expanded = false
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                    )
                }
            }
        }
    }
}
