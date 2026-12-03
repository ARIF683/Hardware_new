package com.example.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

/**
 * Safe preflight & launcher wrapper for Google ML Kit Document Scanner.
 * Prevents crashes on devices/emulators/Play Services states where MlKitContext,
 * Google Play Services docscan activity, or dynamic modules are unavailable.
 */
object SmartScanHelper {
    const val GMS_PACKAGE = "com.google.android.gms"
    const val ACTION_SCAN_DOCUMENT = "com.google.android.gms.mlkit.ACTION_SCAN_DOCUMENT"
    const val MIN_GMS_VERSION_FOR_DOCSCAN = 233_900_000L

    sealed class Availability {
        data object Available : Availability()
        data class Unavailable(val reason: String) : Availability()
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

    /**
     * Ensures MlKitContext is initialized if needed (handles edge cases where
     * MlKitInitProvider was bypassed or delayed) and invokes ML Kit getStartScanIntent safely.
     */
    fun requestStartScanIntent(
        activity: Activity,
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

        // Safely initialize MlKitContext if ContentProvider didn't run (e.g. non-standard startup)
        try {
            val clazz = Class.forName("com.google.mlkit.common.sdkinternal.MlKitContext")
            val method = clazz.getMethod("initializeIfNeeded", Context::class.java)
            method.invoke(null, activity.applicationContext)
        } catch (_: Throwable) {
            // If MlKitContext is already initialized, invoke or ignore cleanly; client call below handles real errors
        }

        try {
            val options = GmsDocumentScannerOptions.Builder()
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .setGalleryImportAllowed(true)
                .setPageLimit(6)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .build()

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
                    onFallbackRequired(e.message ?: "Smart Scanner unavailable on this device")
                }
        } catch (t: Throwable) {
            onFallbackRequired(t.message ?: "Smart Scanner initialization failed")
        }
    }

    fun extractScannedUrisSafely(data: Intent?): List<android.net.Uri> {
        if (data == null) return emptyList()
        return try {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(data)
            scanResult?.pages?.map { it.imageUri }.orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
