package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.Item
import com.example.data.repository.BillRowData
import com.example.ui.screens.BillRowEditor
import com.example.ui.theme.StockManagerTheme
import com.example.util.BillAliasManager
import com.example.util.GeminiBillScanner
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BillScannerEnhancementTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        GeminiBillScanner.customClientOverride = null
    }

    @Test
    fun `applyAliases expands prefix and bounded matches without corrupting substrings`() {
        val aliases = mapOf(
            "phirozi" to "Phirozi (Turquoise Blue)",
            "p.o.red" to "P.O. Red (Post Office Red)",
            "metal" to "Metal Primer / Enamel"
        )

        assertEquals(
            "Phirozi (Turquoise Blue)",
            BillAliasManager.applyAliases("phirozi", aliases)
        )
        assertEquals(
            "Phirozi (Turquoise Blue) 1l",
            BillAliasManager.applyAliases("phirozi 1L", aliases)
        )
        assertEquals(
            "Asian P.O. Red (Post Office Red) 500ml",
            BillAliasManager.applyAliases("Asian p.o.red 500ml", aliases)
        )
        // Should NOT rewrite "metallic" using "metal"
        assertEquals(
            "Metallic Pipe Grey 1L",
            BillAliasManager.applyAliases("Metallic Pipe Grey 1L", aliases)
        )
    }

    @Test
    fun `billAliasManager prioritizes user-learned aliases past 40 item cap`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("bill_ocr_aliases_pref", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val batch = (1..60).map { i -> "shorthand_$i" to "Canonical Product $i" }
        BillAliasManager.autoLearnBatch(context, batch)

        val prompt = BillAliasManager.formatPromptAliases(context)
        assertTrue(prompt.contains("shorthand_1"))
        assertTrue(prompt.contains("shorthand_60"))
        assertTrue(prompt.contains("Canonical Product 60"))
    }

    @Test
    fun `compact catalog grounding includes beyond 200 items and local matcher enforces pack size`() {
        val largeCatalog = (1..260).map { idx ->
            Item(
                id = "id_$idx",
                o = idx,
                name = "Hardware SKU #$idx",
                type = "General",
                brand = "Apex",
                size = "1pc",
                unit = "pcs",
                cost = 50.0,
                price = 75.0
            )
        } + listOf(
            Item(
                id = "p_500",
                o = 261,
                name = "Phirozi Enamel",
                type = "Paints",
                brand = "Asian",
                size = "500ml",
                unit = "can",
                cost = 165.0,
                price = 200.0
            ),
            Item(
                id = "p_1l",
                o = 262,
                name = "Phirozi Enamel 1L",
                type = "Paints",
                brand = "Asian",
                size = "1L",
                unit = "can",
                cost = 225.0,
                price = 280.0
            )
        )

        val catalogRef = GeminiBillScanner.buildCompactCatalogReference(largeCatalog)
        assertTrue(catalogRef.contains("Hardware SKU #240"))

        val matched1L = GeminiBillScanner.findBestMatchingInventoryItem("Phirozi Enamel", "1L", largeCatalog)
        assertNotNull(matched1L)
        assertEquals("p_1l", matched1L?.id)

        val matchedHalfLitre = GeminiBillScanner.findBestMatchingInventoryItem("Phirozi Enamel", "1/2 L", largeCatalog)
        assertNotNull(matchedHalfLitre)
        assertEquals("p_500", matchedHalfLitre?.id)
    }

    @Test
    fun `request payload uses systemInstruction, zero temperature, strict schema, and multi-page images`() {
        val payload = GeminiBillScanner.buildRequestPayload(
            systemPrompt = "SYSTEM RULES",
            userPrompt = "EXTRACT ALL",
            encodedImages = listOf("IMG1_BASE64", "IMG2_BASE64"),
            includeStrictSchema = true,
            includeSystemInstruction = true
        )

        assertTrue(payload.has("systemInstruction"))
        val genConfig = payload.getJSONObject("generationConfig")
        assertEquals(0.0, genConfig.getDouble("temperature"), 0.001)
        assertEquals("application/json", genConfig.getString("responseMimeType"))
        assertTrue(genConfig.has("responseSchema"))

        val parts = payload.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        val partTexts = (0 until parts.length()).mapNotNull { i ->
            parts.getJSONObject(i).optString("text", "").takeIf { it.isNotBlank() }
        }
        assertTrue(partTexts.any { it.contains("Bill Page 1 of 2") })
        assertTrue(partTexts.any { it.contains("Bill Page 2 of 2") })
    }

    @Test
    fun `parseBills runs automatic pass 2 verification to correct math mismatch`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        GeminiBillScanner.setSavedCustomApiKey(context, "AIzaSyTestFakeKey123456")

        var callCount = 0
        val recordedBodies = mutableListOf<String>()

        val interceptor = Interceptor { chain ->
            callCount++
            val buffer = Buffer()
            chain.request().body?.writeTo(buffer)
            val reqBody = buffer.readUtf8()
            recordedBodies.add(reqBody)

            val candidateJson = if (callCount == 1) {
                // Pass 1 misreads rate as 205 instead of 225, causing 6*205=1230 vs printed 1350
                """
                {
                  "supplierName": "Gupta Paints",
                  "billNumber": "GP-102",
                  "date": "02/12/2026",
                  "totalAmount": 1593.0,
                  "itemsSubtotal": 1350.0,
                  "discountAmount": 0.0,
                  "gstAmount": 243.0,
                  "otherCharges": 0.0,
                  "roundOff": 0.0,
                  "taxInclusive": false,
                  "previousBalance": 0.0,
                  "items": [
                    {
                      "rawParticulars": "Phirozi 1x6",
                      "particulars": "Phirozi 1L",
                      "packSize": "1L",
                      "quantity": 6,
                      "rate": 205.0,
                      "amount": 1350.0,
                      "unit": "can",
                      "category": "Paints",
                      "matchedItemName": ""
                    }
                  ]
                }
                """.trimIndent()
            } else {
                // Pass 2 corrects rate to 225 so 6*225 = 1350 cleanly!
                """
                {
                  "supplierName": "Gupta Paints",
                  "billNumber": "GP-102",
                  "date": "02/12/2026",
                  "totalAmount": 1593.0,
                  "itemsSubtotal": 1350.0,
                  "discountAmount": 0.0,
                  "gstAmount": 243.0,
                  "otherCharges": 0.0,
                  "roundOff": 0.0,
                  "taxInclusive": false,
                  "previousBalance": 0.0,
                  "items": [
                    {
                      "rawParticulars": "Phirozi 1x6",
                      "particulars": "Phirozi 1L",
                      "packSize": "1L",
                      "quantity": 6,
                      "rate": 225.0,
                      "amount": 1350.0,
                      "unit": "can",
                      "category": "Paints",
                      "matchedItemName": ""
                    }
                  ]
                }
                """.trimIndent()
            }

            val wrapped = JSONObject().put(
                "candidates",
                org.json.JSONArray().put(
                    JSONObject().put(
                        "content",
                        JSONObject().put(
                            "parts",
                            org.json.JSONArray().put(JSONObject().put("text", candidateJson))
                        )
                    )
                )
            )

            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(wrapped.toString().toResponseBody("application/json".toMediaType()))
                .build()
        }

        GeminiBillScanner.customClientOverride = OkHttpClient.Builder().addInterceptor(interceptor).build()

        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val result = GeminiBillScanner.parseBills(listOf(bitmap, bitmap), emptyList(), context)

        assertEquals(2, callCount)
        assertEquals(2, result.verificationPasses)
        assertFalse(result.hasMathDiscrepancy)
        assertEquals(243.0, result.gstAmount, 0.01)
        assertEquals(225.0, result.items.first().rate, 0.01)
        assertEquals("Phirozi 1x6", result.items.first().rawParticulars)
        assertTrue(recordedBodies[1].contains("ARITHMETIC VERIFICATION FAILED"))

        GeminiBillScanner.setSavedCustomApiKey(context, "")
    }

    @Test
    fun `billRowEditor shows raw OCR text and math discrepancy warning`() {
        val row = BillRowData(
            id = "row_test",
            name = "Phirozi Enamel 1L",
            rate = 205.0,
            qty = 6.0,
            unit = "can",
            rawParticulars = "Phirozi 1x6",
            reportedAmount = 1350.0,
            mathMismatch = true
        )

        composeRule.setContent {
            StockManagerTheme {
                BillRowEditor(
                    index = 0,
                    row = row,
                    allItems = emptyList(),
                    onUpdate = {},
                    onDelete = {}
                )
            }
        }

        composeRule.onNodeWithTag("row_raw_ocr_0").assertIsDisplayed()
        composeRule.onNodeWithTag("row_math_warning_0").assertIsDisplayed()
        composeRule.onNodeWithText("Math Check").assertIsDisplayed()
    }

    @Test
    fun `parseBills retries cleanly when server rejects responseSchema with 400`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        GeminiBillScanner.setSavedCustomApiKey(context, "AIzaSyTestFakeKey654321")

        var attempt = 0
        val interceptor = Interceptor { chain ->
            attempt++
            if (attempt == 1) {
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(400)
                    .message("Bad Request")
                    .body("""{"error":{"message":"Unknown name \"responseSchema\" at 'generation_config'"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                val okJson = """
                    {
                      "supplierName": "Bharat Hardware",
                      "billNumber": "BH-9",
                      "date": "02/12/2026",
                      "totalAmount": 500.0,
                      "itemsSubtotal": 500.0,
                      "items": [
                        {
                          "rawParticulars": "35mm lock",
                          "particulars": "35mm Padlock",
                          "packSize": "35mm",
                          "quantity": 5,
                          "rate": 100.0,
                          "amount": 500.0,
                          "unit": "pcs",
                          "category": "Hardware"
                        }
                      ]
                    }
                """.trimIndent()
                val wrapped = JSONObject().put(
                    "candidates",
                    org.json.JSONArray().put(
                        JSONObject().put(
                            "content",
                            JSONObject().put(
                                "parts",
                                org.json.JSONArray().put(JSONObject().put("text", okJson))
                            )
                        )
                    )
                )
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(wrapped.toString().toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }

        GeminiBillScanner.customClientOverride = OkHttpClient.Builder().addInterceptor(interceptor).build()

        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val parsed = GeminiBillScanner.parseBill(bitmap, emptyList(), context)

        assertEquals(2, attempt)
        assertEquals("Bharat Hardware", parsed.supplierName)
        assertEquals(1, parsed.items.size)
        assertFalse(parsed.hasMathDiscrepancy)

        GeminiBillScanner.setSavedCustomApiKey(context, "")
    }

    @Test
    fun `smartScanHelper returns unavailable and triggers fallback cleanly without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val availability = com.example.util.SmartScanHelper.checkAvailability(context)
        assertTrue(availability is com.example.util.SmartScanHelper.Availability.Unavailable)

        val controller = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val activity = controller.get()
        var fallbackReason: String? = null
        var intentSenderCalled = false

        com.example.util.SmartScanHelper.requestStartScanIntent(
            activity = activity,
            onIntentSenderReady = { intentSenderCalled = true },
            onFallbackRequired = { reason -> fallbackReason = reason }
        )

        assertFalse(intentSenderCalled)
        assertNotNull(fallbackReason)
        assertTrue(com.example.util.SmartScanHelper.extractScannedUrisSafely(null).isEmpty())
        assertTrue(com.example.util.SmartScanHelper.extractScannedUrisSafely(android.content.Intent()).isEmpty())
    }

    @Test
    fun `smartScanHelper detects available document scanner when modern Play Services resolves intent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)

        val gmsPackage = android.content.pm.PackageInfo().apply {
            packageName = com.example.util.SmartScanHelper.GMS_PACKAGE
            longVersionCode = com.example.util.SmartScanHelper.MIN_GMS_VERSION_FOR_DOCSCAN + 1000L
        }
        shadowPm.installPackage(gmsPackage)

        val activityInfo = android.content.pm.ActivityInfo().apply {
            packageName = com.example.util.SmartScanHelper.GMS_PACKAGE
            name = "com.google.android.gms.mlkit.docscan.ui.DocumentScanningActivity"
        }
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            this.activityInfo = activityInfo
        }
        val scanIntent = android.content.Intent(com.example.util.SmartScanHelper.ACTION_SCAN_DOCUMENT)
            .setPackage(com.example.util.SmartScanHelper.GMS_PACKAGE)
        shadowPm.addResolveInfoForIntent(scanIntent, resolveInfo)

        val availability = com.example.util.SmartScanHelper.checkAvailability(context)
        assertTrue(availability is com.example.util.SmartScanHelper.Availability.Available)
    }

    @Test
    fun `parseHardwareDetails extracts hardware specs, barcode, mrp, and bulk conversion`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        GeminiBillScanner.setSavedCustomApiKey(context, "AIzaSyTestFakeKeyHw123")

        val hwJson = """
            {
              "name": "Harrison 65mm Brass Padlock",
              "code": "HR-PL-65",
              "barcode": "8901234567890",
              "type": "Hardware",
              "brand": "Harrison",
              "size": "65mm",
              "unit": "pcs",
              "mrp": 420.0,
              "cost": 290.0,
              "price": 380.0,
              "secondaryUnit": "box",
              "conversionFactor": 6,
              "aliases": "65mm lock|harrison lock|tala 65mm",
              "notes": "Brass 7-lever padlock, 6 pcs per box"
            }
        """.trimIndent()

        val interceptor = Interceptor { chain ->
            val wrapped = JSONObject().put(
                "candidates",
                org.json.JSONArray().put(
                    JSONObject().put(
                        "content",
                        JSONObject().put(
                            "parts",
                            org.json.JSONArray().put(JSONObject().put("text", hwJson))
                        )
                    )
                )
            )
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(wrapped.toString().toResponseBody("application/json".toMediaType()))
                .build()
        }

        GeminiBillScanner.customClientOverride = OkHttpClient.Builder().addInterceptor(interceptor).build()

        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        val details = GeminiBillScanner.parseHardwareDetails(listOf(bitmap), emptyList(), context)

        assertEquals("Harrison 65mm Brass Padlock", details.name)
        assertEquals("HR-PL-65", details.code)
        assertEquals("8901234567890", details.barcode)
        assertEquals("Hardware", details.type)
        assertEquals("Harrison", details.brand)
        assertEquals("65mm", details.size)
        assertEquals("pcs", details.unit)
        assertEquals(420.0, details.mrp, 0.01)
        assertEquals(290.0, details.cost, 0.01)
        assertEquals(380.0, details.price, 0.01)
        assertEquals("box", details.secondaryUnit)
        assertEquals(6.0, details.conversionFactor, 0.01)
        assertTrue(details.aliases.contains("harrison lock"))

        GeminiBillScanner.setSavedCustomApiKey(context, "")
    }

    @Test
    fun `parseBillJsonResponse propagates extracted brand into new BillRowData`() {
        val billJson = """
            {
              "supplierName": "Shakti Traders",
              "billNumber": "ST-44",
              "date": "03/12/2026",
              "totalAmount": 600.0,
              "itemsSubtotal": 600.0,
              "items": [
                {
                  "rawParticulars": "Havells 16A MCB SP",
                  "particulars": "Havells 16A MCB Single Pole",
                  "packSize": "16A",
                  "quantity": 4,
                  "rate": 150.0,
                  "amount": 600.0,
                  "unit": "pcs",
                  "category": "Electrical",
                  "brand": "Havells",
                  "skuCode": "DHMGCSPF016"
                }
              ]
            }
        """.trimIndent()

        val parsed = GeminiBillScanner.parseBillJsonResponse(billJson, emptyList())
        val rows = GeminiBillScanner.toBillRows(parsed, emptyList())
        assertEquals(1, rows.size)
        assertEquals("Havells", rows[0].brand)
        assertEquals("Electrical", rows[0].type)
        assertEquals("16A", rows[0].size)

        val scanCapture = com.example.util.SmartScanHelper.extractScanCaptureSafely(null)
        assertTrue(scanCapture.imageUris.isEmpty())
        assertEquals(0, scanCapture.pageCount)
    }
}
