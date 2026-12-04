package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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
import com.example.data.model.Item
import com.example.data.repository.BillRowData
import com.example.ui.StockViewModel
import com.example.ui.components.CalculatorDialog
import com.example.ui.components.ValuePickerDialog
import com.example.ui.theme.DangerRed
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.SuccessGreen
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.FileProvider
import com.example.util.BillAliasManager
import com.example.util.GeminiBillScanner
import com.example.util.ParsedBillResult
import com.example.util.SmartScanHelper
import com.example.util.SmartScanHelper.findActivity
import com.example.util.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillScreen(viewModel: StockViewModel) {
    val haptics = rememberAppHaptics()
    val allItems by viewModel.allItems.collectAsState()

    var stage by remember { mutableStateOf("idle") } // "idle" or "review"
    var imageUri by remember { mutableStateOf<Uri?>(null) }
    var photoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val imageUris = remember { mutableStateListOf<Uri>() }
    var showFullImage by remember { mutableStateOf(false) }
    var fullImagePageIndex by remember { mutableStateOf(0) }
    var appendNextCapture by remember { mutableStateOf(false) }
    var chargesAppliedToCost by remember { mutableStateOf(false) }

    BackHandler(enabled = stage == "review" && !showFullImage) {
        stage = "idle"
    }

    var isScanning by remember { mutableStateOf(false) }
    var scanStatusMessage by remember { mutableStateOf("Analyzing bill with Gemini Vision...") }
    var scanError by remember { mutableStateOf<String?>(null) }
    var parsedBillSummary by remember { mutableStateOf<ParsedBillResult?>(null) }
    var showApiKeyDialog by remember { mutableStateOf(false) }
    var inputCustomKey by remember { mutableStateOf("") }

    var supplier by remember { mutableStateOf("") }
    var billNo by remember { mutableStateOf("") }
    var billDate by remember {
        mutableStateOf(SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date()))
    }

    val rows = remember {
        mutableStateListOf(
            BillRowData(
                id = "row_0",
                name = "",
                rate = 0.0,
                qty = 1.0,
                unit = "pcs",
                include = true
            )
        )
    }

    var showCalculator by remember { mutableStateOf(false) }
    var showSequentialScanDialog by remember { mutableStateOf(false) }
    var showAiTrainingDialog by remember { mutableStateOf(false) }
    var paidInCash by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Temporary URI for full-resolution camera capture
    val cameraTargetUri = remember { mutableStateOf<Uri?>(null) }

    // Helper to run Gemini Vision bill scan across one or multiple pages with EXIF orientation + self-verification
    fun startMultiPageScan(
        uris: List<Uri>,
        fallbackBitmap: Bitmap? = null,
        forceReverify: Boolean = false
    ) {
        scope.launch {
            isScanning = true
            scanError = null
            chargesAppliedToCost = false
            scanStatusMessage = if (forceReverify) {
                "Re-verifying math & smudged digits with Gemini AI..."
            } else {
                "Orienting ${max(uris.size, if (fallbackBitmap != null) 1 else 0)} page(s) for crystal-clear OCR..."
            }
            try {
                val inputBitmaps = withContext(Dispatchers.IO) {
                    val decoded = uris.mapNotNull { u ->
                        GeminiBillScanner.loadOrientedBitmap(context, u)
                    }
                    if (decoded.isNotEmpty()) decoded else listOfNotNull(fallbackBitmap)
                }

                if (inputBitmaps.isEmpty()) {
                    scanError = "Could not load high-resolution bill image."
                    isScanning = false
                    return@launch
                }

                scanStatusMessage = if (inputBitmaps.size > 1) {
                    "Reading ${inputBitmaps.size} bill pages, pack sizes & verifying totals..."
                } else {
                    "Deciphering handwriting, paint shades & verifying bill math..."
                }

                val result = GeminiBillScanner.parseBills(
                    bitmaps = inputBitmaps,
                    inventoryItems = allItems,
                    context = context,
                    forceReverify = forceReverify
                )
                parsedBillSummary = result

                if (result.supplierName.isNotBlank()) supplier = result.supplierName
                if (result.billNumber.isNotBlank()) billNo = result.billNumber
                if (result.date.isNotBlank()) billDate = result.date

                val extractedRows = GeminiBillScanner.toBillRows(result, allItems)
                if (extractedRows.isNotEmpty()) {
                    rows.clear()
                    rows.addAll(extractedRows)
                    stage = "review"
                    val passBadge = if (result.verificationPasses > 1) " (2-pass verified)" else ""
                    if (result.hasMathDiscrepancy) {
                        viewModel.showToast("⚠️ Extracted ${extractedRows.size} items$passBadge — check highlighted math")
                    } else {
                        viewModel.showToast("✨ AI extracted ${extractedRows.size} items$passBadge ✓")
                    }
                } else {
                    scanError = "No line items could be detected. Try Smart Scan crop or enter manually."
                }
            } catch (e: Exception) {
                scanError = e.message ?: "Failed to read bill with AI."
                viewModel.showToast("AI Scan failed: ${e.message}")
            } finally {
                isScanning = false
            }
        }
    }

    fun startBillScan(uri: Uri?, bitmap: Bitmap?, forceReverify: Boolean = false) {
        val uris = if (imageUris.isNotEmpty()) imageUris.toList() else listOfNotNull(uri)
        startMultiPageScan(uris, bitmap, forceReverify)
    }

    // ML Kit Document Scanner (auto edge detection, perspective crop, shadow/finger cleanup, multi-page)
    val documentScannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val scannedUris = SmartScanHelper.extractScannedUrisSafely(result.data)
            if (scannedUris.isNotEmpty()) {
                if (!appendNextCapture) {
                    imageUris.clear()
                }
                appendNextCapture = false
                imageUris.addAll(scannedUris)
                imageUri = imageUris.firstOrNull()
                photoBitmap = null
                startMultiPageScan(imageUris.toList())
            } else {
                appendNextCapture = false
            }
        } else {
            appendNextCapture = false
        }
    }

    // Pick one or multiple bill pages from gallery (zero-permission Photo Picker)
    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(6)
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            if (!appendNextCapture) {
                imageUris.clear()
            }
            appendNextCapture = false
            imageUris.addAll(uris)
            imageUri = imageUris.firstOrNull()
            photoBitmap = null
            startMultiPageScan(imageUris.toList())
        } else {
            appendNextCapture = false
        }
    }

    // Standard single-image fallback if a custom ROM/emulator lacks Photo Picker
    val fallbackGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            if (!appendNextCapture) {
                imageUris.clear()
            }
            appendNextCapture = false
            imageUris.add(uri)
            imageUri = imageUris.firstOrNull()
            photoBitmap = null
            startMultiPageScan(imageUris.toList())
        } else {
            appendNextCapture = false
        }
    }

    fun launchGalleryPicker(append: Boolean = false) {
        appendNextCapture = append
        try {
            galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (_: Throwable) {
            try {
                fallbackGalleryLauncher.launch("image/*")
            } catch (t: Throwable) {
                appendNextCapture = false
                viewModel.showToast("Gallery unavailable: ${t.message ?: "no image picker found"}")
            }
        }
    }

    // Full-resolution Camera Capture
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val captured = cameraTargetUri.value
        if (success && captured != null) {
            if (!appendNextCapture) {
                imageUris.clear()
            }
            appendNextCapture = false
            imageUris.add(captured)
            imageUri = imageUris.firstOrNull()
            photoBitmap = null
            startMultiPageScan(imageUris.toList())
        } else {
            appendNextCapture = false
        }
    }

    fun launchCameraHighRes(append: Boolean = false) {
        try {
            appendNextCapture = append
            val scansDir = File(context.cacheDir, "scans").apply { mkdirs() }
            val cacheFile = File.createTempFile("bill_scan_${System.currentTimeMillis()}", ".jpg", scansDir)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", cacheFile)
            cameraTargetUri.value = uri
            cameraLauncher.launch(uri)
        } catch (t: Throwable) {
            appendNextCapture = false
            viewModel.showToast("Camera error: ${t.message ?: "unable to launch camera"}")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            launchCameraHighRes(append = appendNextCapture)
        } else {
            appendNextCapture = false
            viewModel.showToast("Camera permission is required to capture bills.")
        }
    }

    fun launchCameraWithPermission(append: Boolean = false) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCameraHighRes(append = append)
        } else {
            appendNextCapture = append
            try {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } catch (t: Throwable) {
                appendNextCapture = false
                viewModel.showToast("Camera permission error: ${t.message}")
            }
        }
    }

    fun launchSmartDocumentScanner(append: Boolean = false) {
        val activity = context.findActivity()
        if (activity == null) {
            viewModel.showToast("Smart Scanner unavailable here; opening Camera instead.")
            launchCameraWithPermission(append = append)
            return
        }
        appendNextCapture = append
        SmartScanHelper.requestStartScanIntent(
            activity = activity,
            pageLimit = 6,
            onIntentSenderReady = { intentSender ->
                try {
                    documentScannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                } catch (_: Throwable) {
                    viewModel.showToast("Smart Scanner unavailable; opening high-res Camera instead.")
                    launchCameraWithPermission(append = append)
                }
            },
            onFallbackRequired = { reason ->
                viewModel.showToast("$reason — opening high-res Camera instead.")
                launchCameraWithPermission(append = append)
            }
        )
    }

    if (showApiKeyDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showApiKeyDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Gemini API Key", style = MaterialTheme.typography.titleMedium)
                }
            },
            text = {
                Column {
                    Text(
                        "Paste or update your Gemini API key from Google AI Studio. It is saved directly on your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = inputCustomKey,
                        onValueChange = { inputCustomKey = it },
                        label = { Text("API Key") },
                        placeholder = { Text("AQ... or AIzaSy...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (inputCustomKey.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val formatLabel = when {
                            inputCustomKey.startsWith("AQ.") -> "Format: Google Auth Key (AQ)"
                            inputCustomKey.startsWith("AIza") -> "Format: Standard Key (AIza)"
                            else -> "Custom Key"
                        }
                        Text(
                            text = formatLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        GeminiBillScanner.setSavedCustomApiKey(context, inputCustomKey.trim())
                        showApiKeyDialog = false
                        viewModel.showToast("API key saved!")
                        if (imageUri != null || photoBitmap != null) {
                            startBillScan(uri = imageUri, bitmap = photoBitmap)
                        }
                    }
                ) {
                    Text("Save & Scan")
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showApiKeyDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showCalculator) {
        CalculatorDialog(onDismiss = { showCalculator = false })
    }

    // Scanning Modal Dialog
    if (isScanning) {
        Dialog(onDismissRequest = {}) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(48.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 4.dp
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = "Reading Bill with Gemini AI",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = scanStatusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }

    if (showFullImage && (imageUris.isNotEmpty() || imageUri != null || photoBitmap != null)) {
        val viewerPages = if (imageUris.isNotEmpty()) imageUris.toList() else listOfNotNull(imageUri)
        val safePageIdx = fullImagePageIndex.coerceIn(0, max(0, viewerPages.size - 1))
        var zoomScale by remember(showFullImage, safePageIdx) { mutableStateOf(1f) }
        var panOffset by remember(showFullImage, safePageIdx) { mutableStateOf(Offset.Zero) }

        Dialog(
            onDismissRequest = { showFullImage = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Black),
                modifier = Modifier
                    .fillMaxWidth(0.96f)
                    .widthIn(max = 620.dp)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (viewerPages.size > 1) "Page ${safePageIdx + 1}/${viewerPages.size} (${String.format(Locale.US, "%.1fx", zoomScale)})" else "Pinch or Double-Tap to Zoom (${String.format(Locale.US, "%.1fx", zoomScale)})",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    zoomScale = (zoomScale - 0.5f).coerceAtLeast(1f)
                                    if (zoomScale <= 1f) panOffset = Offset.Zero
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Default.ZoomOut, contentDescription = "Zoom out", tint = Color.White)
                            }
                            IconButton(
                                onClick = {
                                    zoomScale = (zoomScale + 0.5f).coerceAtMost(5f)
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Default.ZoomIn, contentDescription = "Zoom in", tint = Color.White)
                            }
                            IconButton(
                                onClick = { showFullImage = false },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("close_full_image_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close viewer", tint = Color.White)
                            }
                        }
                    }

                    if (viewerPages.size > 1) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                        ) {
                            itemsIndexed(viewerPages) { idx, _ ->
                                FilterChip(
                                    selected = idx == safePageIdx,
                                    onClick = { fullImagePageIndex = idx },
                                    label = { Text("Page ${idx + 1}", fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 340.dp, max = 500.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black)
                            .pointerInput(safePageIdx) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val newScale = (zoomScale * zoom).coerceIn(1f, 5f)
                                    zoomScale = newScale
                                    panOffset = if (newScale > 1f) {
                                        panOffset + pan
                                    } else {
                                        Offset.Zero
                                    }
                                }
                            }
                            .pointerInput(safePageIdx) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (zoomScale > 1.2f) {
                                            zoomScale = 1f
                                            panOffset = Offset.Zero
                                        } else {
                                            zoomScale = 2.5f
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val activePageUri = viewerPages.getOrNull(safePageIdx)
                        val currentFullBitmap = photoBitmap
                        val zoomModifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoomScale,
                                scaleY = zoomScale,
                                translationX = panOffset.x,
                                translationY = panOffset.y
                            )
                        if (activePageUri != null) {
                            AsyncImage(
                                model = activePageUri,
                                contentDescription = "Full bill page ${safePageIdx + 1}",
                                modifier = zoomModifier,
                                contentScale = ContentScale.Fit
                            )
                        } else if (currentFullBitmap != null) {
                            Image(
                                bitmap = currentFullBitmap.asImageBitmap(),
                                contentDescription = "Full bill",
                                modifier = zoomModifier,
                                contentScale = ContentScale.Fit
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Reset Zoom", color = Color.White)
                        }
                        Button(
                            onClick = { showFullImage = false },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Done")
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = {
                if (stage == "review") {
                    stage = "idle"
                } else {
                    viewModel.navigateBack()
                }
            }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }

            Text(
                text = if (stage == "review") "Review Scanned Items" else "Upload Bill & Update Stock",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 6.dp)
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    inputCustomKey = GeminiBillScanner.getSavedCustomApiKey(context)
                    showApiKeyDialog = true
                }) {
                    Icon(Icons.Default.Key, contentDescription = "Gemini API Key", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { showAiTrainingDialog = true }) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = "Train AI", tint = MaterialTheme.colorScheme.primary)
                }
                if (stage == "review") {
                    IconButton(onClick = { showCalculator = true }) {
                        Icon(Icons.Default.Calculate, contentDescription = "Calculator", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        if (stage == "idle") {
            // Idle Screen
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                // AI Vision Scanner Hero Card
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                        border = androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = CircleShape,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "AI Bill & Memo Scanner",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Reads handwritten cash memos, pack sizes (1x6, 500x8) & paint shades.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            // AI Training Quick Banner
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                    .clickable { showAiTrainingDialog = true }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Trained Shades: Phirozi, P.O. Red...",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "Train AI Vocabulary →",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Gemini API Key Quick Banner
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                    .clickable {
                                        inputCustomKey = GeminiBillScanner.getSavedCustomApiKey(context)
                                        showApiKeyDialog = true
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val currentKey = GeminiBillScanner.getSavedCustomApiKey(context)
                                    Text(
                                        text = if (currentKey.isNotBlank()) "Gemini API Key: Configured ✓" else "Gemini API Key: Tap to set / edit",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (currentKey.isNotBlank()) SuccessGreen else MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "Set Key 🔑",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            // Smart Document Scanner CTA (auto-crop, perspective fix, shadow cleanup, multi-page)
                            Button(
                                onClick = { launchSmartDocumentScanner(append = false) },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("smart_scan_bill_button")
                            ) {
                                Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Smart Scan (Auto Crop + Enhance)", fontWeight = FontWeight.Bold)
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Secondary Capture Buttons: Quick Camera & Multi-Page Gallery
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { launchCameraWithPermission(append = false) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Camera", fontWeight = FontWeight.Bold, maxLines = 1)
                                }

                                OutlinedButton(
                                    onClick = { launchGalleryPicker(append = false) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Gallery", fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }

                            // Error notice if previous scan failed
                            if (scanError != null) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = DangerRed.copy(alpha = 0.1f)),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, DangerRed.copy(alpha = 0.4f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Warning, contentDescription = null, tint = DangerRed, modifier = Modifier.size(20.dp))
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = scanError ?: "",
                                                fontSize = 12.sp,
                                                color = DangerRed,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    inputCustomKey = GeminiBillScanner.getSavedCustomApiKey(context)
                                                    showApiKeyDialog = true
                                                },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Change / Enter API Key", fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }

                            // Multi-page preview if chosen
                            val currentPreviewBitmap = photoBitmap
                            if (imageUris.isNotEmpty() || currentPreviewBitmap != null || imageUri != null) {
                                Spacer(modifier = Modifier.height(14.dp))
                                val previewPages = if (imageUris.isNotEmpty()) imageUris.toList() else listOfNotNull(imageUri)
                                if (previewPages.isNotEmpty()) {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        itemsIndexed(previewPages) { pageIdx, pageUri ->
                                            Box(
                                                modifier = Modifier
                                                    .width(if (previewPages.size == 1) 280.dp else 160.dp)
                                                    .height(180.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(Color.Black)
                                                    .clickable {
                                                        fullImagePageIndex = pageIdx
                                                        showFullImage = true
                                                    }
                                            ) {
                                                AsyncImage(
                                                    model = pageUri,
                                                    contentDescription = "Bill page ${pageIdx + 1}",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Fit
                                                )
                                                Surface(
                                                    color = Color.Black.copy(alpha = 0.65f),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .padding(6.dp)
                                                ) {
                                                    Text(
                                                        text = "Page ${pageIdx + 1}",
                                                        color = Color.White,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        if (pageIdx in imageUris.indices) {
                                                            imageUris.removeAt(pageIdx)
                                                            imageUri = imageUris.firstOrNull()
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .size(32.dp)
                                                ) {
                                                    Icon(Icons.Default.Close, contentDescription = "Remove page", tint = Color.White, modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        }
                                    }
                                } else if (currentPreviewBitmap != null) {
                                    Image(
                                        bitmap = currentPreviewBitmap.asImageBitmap(),
                                        contentDescription = "Bill photo",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(200.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.Black)
                                            .clickable { showFullImage = true },
                                        contentScale = ContentScale.Fit
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                // Add extra page chip row
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    AssistChip(
                                        onClick = { launchSmartDocumentScanner(append = true) },
                                        leadingIcon = { Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        label = { Text("Add Page (Scan)", fontSize = 11.sp) }
                                    )
                                    AssistChip(
                                        onClick = { launchCameraWithPermission(append = true) },
                                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        label = { Text("Add Page (Cam)", fontSize = 11.sp) }
                                    )
                                    AssistChip(
                                        onClick = { launchGalleryPicker(append = true) },
                                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        label = { Text("Add Page (Gallery)", fontSize = 11.sp) }
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = { startBillScan(imageUri, photoBitmap) },
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1.35f)
                                    ) {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (imageUris.size > 1) "Scan ${imageUris.size} Pages" else "Re-Scan AI",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { stage = "review" },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Manual →", fontSize = 12.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }

                                    IconButton(
                                        onClick = {
                                            imageUris.clear()
                                            imageUri = null
                                            photoBitmap = null
                                            scanError = null
                                        },
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear", tint = DangerRed)
                                    }
                                }
                            }
                        }
                    }
                }

                // Quick Sequential Scan Banner for Receiving Shipments
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), shape = CircleShape, modifier = Modifier.size(32.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("⚡", fontSize = 16.sp)
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Barcode / Sequential Scan",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Scan items sequentially with barcode scanner to populate the bill.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = { showSequentialScanDialog = true },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("⚡ Start Sequential Shipment Scan", fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { viewModel.openGstCalculator() },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                            ) {
                                Text("📊 GST & E-Way Bill Calculator", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Manual Entry without Photo
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "Manual Entry without Photo",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Skip uploading a photo and manually enter purchase rows.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(onClick = { stage = "review" }) {
                                Text("Enter items directly →")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedButton(
                        onClick = { viewModel.navigateBack() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.height(40.dp))
                }
            }
        } else {
            // Review Stage
            val includedRows = rows.filter { it.include }
            val billTotal = includedRows.sumOf { it.rate * it.qty }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                // Image preview strip (supports multi-page + pinch-zoom)
                if (imageUris.isNotEmpty() || photoBitmap != null || imageUri != null) {
                    val reviewPages = if (imageUris.isNotEmpty()) imageUris.toList() else listOfNotNull(imageUri)
                    item {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                        ) {
                            if (reviewPages.isNotEmpty()) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color.Black)
                                        .padding(4.dp)
                                ) {
                                    itemsIndexed(reviewPages) { pIdx, pUri ->
                                        Box(
                                            modifier = Modifier
                                                .width(if (reviewPages.size == 1) 340.dp else 180.dp)
                                                .height(120.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    fullImagePageIndex = pIdx
                                                    showFullImage = true
                                                }
                                        ) {
                                            AsyncImage(
                                                model = pUri,
                                                contentDescription = "Bill thumbnail ${pIdx + 1}",
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Fit
                                            )
                                            if (reviewPages.size > 1) {
                                                Surface(
                                                    color = Color.Black.copy(alpha = 0.65f),
                                                    shape = RoundedCornerShape(4.dp),
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .padding(4.dp)
                                                ) {
                                                    Text(
                                                        text = "P${pIdx + 1}",
                                                        color = Color.White,
                                                        fontSize = 10.sp,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                val reviewThumbBitmap = photoBitmap
                                if (reviewThumbBitmap != null) {
                                    Image(
                                        bitmap = reviewThumbBitmap.asImageBitmap(),
                                        contentDescription = "Bill thumbnail",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(120.dp)
                                            .background(Color.Black)
                                            .clickable { showFullImage = true },
                                        contentScale = ContentScale.Fit
                                    )
                                }
                            }
                            Text(
                                text = "🔍 Tap bill photo to pinch-zoom and inspect digits",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(4.dp)
                                    .align(Alignment.CenterHorizontally)
                            )
                        }
                    }
                }

                // Live Arithmetic Verification Banner + AI Re-Verify CTA
                parsedBillSummary?.let { summary ->
                    val liveLineMismatchCount = includedRows.count { r ->
                        r.reportedAmount > 0.0 && abs((r.rate * r.qty) - r.reportedAmount) > max(1.0, r.reportedAmount * 0.02)
                    }
                    val expectedSub = summary.itemsSubtotal
                    val liveSubtotalMismatch = expectedSub > 0.0 &&
                        abs(billTotal - expectedSub) > max(2.0, expectedSub * 0.02)
                    val showMathAlert = liveLineMismatchCount > 0 || liveSubtotalMismatch || summary.hasMathDiscrepancy

                    if (showMathAlert) {
                        item {
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = DangerRed.copy(alpha = 0.09f)),
                                border = androidx.compose.foundation.BorderStroke(1.dp, DangerRed.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .testTag("bill_math_warning_banner")
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Warning, contentDescription = null, tint = DangerRed, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Arithmetic Check (${if (summary.verificationPasses > 1) "2-pass AI check" else "Verify numbers"})",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            color = DangerRed
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    val liveAlertDetail = buildString {
                                        if (liveLineMismatchCount > 0) {
                                            append("$liveLineMismatchCount row(s) have Qty × Rate ≠ printed line total. ")
                                        }
                                        if (liveSubtotalMismatch) {
                                            append("Current items sum (${StockViewModel.formatRupees(billTotal)}) ≠ scanned subtotal (${StockViewModel.formatRupees(expectedSub)}).")
                                        } else if (summary.mathWarning.isNotBlank() && isBlank()) {
                                            append(summary.mathWarning)
                                        }
                                    }.ifBlank { "Please double-check highlighted item rates and quantities." }
                                    Text(
                                        text = liveAlertDetail,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (imageUris.isNotEmpty() || imageUri != null || photoBitmap != null) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedButton(
                                            onClick = { startBillScan(imageUri, photoBitmap, forceReverify = true) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .heightIn(min = 36.dp)
                                                .testTag("reverify_bill_ai_button")
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Re-Verify Digits with AI", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // AI Financial Calculation Breakdown (Subtotal, Discount, GST, Other Charges, Previous Dues)
                    val hasBreakdown = summary.previousBalance > 0.0 ||
                        summary.gstAmount > 0.0 ||
                        summary.discountAmount > 0.0 ||
                        summary.otherCharges != 0.0 ||
                        summary.roundOff != 0.0 ||
                        (summary.itemsSubtotal > 0 && abs(summary.itemsSubtotal - summary.totalAmount) > 1.0)

                    if (hasBreakdown) {
                        item {
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text("Bill Subtotal", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(StockViewModel.formatRupees(summary.itemsSubtotal), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        }
                                        if (summary.discountAmount > 0.0) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("- Discount", fontSize = 11.sp, color = LocalExtendedColors.current.positive)
                                                Text(StockViewModel.formatRupees(summary.discountAmount), fontWeight = FontWeight.Bold, fontSize = 12.sp, color = LocalExtendedColors.current.positive)
                                            }
                                        }
                                        if (summary.gstAmount > 0.0) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(if (summary.taxInclusive) "Incl. GST" else "+ GST", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Text(StockViewModel.formatRupees(summary.gstAmount), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        }
                                        if (summary.previousBalance > 0.0) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("+ Prev Due", fontSize = 11.sp, color = DangerRed)
                                                Text(StockViewModel.formatRupees(summary.previousBalance), fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DangerRed)
                                            }
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text("Memo Total", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                            Text(StockViewModel.formatRupees(summary.totalAmount), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }

                                    if (summary.otherCharges != 0.0 || summary.roundOff != 0.0) {
                                        Text(
                                            text = buildList {
                                                if (summary.otherCharges != 0.0) add("Freight/Other: ${StockViewModel.formatRupees(summary.otherCharges)}")
                                                if (summary.roundOff != 0.0) add("Round-off: ${String.format(Locale.US, "%+.2f", summary.roundOff)}")
                                            }.joinToString(" • "),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    val netChargesDelta = (if (!summary.taxInclusive) summary.gstAmount else 0.0) - summary.discountAmount + summary.otherCharges
                                    if (abs(netChargesDelta) > 1.0 && billTotal > 0.0 && !chargesAppliedToCost) {
                                        AssistChip(
                                            onClick = {
                                                val factor = (billTotal + netChargesDelta) / billTotal
                                                if (factor > 0.1 && factor < 3.0) {
                                                    for (i in rows.indices) {
                                                        val r = rows[i]
                                                        if (r.rate > 0) {
                                                            val adjRate = ((r.rate * factor) * 100.0).roundToInt() / 100.0
                                                            rows[i] = r.copy(rate = adjRate)
                                                        }
                                                    }
                                                    chargesAppliedToCost = true
                                                    viewModel.showToast("Distributed net GST/discount proportionally across unit costs ✓")
                                                }
                                            },
                                            label = { Text("Adjust Unit Costs for Net GST/Discount", fontSize = 11.sp) },
                                            leadingIcon = { Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Header Fields Card
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            OutlinedTextField(
                                value = supplier,
                                onValueChange = { supplier = it },
                                label = { Text("Supplier / Store Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                OutlinedTextField(
                                    value = billNo,
                                    onValueChange = { billNo = it },
                                    label = { Text("Bill / Memo No.", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                                )
                                OutlinedTextField(
                                    value = billDate,
                                    onValueChange = { billDate = it },
                                    label = { Text("Date", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    placeholder = { Text("dd/mm/yyyy", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                                )
                            }
                        }
                    }
                }

                // Quick Batch Selling Margin & Actions Bar
                item {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Auto-calculate Selling Price Margin:",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(10, 15, 20, 25).forEach { marginPct ->
                                    AssistChip(
                                        onClick = {
                                            for (i in rows.indices) {
                                                val r = rows[i]
                                                if (r.rate > 0) {
                                                    val markedUpPrice = kotlin.math.round(r.rate * (1 + marginPct / 100.0) * 10.0) / 10.0
                                                    rows[i] = r.copy(
                                                        sellingPrice = markedUpPrice,
                                                        updateSellingPrice = true
                                                    )
                                                }
                                            }
                                            viewModel.showToast("Applied +$marginPct% profit margin to all items")
                                        },
                                        label = { Text("+$marginPct%") },
                                        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                    )
                                }
                            }
                        }
                    }
                }

                // Row Items Header
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Items (${rows.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Toggle Stock",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable {
                                        val anyEnabled = rows.any { it.updateStock }
                                        for (i in rows.indices) {
                                            rows[i] = rows[i].copy(updateStock = !anyEnabled)
                                        }
                                    }
                                    .padding(4.dp)
                            )
                            Text(
                                text = "•",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Toggle Cost",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable {
                                        val anyEnabled = rows.any { it.updateCost }
                                        for (i in rows.indices) {
                                            rows[i] = rows[i].copy(updateCost = !anyEnabled)
                                        }
                                    }
                                    .padding(4.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                // Row Items
                itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                    val rowId = row.id
                    BillRowEditor(
                        index = index,
                        row = row,
                        allItems = allItems,
                        onUpdate = { updated ->
                            val curIdx = rows.indexOfFirst { it.id == rowId }
                            if (curIdx >= 0) rows[curIdx] = updated
                        },
                        onDelete = {
                            val curIdx = rows.indexOfFirst { it.id == rowId }
                            if (curIdx >= 0 && rows.size > 1) {
                                rows.removeAt(curIdx)
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // Summary & Actions
                item {
                    Spacer(modifier = Modifier.height(10.dp))
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Purchased Items Total",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${includedRows.size} items included",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = StockViewModel.formatRupees(billTotal),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Payment Mode Selection (Khata Due vs Paid in Cash)
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Payment Status & Expense Logging",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = !paidInCash,
                                    onClick = { paidInCash = false },
                                    label = { Text("Credit / Khata (Due)", fontSize = 11.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = paidInCash,
                                    onClick = { paidInCash = true },
                                    label = { Text("Paid in Cash (Expense)", fontSize = 11.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (paidInCash) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "⚡ Will automatically record an expense of ${StockViewModel.formatRupees(billTotal)} for date $billDate in Daily Cashflow.",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                rows.add(
                                    BillRowData(
                                        id = "row_${System.currentTimeMillis()}",
                                        name = "",
                                        rate = 0.0,
                                        qty = 1.0,
                                        unit = "pcs",
                                        include = true
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("+ Add row")
                        }

                        Button(
                            onClick = {
                                val namedRows = rows.filter { it.include && it.name.trim().isNotEmpty() }
                                if (namedRows.isEmpty()) {
                                    haptics.reject()
                                    viewModel.showToast("Add at least one named row")
                                    return@Button
                                }
                                // Auto-learn merchant corrections between original OCR rawParticulars and final item name
                                val learnedPairs = namedRows.mapNotNull { row ->
                                    val raw = row.rawParticulars.trim()
                                    val finalName = row.name.trim()
                                    if (raw.isNotBlank() && finalName.isNotBlank() && !raw.equals(finalName, ignoreCase = true)) {
                                        raw to finalName
                                    } else null
                                }
                                if (learnedPairs.isNotEmpty()) {
                                    BillAliasManager.autoLearnBatch(context, learnedPairs)
                                }
                                haptics.confirm()
                                viewModel.confirmBill(supplier, billNo, billDate, rows, paidInCash)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .weight(1.5f)
                                .testTag("confirm_sync_bill_button")
                        ) {
                            Text("Confirm & Sync (${includedRows.size})", fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(80.dp))
                }
            }
        }
    }


    if (showSequentialScanDialog) {
        SequentialScanBillDialog(
            allItems = allItems,
            onDismiss = { showSequentialScanDialog = false },
            onItemsScanned = { scannedRows ->
                if (scannedRows.isNotEmpty()) {
                    // Replace empty initial row if it's untouched
                    if (rows.size == 1 && rows[0].name.isBlank()) {
                        rows.clear()
                    }
                    rows.addAll(scannedRows)
                    stage = "review"
                    viewModel.showToast("Added ${scannedRows.size} shipment items to bill ✓")
                }
                showSequentialScanDialog = false
            }
        )
    }

    if (showAiTrainingDialog) {
        AiVocabularyTrainingDialog(
            context = context,
            onDismiss = { showAiTrainingDialog = false }
        )
    }
}

@Composable
fun SequentialScanBillDialog(
    allItems: List<Item>,
    onDismiss: () -> Unit,
    onItemsScanned: (List<BillRowData>) -> Unit
) {
    var scannedInput by remember { mutableStateOf("") }
    val scannedList = remember { mutableStateListOf<BillRowData>() }

    val barcodeSpeechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                scannedInput = spoken
            }
        }
    }

    fun processBarcode(code: String) {
        val clean = code.trim()
        if (clean.isEmpty()) return

        val matched = allItems.firstOrNull {
            it.barcode.equals(clean, ignoreCase = true) ||
            it.code.equals(clean, ignoreCase = true) ||
            it.name.equals(clean, ignoreCase = true) ||
            it.name.contains(clean, ignoreCase = true) ||
            it.aliases.split(",").any { a -> a.trim().equals(clean, ignoreCase = true) }
        }

        if (matched != null) {
            val existingIdx = scannedList.indexOfFirst { it.name.equals(matched.name, ignoreCase = true) }
            if (existingIdx >= 0) {
                val current = scannedList[existingIdx]
                scannedList[existingIdx] = current.copy(qty = current.qty + 1.0)
            } else {
                scannedList.add(
                    BillRowData(
                        id = "scan_${System.currentTimeMillis()}_${scannedList.size}",
                        name = matched.name,
                        matchedItem = matched,
                        rate = matched.cost,
                        qty = 1.0,
                        type = matched.type,
                        brand = matched.brand,
                        size = matched.size,
                        unit = matched.unit.ifBlank { "pcs" },
                        include = true
                    )
                )
            }
        } else {
            // New uncatalogued item
            val existingIdx = scannedList.indexOfFirst { it.name.equals(clean, ignoreCase = true) }
            if (existingIdx >= 0) {
                val current = scannedList[existingIdx]
                scannedList[existingIdx] = current.copy(qty = current.qty + 1.0)
            } else {
                scannedList.add(
                    BillRowData(
                        id = "scan_${System.currentTimeMillis()}_${scannedList.size}",
                        name = clean,
                        matchedItem = null,
                        rate = 0.0,
                        qty = 1.0,
                        unit = "pcs",
                        include = true
                    )
                )
            }
        }
        scannedInput = ""
    }

    val itemsWithBarcodes = remember(allItems) {
        allItems.filter { it.barcode.isNotBlank() || it.code.isNotBlank() }.take(15)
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
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(vertical = 10.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                            shape = CircleShape,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Quick Shipment Barcode Scan", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Enter, speak, or quick-tap item barcodes/SKUs sequentially as you unpack shipments.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Voice Scan Action Button
                OutlinedButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault())
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak barcode, SKU, or item name...")
                        }
                        try {
                            barcodeSpeechLauncher.launch(intent)
                        } catch (e: Exception) {
                            android.util.Log.w("BillScreen", "Speech recognition unavailable", e)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("🎤 Speak Barcode / Item Name", fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Quick Barcode Catalog Tap Bar
                if (itemsWithBarcodes.isNotEmpty()) {
                    Text(
                        "QUICK-TAP BARCODES (FROM INVENTORY)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(itemsWithBarcodes) { itm ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.clickable {
                                    val codeToProcess = if (itm.barcode.isNotBlank()) itm.barcode else itm.code
                                    processBarcode(codeToProcess)
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("⚡ ", fontSize = 10.sp)
                                    Column {
                                        Text(itm.name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(
                                            text = if (itm.barcode.isNotBlank()) "🏷️ ${itm.barcode}" else "SKU: ${itm.code}",
                                            fontSize = 9.sp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // Barcode / SKU Text Input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = scannedInput,
                        onValueChange = { scannedInput = it },
                        label = { Text("Barcode / SKU", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        placeholder = { Text("e.g. 890123456789", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        modifier = Modifier.weight(1f).widthIn(min = 0.dp),
                        singleLine = true
                    )

                    Button(
                        onClick = { processBarcode(scannedInput) },
                        enabled = scannedInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .height(56.dp)
                    ) {
                        Text("+ Add", maxLines = 1, softWrap = false)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Live Scanned Items List
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "SCANNED ITEMS (${scannedList.size})",
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Total Qty: ${scannedList.sumOf { it.qty }.toInt()}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                if (scannedList.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "No items scanned yet.\nScan barcodes with camera or quick-tap items to populate the bill.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(scannedList) { sIdx, sRow ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sRow.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text("Rate: ₹${sRow.rate} • Unit: ${sRow.unit}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "Qty: ${sRow.qty.toInt()}",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }

                                        IconButton(
                                            onClick = {
                                                if (sRow.qty > 1) {
                                                    scannedList[sIdx] = sRow.copy(qty = sRow.qty - 1)
                                                } else {
                                                    scannedList.removeAt(sIdx)
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "Remove", tint = DangerRed, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }

                    Button(
                        onClick = { onItemsScanned(scannedList.toList()) },
                        enabled = scannedList.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1.5f)
                    ) {
                        Text("✓ Apply (${scannedList.size})", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillRowEditor(
    index: Int,
    row: BillRowData,
    allItems: List<Item>,
    onUpdate: (BillRowData) -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val ext = LocalExtendedColors.current
    var showItemPicker by remember(row.id) { mutableStateOf(false) }
    var pickerField by remember(row.id) { mutableStateOf<String?>(null) } // "type", "brand", "size", "unit"

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val numeric = spoken.filter { it.isDigit() || it == '.' }.toDoubleOrNull()
                if (numeric != null) {
                    if (pickerField == "voice_rate") onUpdate(row.copy(rate = numeric))
                    else if (pickerField == "voice_qty") onUpdate(row.copy(qty = numeric))
                }
            }
        }
        pickerField = null
    }

    fun launchVoice(field: String) {
        pickerField = field
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        }
        speechLauncher.launch(intent)
    }

    val matched = row.matchedItem
    val rowCalcTotal = row.rate * row.qty
    val hasLineMathMismatch = if (row.reportedAmount > 0.0) {
        abs(rowCalcTotal - row.reportedAmount) > max(1.0, row.reportedAmount * 0.02)
    } else {
        row.mathMismatch
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = androidx.compose.foundation.BorderStroke(
            width = if (hasLineMathMismatch) 1.5.dp else 1.dp,
            color = when {
                hasLineMathMismatch -> DangerRed
                matched == null -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Header Row: Checkbox, Name, Confidence Badge, Delete
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = row.include,
                    onCheckedChange = { onUpdate(row.copy(include = it)) },
                    colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Item #${index + 1}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Confidence Tag
                        if (matched != null) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = ext.positive.copy(alpha = 0.15f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = ext.positive, modifier = Modifier.size(10.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "In Stock (${matched.qty.toInt()} ${matched.unit})",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ext.positive
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(10.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("✨ New Item", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }

                        if (hasLineMathMismatch) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = DangerRed.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "Math Check",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = DangerRed,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    if (row.rawParticulars.isNotBlank() && !row.rawParticulars.equals(row.name, ignoreCase = true)) {
                        Text(
                            text = "AI read: \"${row.rawParticulars}\"",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .testTag("row_raw_ocr_$index")
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = row.name,
                        onValueChange = { newName ->
                            val match = allItems.find { it.name.equals(newName.trim(), ignoreCase = true) }
                            onUpdate(row.copy(name = newName, matchedItem = match))
                        },
                        label = { Text("Item Name", fontSize = 11.sp) },
                        placeholder = { Text("Type item name...") },
                        trailingIcon = {
                            IconButton(onClick = { showItemPicker = true }) {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = "Select from inventory",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                    )
                }

                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Close, contentDescription = "Delete", tint = DangerRed)
                }
            }

            if (hasLineMathMismatch) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = DangerRed.copy(alpha = 0.10f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .testTag("row_math_warning_$index")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = DangerRed, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (row.reportedAmount > 0.0) {
                                "Check Qty × Rate: ${StockViewModel.formatRupees(rowCalcTotal)} vs bill ${StockViewModel.formatRupees(row.reportedAmount)}"
                            } else {
                                "AI flagged uncertainty in qty × rate on this row — verify numbers."
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DangerRed
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Cost Comparison & Stock Diff Card
            if (matched != null) {
                Card(
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Cost Comparison",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Old: ₹${matched.cost}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(" → ", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text("New: ₹${row.rate}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                }
                            }

                            // Difference pill
                            val diff = row.rate - matched.cost
                            if (matched.cost > 0 && row.rate > 0) {
                                val pct = ((diff / matched.cost) * 100).toInt()
                                if (diff > 0.05) {
                                    Surface(shape = RoundedCornerShape(4.dp), color = DangerRed.copy(alpha = 0.12f)) {
                                        Text(
                                            text = "🔺 +₹${"%.1f".format(diff)} (+${pct}%)",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = DangerRed,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                } else if (diff < -0.05) {
                                    Surface(shape = RoundedCornerShape(4.dp), color = ext.positive.copy(alpha = 0.12f)) {
                                        Text(
                                            text = "🔻 -₹${"%.1f".format(-diff)} (${pct}%)",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = ext.positive,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                } else {
                                    Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)) {
                                        Text(
                                            text = "Same cost",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // Toggles for Cost & Stock update
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(
                                selected = row.updateCost,
                                onClick = { onUpdate(row.copy(updateCost = !row.updateCost)) },
                                label = { Text("Update Cost Price", fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                            FilterChip(
                                selected = row.updateStock,
                                onClick = { onUpdate(row.copy(updateStock = !row.updateStock)) },
                                label = {
                                    val newTotal = (matched.qty + row.qty).let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }
                                    Text("Add Stock (+${row.qty.toInt()} → $newTotal)", fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Rate and Quantity + Multi-Unit Conversion (raw strings preserve trailing decimals / zero backspaces)
            fun formatBillNum(v: Double): String = if (v <= 0.0) "" else if (v % 1.0 == 0.0) v.toLong().toString() else java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
            var rateText by remember(row.id) { mutableStateOf(formatBillNum(row.rate)) }
            LaunchedEffect(row.id, row.rate) {
                val parsed = rateText.trim().toDoubleOrNull()
                if (parsed != row.rate && !(rateText.isBlank() && row.rate == 0.0)) {
                    rateText = formatBillNum(row.rate)
                }
            }
            var qtyText by remember(row.id) { mutableStateOf(formatBillNum(row.qty)) }
            LaunchedEffect(row.id, row.qty) {
                val parsed = qtyText.trim().toDoubleOrNull()
                if (parsed != row.qty && !(qtyText.isBlank() && row.qty == 0.0)) {
                    qtyText = formatBillNum(row.qty)
                }
            }
            var sellingPriceText by remember(row.id) { mutableStateOf(formatBillNum(row.sellingPrice)) }
            LaunchedEffect(row.id, row.sellingPrice) {
                val parsed = sellingPriceText.trim().toDoubleOrNull()
                if (parsed != row.sellingPrice && !(sellingPriceText.isBlank() && row.sellingPrice == 0.0)) {
                    sellingPriceText = formatBillNum(row.sellingPrice)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                OutlinedTextField(
                    value = rateText,
                    onValueChange = { str ->
                        rateText = str
                        val r = str.trim().toDoubleOrNull()
                        if (r != null) {
                            onUpdate(row.copy(rate = r))
                        } else if (str.isBlank()) {
                            onUpdate(row.copy(rate = 0.0))
                        }
                    },
                    label = { Text("Bill Cost (₹)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { launchVoice("voice_rate") }) {
                            Icon(Icons.Default.Mic, contentDescription = "Voice Rate")
                        }
                    },
                    modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                )

                OutlinedTextField(
                    value = qtyText,
                    onValueChange = { str ->
                        qtyText = str
                        val q = str.trim().toDoubleOrNull()
                        if (q != null) {
                            onUpdate(row.copy(qty = q))
                        } else if (str.isBlank()) {
                            onUpdate(row.copy(qty = 0.0))
                        }
                    },
                    label = { Text("Qty (${row.unit})", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { launchVoice("voice_qty") }) {
                            Icon(Icons.Default.Mic, contentDescription = "Voice Qty")
                        }
                    },
                    modifier = Modifier.weight(1f).widthIn(min = 0.dp)
                )
            }

            // Multi-Unit Conversion Pill placed cleanly below aligned Qty/Rate row
            val paired = com.example.util.UnitConversionHelper.getPairedUnit(row.unit)
            if (paired.first != row.unit) {
                Text(
                    text = "⇄ Convert to ${paired.first.uppercase()}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable {
                            val newUnit = paired.first
                            val convertedQty = com.example.util.UnitConversionHelper.convertQuantity(row.unit, newUnit, row.qty, paired.second)
                            onUpdate(row.copy(unit = newUnit, qty = convertedQty))
                        }
                        .padding(top = 4.dp, bottom = 2.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Selling Price & Profit Margin Controls
            Card(
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = row.updateSellingPrice,
                                onCheckedChange = { onUpdate(row.copy(updateSellingPrice = it)) },
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Update Selling Price",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (matched != null && matched.price > 0) {
                            Text(
                                text = "MRP: ₹${matched.price}",
                                fontSize = 10.sp,
                                maxLines = 1,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = sellingPriceText,
                        onValueChange = { str ->
                            sellingPriceText = str
                            val p = str.trim().toDoubleOrNull()
                            if (p != null) {
                                onUpdate(row.copy(sellingPrice = p, updateSellingPrice = true))
                            } else if (str.isBlank()) {
                                onUpdate(row.copy(sellingPrice = 0.0, updateSellingPrice = true))
                            }
                        },
                        label = { Text("New Selling (₹)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Quick Margin Chips (full-width even strip)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(10, 15, 20, 25).forEach { marginPct ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        if (row.rate > 0) {
                                            val markedUp = kotlin.math.round(row.rate * (1 + marginPct / 100.0) * 10.0) / 10.0
                                            onUpdate(row.copy(sellingPrice = markedUp, updateSellingPrice = true))
                                        }
                                    }
                            ) {
                                Text(
                                    text = "+$marginPct%",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Type, Brand, Size, Unit pickers arranged as a clean 2x2 grid
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { pickerField = "type" },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                    ) {
                        Text(text = row.type.ifEmpty { "Type" }, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = { pickerField = "brand" },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                    ) {
                        Text(text = row.brand.ifEmpty { "Brand" }, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { pickerField = "size" },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                    ) {
                        Text(text = row.size.ifEmpty { "Size" }, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = { pickerField = "unit" },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                    ) {
                        Text(text = row.unit.ifEmpty { "pcs" }, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    // Smart Item Picker Dialog with AI Alias Learning
    if (showItemPicker) {
        var searchQuery by remember { mutableStateOf("") }
        var trainAliasForFuture by remember { mutableStateOf(true) }

        val filteredItems = remember(searchQuery, allItems) {
            if (searchQuery.isBlank()) allItems.take(50)
            else allItems.filter {
                it.name.contains(searchQuery, ignoreCase = true) ||
                it.aliases.contains(searchQuery, ignoreCase = true) ||
                it.brand.contains(searchQuery, ignoreCase = true) ||
                it.code.contains(searchQuery, ignoreCase = true)
            }.take(50)
        }

        Dialog(
            onDismissRequest = { showItemPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .widthIn(max = 520.dp)
                    .padding(vertical = 16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .fillMaxWidth()
                ) {
                    Text(
                        text = "Match Item in Store Catalog",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Bill scanned as: \"${row.name}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search catalog items...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // AI Learn Checkbox
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { trainAliasForFuture = !trainAliasForFuture }
                            .padding(vertical = 4.dp)
                    ) {
                        Checkbox(
                            checked = trainAliasForFuture,
                            onCheckedChange = { trainAliasForFuture = it }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Train AI: Remember \"${row.name}\" maps to this product for future scans",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredItems) { item ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (trainAliasForFuture && row.name.isNotBlank()) {
                                            BillAliasManager.saveAlias(context, row.name, item.name)
                                        }
                                        onUpdate(
                                            row.copy(
                                                name = item.name,
                                                matchedItem = item,
                                                rate = if (row.rate == 0.0) item.cost else row.rate,
                                                sellingPrice = if (row.sellingPrice == 0.0) item.price else row.sellingPrice,
                                                type = if (row.type.isEmpty()) item.type else row.type,
                                                brand = if (row.brand.isEmpty()) item.brand else row.brand,
                                                size = if (row.size.isEmpty()) item.size else row.size,
                                                unit = if (row.unit.isEmpty() || row.unit == "pcs") item.unit else row.unit
                                            )
                                        )
                                        showItemPicker = false
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(
                                            text = "Cost: ₹${item.cost} | Sell: ₹${item.price} | Stock: ${item.qty.toInt()} ${item.unit}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(Icons.Default.Link, contentDescription = "Link", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showItemPicker = false },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Cancel")
                        }

                        Button(
                            onClick = {
                                if (searchQuery.isNotBlank()) {
                                    onUpdate(row.copy(name = searchQuery, matchedItem = null))
                                }
                                showItemPicker = false
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Keep as New")
                        }
                    }
                }
            }
        }
    }

    // Type / Brand / Size / Unit picker
    pickerField?.let { field ->
        val counts = remember(field, allItems) {
            when (field) {
                "type" -> allItems.map { it.type }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().toList()
                "brand" -> allItems.map { it.brand }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().toList()
                "size" -> allItems.map { it.size }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().toList()
                "unit" -> listOf("pcs", "kg", "g", "L", "ml", "box", "pack", "bag", "m", "ft", "cm", "set", "pair", "dozen", "roll", "sheet")
                    .map { Pair(it, allItems.count { item -> item.unit == it }) }
                else -> emptyList()
            }
        }

        ValuePickerDialog(
            title = "Select ${field.replaceFirstChar { it.uppercase() }}",
            optionsWithCount = counts,
            currentValue = when (field) {
                "type" -> row.type
                "brand" -> row.brand
                "size" -> row.size
                "unit" -> row.unit
                else -> ""
            },
            onSelect = { selectedVal ->
                when (field) {
                    "type" -> onUpdate(row.copy(type = selectedVal))
                    "brand" -> onUpdate(row.copy(brand = selectedVal))
                    "size" -> onUpdate(row.copy(size = selectedVal))
                    "unit" -> onUpdate(row.copy(unit = selectedVal.ifBlank { "pcs" }))
                }
                pickerField = null
            },
            onDismiss = { pickerField = null }
        )
    }
}

@Composable
fun AiVocabularyTrainingDialog(
    context: Context,
    onDismiss: () -> Unit
) {
    var rawInput by remember { mutableStateOf("") }
    var mappedInput by remember { mutableStateOf("") }
    var aliases by remember { mutableStateOf(BillAliasManager.getAliases(context)) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 520.dp)
                .padding(vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AI OCR Handwriting Training",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Train AI on how your suppliers write shades & items.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Teach new alias box
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Teach AI a New Name / Shortcut",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = rawInput,
                            onValueChange = { rawInput = it },
                            label = { Text("What supplier writes") },
                            placeholder = { Text("e.g. phirozi, p.o.red, kathi") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = mappedInput,
                            onValueChange = { mappedInput = it },
                            label = { Text("Store Product / Shade Name") },
                            placeholder = { Text("e.g. Phirozi 1L, P.O. Red Enamel") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                if (rawInput.isNotBlank() && mappedInput.isNotBlank()) {
                                    BillAliasManager.saveAlias(context, rawInput, mappedInput)
                                    aliases = BillAliasManager.getAliases(context)
                                    rawInput = ""
                                    mappedInput = ""
                                }
                            },
                            enabled = rawInput.isNotBlank() && mappedInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Teach AI This Shortcut")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Active Learned Vocabulary (${aliases.size})",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(aliases.entries.toList()) { entry ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "\"${entry.key}\"",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "➔ ${entry.value}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        BillAliasManager.removeAlias(context, entry.key)
                                        aliases = BillAliasManager.getAliases(context)
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Remove",
                                        tint = DangerRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Done")
                }
            }
        }
    }
}
