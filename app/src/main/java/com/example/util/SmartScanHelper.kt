package com.example.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.pm.PackageInfoCompat
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

/**
 * Safe preflight & launcher wrapper for Google ML Kit Document Scanner.
 * Supports multi-page bill scanning as well as compact hardware box/label scanning,
 * with automatic mode fallback (FULL -> BASE_WITH_FILTER) and device compatibility checks.
 */
object SmartScanHelper {
    const val GMS_PACKAGE = "com.google.android.gms"
    const val ACTION_SCAN_DOCUMENT = "com.google.android.gms.mlkit.ACTION_SCAN_DOCUMENT"
    const val MIN_GMS_VERSION_FOR_DOCSCAN = 233_900_000L

    sealed class Availability {
        data object Available : Availability()
        data class Unavailable(val reason: String) : Availability()
    }

    data class ScanCaptureResult(
        val imageUris: List<Uri> = emptyList(),
        val pdfUri: Uri? = null,
        val pageCount: Int = imageUris.size
    )

    fun Context.findActivity(): Activity? {
        var ctx: Context? = this
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    /**
     * Checks synchronously whether the current device environment can safely start
     * ML Kit Document Scanner without GmsDocumentScanningDelegateActivity throwing
     * ActivityNotFoundException / SecurityException / IllegalStateException.
     */
    fun checkAvailability(context: Context): Availability {
        val pm = context.packageManager
        val gmsInfo = try {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(GMS_PACKAGE, 0)
        } catch (_: Throwable) {
            return Availability.Unavailable("Google Play Services is not installed")
        }

        val versionCode = PackageInfoCompat.getLongVersionCode(gmsInfo)
        if (versionCode in 1 until MIN_GMS_VERSION_FOR_DOCSCAN) {
            return Availability.Unavailable("Google Play Services needs an update for Smart Scan")
        }

        val scanIntent = Intent(ACTION_SCAN_DOCUMENT).setPackage(GMS_PACKAGE)
        val resolved = try {
            pm.resolveActivity(scanIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?: pm.resolveActivity(scanIntent, 0)
        } catch (_: Throwable) {
            null
        }
        if (resolved == null) {
            return Availability.Unavailable("Smart Document Scanner service is not available on this device")
        }

        return Availability.Available
    }

    internal fun buildScannerOptions(
        pageLimit: Int = 6,
        scannerMode: Int = GmsDocumentScannerOptions.SCANNER_MODE_FULL,
        allowGalleryImport: Boolean = true,
        includePdf: Boolean = false
    ): GmsDocumentScannerOptions {
        val builder = GmsDocumentScannerOptions.Builder()
            .setScannerMode(scannerMode)
            .setGalleryImportAllowed(allowGalleryImport)
            .setPageLimit(pageLimit.coerceIn(1, 20))

        if (includePdf) {
            builder.setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF
            )
        } else {
            builder.setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
        }
        return builder.build()
    }

    /**
     * Ensures MlKitContext is initialized if needed (handles edge cases where
     * MlKitInitProvider was bypassed or delayed) and invokes ML Kit getStartScanIntent safely.
     * Automatically retries SCANNER_MODE_BASE_WITH_FILTER if SCANNER_MODE_FULL fails.
     */
    fun requestStartScanIntent(
        activity: Activity,
        pageLimit: Int = 6,
        scannerMode: Int = GmsDocumentScannerOptions.SCANNER_MODE_FULL,
        allowGalleryImport: Boolean = true,
        includePdf: Boolean = false,
        onIntentSenderReady: (IntentSender) -> Unit,
        onFallbackRequired: (String) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            onFallbackRequired("Screen is closing")
            return
        }

        when (val status = checkAvailability(activity)) {
            is Availability.Unavailable -> {
                onFallbackRequired(status.reason)
                return
            }
            Availability.Available -> Unit
        }

        try {
            val clazz = Class.forName("com.google.mlkit.common.sdkinternal.MlKitContext")
            val method = clazz.getMethod("initializeIfNeeded", Context::class.java)
            method.invoke(null, activity.applicationContext)
        } catch (_: Throwable) {
            // Safe best-effort init; real failures handled below
        }

        fun launchMode(mode: Int, allowFilterRetry: Boolean) {
            try {
                val options = buildScannerOptions(
                    pageLimit = pageLimit,
                    scannerMode = mode,
                    allowGalleryImport = allowGalleryImport,
                    includePdf = includePdf
                )

                GmsDocumentScanning.getClient(options)
                    .getStartScanIntent(activity)
                    .addOnSuccessListener { intentSender ->
                        try {
                            onIntentSenderReady(intentSender)
                        } catch (t: Throwable) {
                            onFallbackRequired(t.message ?: "Could not open Smart Scanner")
                        }
                    }
                    .addOnFailureListener { e ->
                        if (allowFilterRetry && mode == GmsDocumentScannerOptions.SCANNER_MODE_FULL) {
                            launchMode(GmsDocumentScannerOptions.SCANNER_MODE_BASE_WITH_FILTER, allowFilterRetry = false)
                        } else {
                            onFallbackRequired(e.message ?: "Smart Scanner unavailable on this device")
                        }
                    }
            } catch (t: Throwable) {
                if (allowFilterRetry && mode == GmsDocumentScannerOptions.SCANNER_MODE_FULL) {
                    launchMode(GmsDocumentScannerOptions.SCANNER_MODE_BASE_WITH_FILTER, allowFilterRetry = false)
                } else {
                    onFallbackRequired(t.message ?: "Smart Scanner initialization failed")
                }
            }
        }

        launchMode(scannerMode, allowFilterRetry = true)
    }

    fun extractScannedUrisSafely(data: Intent?): List<Uri> =
        extractScanCaptureSafely(data).imageUris

    fun extractScanCaptureSafely(data: Intent?): ScanCaptureResult {
        if (data == null) return ScanCaptureResult()
        return try {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(data)
                ?: return ScanCaptureResult()
            val uris = scanResult.pages?.map { it.imageUri }.orEmpty()
            val pdf = scanResult.pdf
            ScanCaptureResult(
                imageUris = uris,
                pdfUri = pdf?.uri,
                pageCount = pdf?.pageCount ?: uris.size
            )
        } catch (_: Throwable) {
            ScanCaptureResult()
        }
    }
}
