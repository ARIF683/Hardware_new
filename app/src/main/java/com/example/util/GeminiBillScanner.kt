package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.example.BuildConfig
import com.example.data.model.Item
import com.example.data.repository.BillRowData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class ParsedBillItem(
    val particulars: String,
    val quantity: Double,
    val rate: Double,
    val amount: Double,
    val packSize: String = "",
    val unit: String = "pcs",
    val category: String = "",
    val brand: String = "",
    val skuCode: String = "",
    var matchedItem: Item? = null,
    var confidence: String = "auto", // "high", "medium", "new", "low"
    val rawParticulars: String = particulars,
    val reportedAmount: Double = amount,
    val mathMismatch: Boolean = false
)

data class ParsedHardwareDetails(
    val name: String = "",
    val code: String = "",
    val barcode: String = "",
    val type: String = "",
    val brand: String = "",
    val size: String = "",
    val unit: String = "pcs",
    val mrp: Double = 0.0,
    val cost: Double = 0.0,
    val price: Double = 0.0,
    val secondaryUnit: String = "",
    val conversionFactor: Double = 1.0,
    val aliases: String = "",
    val notes: String = ""
)

data class ParsedBillResult(
    val supplierName: String,
    val billNumber: String,
    val date: String,
    val totalAmount: Double,
    val itemsSubtotal: Double = totalAmount,
    val previousBalance: Double = 0.0,
    val items: List<ParsedBillItem>,
    val discountAmount: Double = 0.0,
    val gstAmount: Double = 0.0,
    val otherCharges: Double = 0.0,
    val roundOff: Double = 0.0,
    val taxInclusive: Boolean = false,
    val computedItemsTotal: Double = items.sumOf { it.quantity * it.rate },
    val hasMathDiscrepancy: Boolean = false,
    val mathWarning: String = "",
    val verificationPasses: Int = 1
)

object GeminiBillScanner {
    private const val MAX_IMAGE_DIMENSION = 2400
    private const val JPEG_QUALITY = 92
    private const val MAX_CATALOG_ITEMS_IN_PROMPT = 450
    private const val MAX_CATALOG_PROMPT_CHARS = 30_000

    private val FRACTION_HALF_REGEX = Regex("\\b1/2\\b")
    private val FRACTION_QUARTER_REGEX = Regex("\\b1/4\\b")
    private val FRACTION_THREE_QUARTER_REGEX = Regex("\\b3/4\\b")
    private val VOL_ML_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:ml|milliliters?|millilitres?)\\b", RegexOption.IGNORE_CASE)
    private val VOL_L_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:ltrs?|liters?|litres?|l)\\b", RegexOption.IGNORE_CASE)
    private val WT_G_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:gms?|grams?|g)\\b", RegexOption.IGNORE_CASE)
    private val WT_KG_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:kgs?|kilos?|kilograms?)\\b", RegexOption.IGNORE_CASE)
    private val DIM_MM_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*mm\\b", RegexOption.IGNORE_CASE)
    private val DIM_INCH_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:inch|inches|in|\")(?:\\b|\\s|$)", RegexOption.IGNORE_CASE)
    private val TOKEN_SPLIT_REGEX = Regex("[\\s\\-_/,\"()]+")
    private val PACK_ONLY_TOKEN_REGEX = Regex("^\\d+(?:\\.\\d+)?(?:ml|l|ltr|litre|liter|g|gm|kg|mm|cm|in|inch)?$")

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    internal fun buildGenerateContentUrl(modelName: String): String =
        "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent"

    internal fun buildEdgeProxyUrl(supabaseUrl: String): String =
        "${supabaseUrl.trim().trim('"', '\'').trimEnd('/')}/functions/v1/gemini-bill-scan"

    private fun isSupabaseConfigured(): Boolean {
        val baseUrl = BuildConfig.SUPABASE_URL.trim().trim('"', '\'').trimEnd('/')
        val apiKey = BuildConfig.SUPABASE_KEY.trim().trim('"', '\'')
        val isHttpsOrLocal = baseUrl.startsWith("https://", ignoreCase = true) ||
            baseUrl.startsWith("http://localhost", ignoreCase = true) ||
            baseUrl.startsWith("http://127.0.0.1", ignoreCase = true)
        return isHttpsOrLocal &&
            apiKey.isNotBlank() &&
            !baseUrl.contains("YOUR_SUPABASE") &&
            !apiKey.contains("YOUR_SUPABASE")
    }

    internal var customClientOverride: OkHttpClient? = null
    private fun activeClient(): OkHttpClient = customClientOverride ?: client

    /**
     * Decodes an image Uri safely with subsampling (avoiding OOM on 12MP–50MP photos),
     * applies EXIF rotation/flip so sideways/upside-down captures are upright for OCR,
     * and scales down cleanly to at most [maxDim] px on the longest side.
     */
    fun loadOrientedBitmap(context: Context, uri: Uri, maxDim: Int = MAX_IMAGE_DIMENSION): Bitmap? {
        return try {
            val orientation = context.contentResolver.openInputStream(uri)?.use { exifStream ->
                try {
                    ExifInterface(exifStream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } catch (_: Exception) {
                    ExifInterface.ORIENTATION_NORMAL
                }
            } ?: ExifInterface.ORIENTATION_NORMAL

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }

            var inSampleSize = 1
            if (boundsOpts.outWidth > maxDim || boundsOpts.outHeight > maxDim) {
                val halfW = boundsOpts.outWidth / 2
                val halfH = boundsOpts.outHeight / 2
                while ((halfW / inSampleSize) >= maxDim && (halfH / inSampleSize) >= maxDim) {
                    inSampleSize *= 2
                }
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val oriented = applyExifOrientation(decoded, orientation)
            if (oriented !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }

            val longest = max(oriented.width, oriented.height)
            if (longest > maxDim && maxDim > 0) {
                val scale = maxDim.toFloat() / longest.toFloat()
                val targetW = max(1, (oriented.width * scale).roundToInt())
                val targetH = max(1, (oriented.height * scale).roundToInt())
                val scaled = Bitmap.createScaledBitmap(oriented, targetW, targetH, true)
                if (scaled !== oriented && !oriented.isRecycled) {
                    oriented.recycle()
                }
                scaled
            } else {
                oriented
            }
        } catch (e: Exception) {
            android.util.Log.w("GeminiBillScanner", "Failed loading oriented bitmap for $uri: ${e.message}")
            null
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }

    fun bitmapToBase64(bitmap: Bitmap): String = bitmapToBase64(bitmap, MAX_IMAGE_DIMENSION, JPEG_QUALITY)

    fun bitmapToBase64(
        bitmap: Bitmap,
        maxDim: Int = MAX_IMAGE_DIMENSION,
        quality: Int = JPEG_QUALITY
    ): String {
        val baos = ByteArrayOutputStream()
        val scale = minOf(maxDim.toFloat() / bitmap.width, maxDim.toFloat() / bitmap.height, 1.0f)
        val scaledBitmap = if (scale < 1.0f) {
            Bitmap.createScaledBitmap(
                bitmap,
                max(1, (bitmap.width * scale).roundToInt()),
                max(1, (bitmap.height * scale).roundToInt()),
                true
            )
        } else {
            bitmap
        }
        scaledBitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        if (scaledBitmap !== bitmap && !scaledBitmap.isRecycled) {
            scaledBitmap.recycle()
        }
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun customKeyStore(context: Context): com.example.data.auth.SecureTokenStore {
        val prefs = context.applicationContext.getSharedPreferences(
            "gemini_prefs",
            Context.MODE_PRIVATE
        )
        return com.example.data.auth.SecureTokenStore(
            prefs = prefs,
            keyAlias = "stock_gemini_key_aes",
            encTokenKey = "custom_gemini_api_key_enc",
            legacyPlaintextKey = "custom_gemini_api_key"
        )
    }

    fun getSavedCustomApiKey(context: Context): String {
        return customKeyStore(context).readToken()
    }

    fun setSavedCustomApiKey(context: Context, key: String) {
        val clean = key.trim()
        val store = customKeyStore(context)
        if (clean.isBlank()) {
            store.clearToken()
        } else {
            store.saveToken(clean)
        }
    }

    internal fun buildCompactCatalogReference(inventoryItems: List<Item>): String {
        if (inventoryItems.isEmpty()) return "(No store items cataloged yet)"
        val sb = StringBuilder()
        var count = 0
        for (item in inventoryItems) {
            if (count >= MAX_CATALOG_ITEMS_IN_PROMPT) break
            val metaParts = buildList {
                if (item.size.isNotBlank()) add(item.size.trim())
                if (item.brand.isNotBlank()) add(item.brand.trim())
                if (item.type.isNotBlank()) add(item.type.trim())
                if (item.code.isNotBlank()) add("code:${item.code.trim()}")
            }
            val aliasPart = item.aliases.trim().takeIf { it.isNotBlank() }?.let { " | aka:${it.take(48)}" }.orEmpty()
            val line = "- ${item.name.trim()} [${metaParts.joinToString(" | ")}] (u:${item.unit.ifBlank { "pcs" }}, c:${item.cost.roundToInt()})$aliasPart\n"
            if (sb.length + line.length > MAX_CATALOG_PROMPT_CHARS) break
            sb.append(line)
            count++
        }
        return sb.toString().trimEnd()
    }

    private fun buildSystemInstruction(
        learnedAliasesPrompt: String,
        inventoryReference: String
    ): String = """
You are an expert OCR, cash memo, and GST tax invoice parsing assistant specialized in Indian hardware, electrical, sanitary, plumbing, and paint retail stores.
Carefully inspect all provided page image(s) of the supplier invoice, cash memo, or handwritten rough slip.

CRITICAL HARDWARE & PAINT DOMAIN KNOWLEDGE (TRAINED RULES):
1. Paint Shade Names & Romanized Abbreviations:
   - "Phirozi" / "Firozi" / "Phyrozi" = Firozi Blue (Turquoise/Sky Blue paint shade). CRITICAL: NEVER misread "Phirozi" as "Primer" or "Pwireji"!
   - "P.O. Red" / "P.O.red" / "P.O.RED" = Post Office Red (Bright Red synthetic enamel). CRITICAL: NEVER misread "P.O.red" as "R.oxeed" or "R.oxide"! The cursive 'P.O.' loops together.
   - "Wild Purple" = Wild Purple paint shade
   - "G.Brn" / "G. Brown" = Golden Brown paint shade
   - "Wood Pr" / "Wood pr" = Wood Primer
   - "Metal" / "Metal Pr" = Metal Primer / Enamel
   - "R.oxeed" / "Red Oxide" / "R. Oxide" = Red Oxide Primer
   - "Sparc Int" / "Sparc Interior" = Sparc Interior Emulsion
   - "U/C Terracotta" = Undercoat / Unitint Terracotta
   - "AB-2", "AB-11", "AB-17" = Paint Shade Codes
   - "B.White" = Brilliant White, "Cowhite" = Commercial White
   - "Pista" = Pista Green, "Bus Green", "Oxford Blue", "Smoke Grey", "Deep Orange"

2. Size x Quantity Notation in Indian Paint/Hardware Slips:
   - "1 x 6" or "1x6" = 1 Litre pack size × 6 cans (quantity = 6). If line amount is 1350, then rate = 225.0
   - "500 x 8", "520 x 8", "1/2 x 8" = 500 ml pack size × 8 cans (quantity = 8). If line amount is 1320, rate = 165.0
   - "20 x 1" = 20 Litre drum/bucket × 1 unit (quantity = 1)
   - "200 x 10" = 200 ml pack size × 10 cans (quantity = 10)
   - "4 x 4" = 4 Litre pack size × 4 cans (quantity = 4)

3. Hardware, Electrical & Plumbing Terms:
   - "35mm lock", "50mm lock", "65mm lock" = Padlocks
   - "1\" Brush", "2\" Brush", "3\" Brush", "4\" Brush" = Paint Brushes (unit: pcs)
   - "Mini Shower", "1\" Blade", "1/2\" Blade", "Kathi", "2\" C.H. Kathi", "Kathi Washer", "R. Checkball", "Level", "Tower Bolt", "15 m. Tape", "30 m. Tape", "1\" Socket", "Tester", "Tarbrush", "Piston Rod (Cr)"

4. Financial & Arithmetic Verification Rules (CRITICAL):
   - Always check every row's math: quantity × rate MUST equal line amount! If printed amount is clear and quantity is clear but rate looks smudged (or vice-versa), verify all digits visually from the bill image.
   - Extract separately if present:
     - itemsSubtotal: sum of line item amounts before GST/discount/previous dues
     - discountAmount: trade/cash discount subtracted (positive number; 0 if none)
     - gstAmount: total CGST + SGST / IGST tax added (0 if none or included)
     - otherCharges: freight, transport, coolie, packing/loading charges (0 if none)
     - roundOff: rounding adjustment (can be positive or negative, e.g. -0.45 or +0.50; 0 if none)
     - taxInclusive: true if printed item rates already include GST
     - previousBalance: carried-forward old khata dues added with '+' at the bottom (e.g. 2820 + 7736 = 10556 -> previousBalance = 7736.0)
     - totalAmount: final net payable total printed at the bottom
   - Provide `rawParticulars`: exact text as written on the bill before cleanup, AND `particulars`: cleaned readable product name with pack size.
   - Provide `matchedItemName`: exact `name` from the Store Inventory Catalog ONLY if both product AND pack size match cleanly; otherwise "".

$learnedAliasesPrompt

STORE INVENTORY CATALOG FOR DIRECT MATCHING:
$inventoryReference
""".trimIndent()

    internal fun buildBillResponseSchema(): JSONObject {
        fun strProp(desc: String) = JSONObject().put("type", "STRING").put("description", desc)
        fun numProp(desc: String) = JSONObject().put("type", "NUMBER").put("description", desc)
        fun boolProp(desc: String) = JSONObject().put("type", "BOOLEAN").put("description", desc)

        val itemProps = JSONObject().apply {
            put("rawParticulars", strProp("Exact raw text printed/handwritten on this line before normalization"))
            put("particulars", strProp("Cleaned product name including pack size"))
            put("packSize", strProp("Pack size such as 1L, 500ml, 20L, 35mm, 2 inch"))
            put("quantity", numProp("Numeric quantity of pieces/cans/units"))
            put("rate", numProp("Purchase rate per individual unit"))
            put("amount", numProp("Printed/written line total amount (rate * quantity)"))
            put("unit", strProp("Unit such as pcs, can, drum, ltr, kg, mtr, box"))
            put("category", strProp("Category such as Paints, Hardware, Electrical, Plumbing, General"))
            put("brand", strProp("Manufacturer or paint/hardware brand if visible, e.g. Asian Paints, Harrison, Havells"))
            put("skuCode", strProp("Manufacturer SKU, HSN, shade code, or model code if printed"))
            put("matchedItemName", strProp("Exact matching item name from catalog, or empty string"))
        }

        val itemSchema = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", itemProps)
            put("required", JSONArray(listOf("particulars", "quantity", "rate", "amount", "unit")))
        }

        val rootProps = JSONObject().apply {
            put("supplierName", strProp("Supplier or store name"))
            put("billNumber", strProp("Invoice or cash memo number"))
            put("date", strProp("Bill date in DD/MM/YYYY format if available"))
            put("totalAmount", numProp("Final bill total printed on invoice/memo"))
            put("itemsSubtotal", numProp("Subtotal of line items before GST/discount/previous dues"))
            put("discountAmount", numProp("Trade/cash discount subtracted (0 if none)"))
            put("gstAmount", numProp("Total GST/CGST+SGST/IGST added (0 if none)"))
            put("otherCharges", numProp("Freight, packing, delivery charges added (0 if none)"))
            put("roundOff", numProp("Round-off adjustment (0 if none)"))
            put("taxInclusive", boolProp("True if unit rates already include GST"))
            put("previousBalance", numProp("Previous carried-forward balance/dues (0 if none)"))
            put("items", JSONObject().apply {
                put("type", "ARRAY")
                put("items", itemSchema)
            })
        }

        return JSONObject().apply {
            put("type", "OBJECT")
            put("properties", rootProps)
            put("required", JSONArray(listOf("supplierName", "billNumber", "date", "totalAmount", "itemsSubtotal", "items")))
        }
    }

    internal fun buildRequestPayload(
        systemPrompt: String,
        userPrompt: String,
        encodedImages: List<String>,
        includeStrictSchema: Boolean = true,
        includeSystemInstruction: Boolean = true,
        schemaOverride: JSONObject? = null
    ): JSONObject {
        val parts = JSONArray().apply {
            put(
                JSONObject().put(
                    "text",
                    if (includeSystemInstruction) userPrompt else "$systemPrompt\n\n$userPrompt"
                )
            )
            encodedImages.forEachIndexed { idx, base64 ->
                if (encodedImages.size > 1) {
                    put(JSONObject().put("text", "Bill Page ${idx + 1} of ${encodedImages.size}:"))
                }
                put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().apply {
                            put("mimeType", "image/jpeg")
                            put("data", base64)
                        }
                    )
                )
            }
        }

        val genConfig = JSONObject().apply {
            put("temperature", 0.0)
            put("responseMimeType", "application/json")
            if (includeStrictSchema) {
                put("responseSchema", schemaOverride ?: buildBillResponseSchema())
            }
        }

        return JSONObject().apply {
            if (includeSystemInstruction) {
                put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemPrompt))
                    )
                )
            }
            put(
                "contents",
                JSONArray().put(JSONObject().put("parts", parts))
            )
            put("generationConfig", genConfig)
        }
    }

    suspend fun parseBill(
        bitmap: Bitmap,
        inventoryItems: List<Item>,
        context: Context? = null
    ): ParsedBillResult = parseBills(listOf(bitmap), inventoryItems, context, forceReverify = false)

    suspend fun parseBills(
        bitmaps: List<Bitmap>,
        inventoryItems: List<Item>,
        context: Context? = null,
        forceReverify: Boolean = false
    ): ParsedBillResult = withContext(Dispatchers.IO) {
        if (bitmaps.isEmpty()) {
            throw IllegalArgumentException("At least one bill image is required.")
        }

        val customKey = if (context != null) {
            getSavedCustomApiKey(context).trim()
                .takeIf { it.isNotBlank() && it != "MY_GEMINI_KEY" && it != "MY_GEMINI_API_KEY" }
                .orEmpty()
        } else ""
        val userJwt = if (context != null) {
            com.example.data.auth.AuthManager(context).activeAccessToken().trim()
        } else ""
        val useEdgeProxy = customKey.isBlank() && isSupabaseConfigured() && userJwt.isNotBlank()

        if (customKey.isBlank() && !useEdgeProxy) {
            throw IllegalStateException("AI Bill Scanner requires an active cloud sign-in (for Supabase Edge Proxy) or a custom Gemini API key in Scanner Settings.")
        }

        val learnedAliasesPrompt = if (context != null) BillAliasManager.formatPromptAliases(context) else ""
        val inventoryReference = buildCompactCatalogReference(inventoryItems)
        val systemPrompt = buildSystemInstruction(learnedAliasesPrompt, inventoryReference)
        val encodedImages = bitmaps.map { bitmapToBase64(it) }
        val aliases = if (context != null) BillAliasManager.getAliases(context) else emptyMap()

        val pass1Prompt = if (encodedImages.size == 1) {
            "Extract all header fields, taxes/discounts/dues, and every line item accurately from this bill image. Verify each row's qty × rate = amount and verify the subtotal against the printed total."
        } else {
            "This bill spans ${encodedImages.size} pages. Combine all line items across every page in reading order without duplicating overlapping rows, and extract the overall bill totals/GST/discounts/previous dues accurately."
        }

        val pass1Raw = executeGeminiWithSchemaFallback(
            systemPrompt = systemPrompt,
            userPrompt = pass1Prompt,
            encodedImages = encodedImages,
            customKey = customKey,
            userJwt = userJwt
        )

        val pass1Result = parseBillJsonResponse(
            responseJsonText = pass1Raw,
            inventoryItems = inventoryItems,
            aliases = aliases,
            verificationPasses = 1
        )

        val shouldVerifyPass2 = forceReverify || pass1Result.hasMathDiscrepancy
        if (!shouldVerifyPass2 || pass1Result.items.isEmpty()) {
            return@withContext pass1Result
        }

        // Targeted Pass 2 self-verification: feed discrepancies + original image(s) back to Gemini
        return@withContext try {
            val discrepancyDetails = buildDiscrepancyPrompt(pass1Result, pass1Raw)
            val pass2Raw = executeGeminiWithSchemaFallback(
                systemPrompt = systemPrompt,
                userPrompt = discrepancyDetails,
                encodedImages = encodedImages,
                customKey = customKey,
                userJwt = userJwt
            )
            val pass2Result = parseBillJsonResponse(
                responseJsonText = pass2Raw,
                inventoryItems = inventoryItems,
                aliases = aliases,
                verificationPasses = 2
            )

            if (pass2Result.items.isNotEmpty() &&
                errorScore(pass2Result) <= errorScore(pass1Result)
            ) {
                pass2Result
            } else {
                pass1Result.copy(verificationPasses = 2)
            }
        } catch (e: Exception) {
            android.util.Log.w("GeminiBillScanner", "Pass 2 verification skipped after error: ${e.message}")
            pass1Result
        }
    }

    internal fun buildHardwareResponseSchema(): JSONObject {
        fun strProp(desc: String) = JSONObject().put("type", "STRING").put("description", desc)
        fun numProp(desc: String) = JSONObject().put("type", "NUMBER").put("description", desc)

        val props = JSONObject().apply {
            put("name", strProp("Clean canonical hardware/paint product name, including shade or variant if printed"))
            put("code", strProp("Model number, SKU, part code, or paint shade code (empty if not printed)"))
            put("barcode", strProp("Numeric EAN-13/UPC/GTIN barcode digits printed below barcode lines (empty if none)"))
            put("type", strProp("Store category: Paints, Hardware, Electrical, Plumbing, Sanitary, Fasteners, Tools, Adhesives, or General"))
            put("brand", strProp("Manufacturer brand name, e.g. Asian Paints, Berger, Havells, Finolex, Bosch, Godrej"))
            put("size", strProp("Pack size, weight, volume, or dimension such as 1L, 500ml, 35mm, 2 inch, 16A, 15m"))
            put("unit", strProp("Selling base unit: pcs, can, ltr, kg, box, pack, m, set, pair, roll, sheet"))
            put("mrp", numProp("Printed MRP in INR (0 if not printed)"))
            put("cost", numProp("Wholesale/trade purchase price per base unit if printed (0 if unknown)"))
            put("price", numProp("Suggested retail selling price per base unit (usually MRP or discounted MRP; 0 if unknown)"))
            put("secondaryUnit", strProp("Bulk carton/box/outer packaging unit if printed, e.g. box, carton, pack (empty if single item)"))
            put("conversionFactor", numProp("Count of base units inside 1 bulk carton/box if stated (e.g. '12 pcs / box' -> 12; default 1)"))
            put("aliases", strProp("Pipe-separated '|' shorthand aliases or paint shade variations for fast shop lookup"))
            put("notes", strProp("Brief summary of hardware specifications read from the scanned label/packaging"))
        }

        return JSONObject().apply {
            put("type", "OBJECT")
            put("properties", props)
            put("required", JSONArray(listOf("name", "type", "brand", "size", "unit")))
        }
    }

    suspend fun parseHardwareDetails(
        bitmaps: List<Bitmap>,
        inventoryItems: List<Item>,
        context: Context? = null
    ): ParsedHardwareDetails = withContext(Dispatchers.IO) {
        if (bitmaps.isEmpty()) {
            throw IllegalArgumentException("At least one product/label image is required.")
        }

        val customKey = if (context != null) {
            getSavedCustomApiKey(context).trim()
                .takeIf { it.isNotBlank() && it != "MY_GEMINI_KEY" && it != "MY_GEMINI_API_KEY" }
                .orEmpty()
        } else ""
        val userJwt = if (context != null) {
            com.example.data.auth.AuthManager(context).activeAccessToken().trim()
        } else ""
        val useEdgeProxy = customKey.isBlank() && isSupabaseConfigured() && userJwt.isNotBlank()

        if (customKey.isBlank() && !useEdgeProxy) {
            throw IllegalStateException("Smart Hardware Scan requires an active cloud sign-in or a custom Gemini API key in Scanner Settings.")
        }

        val existingTypes = inventoryItems.map { it.type.trim() }.filter { it.isNotBlank() }.distinct().take(25).joinToString(", ")
        val existingBrands = inventoryItems.map { it.brand.trim() }.filter { it.isNotBlank() }.distinct().take(25).joinToString(", ")

        val systemPrompt = """
You are an expert product-cataloging OCR assistant for Indian hardware, paint, electrical, plumbing, sanitary, and tool retail stores.
Inspect all provided cropped document/label image(s) (front packaging, MRP sticker, technical spec box, barcode tag, or catalog sheet).
Extract clean, accurate hardware item metadata matching the store's naming conventions.
Prefer existing store categories when appropriate: [$existingTypes]
Known store brands for consistent spelling: [$existingBrands]
Rules:
- Read MRP carefully (e.g. "M.R.P. ₹ 450.00 (Incl. of all taxes)" -> mrp = 450.0, price = 450.0).
- Read net quantity/size accurately (e.g. "Net Vol 1L", "500 ml", "Size: 65 mm", "32A 240V", "25 mm x 3 m").
- Detect bulk packaging counts (e.g. "Contents: 12 Nos", "Pack of 10", "1 Box = 24 Pcs") -> set secondaryUnit = "box" (or "pack") and conversionFactor = 12 (or 10 / 24).
- Include exact EAN/UPC numeric barcode if printed under bars, and model/part/shade code in `code`.
- Suggest 2-3 handy shop search aliases separated by '|' in `aliases` (e.g. "phirozi|firozi|turquoise 1l").
""".trimIndent()

        val encodedImages = bitmaps.map { bitmapToBase64(it) }
        val userPrompt = if (encodedImages.size == 1) {
            "Extract all hardware item details (name, brand, model/SKU code, barcode, category, size, unit, MRP, carton conversion, and aliases) from this scanned packaging/label."
        } else {
            "Combine front & back/sticker details from these ${encodedImages.size} scanned images of the hardware product into one complete item record."
        }

        val rawJson = executeGeminiWithSchemaFallback(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            encodedImages = encodedImages,
            customKey = customKey,
            userJwt = userJwt,
            schemaOverride = buildHardwareResponseSchema()
        )
        parseHardwareJsonResponse(rawJson)
    }

    internal fun parseHardwareJsonResponse(responseJsonText: String): ParsedHardwareDetails {
        val obj = JSONObject(responseJsonText)
        val name = obj.optString("name", "").trim()
        val code = obj.optString("code", "").trim()
        val barcode = obj.optString("barcode", "").trim()
        val type = obj.optString("type", "").trim()
        val brand = obj.optString("brand", "").trim()
        val size = obj.optString("size", "").trim()
        val unit = obj.optString("unit", "pcs").ifBlank { "pcs" }.trim()
        val mrp = obj.safeDouble("mrp", 0.0).coerceAtLeast(0.0)
        val cost = obj.safeDouble("cost", 0.0).coerceAtLeast(0.0)
        val rawPrice = obj.safeDouble("price", 0.0).coerceAtLeast(0.0)
        val price = if (rawPrice > 0.0) rawPrice else mrp
        val secondaryUnit = obj.optString("secondaryUnit", "").trim()
        val conversionFactor = obj.safeDouble("conversionFactor", 1.0).let { if (it > 1.0) it else 1.0 }
        val aliases = obj.optString("aliases", "").trim()
        val notes = obj.optString("notes", "").trim()

        return ParsedHardwareDetails(
            name = name,
            code = code,
            barcode = barcode,
            type = type,
            brand = brand,
            size = size,
            unit = unit,
            mrp = mrp,
            cost = cost,
            price = price,
            secondaryUnit = secondaryUnit,
            conversionFactor = conversionFactor,
            aliases = aliases,
            notes = notes
        )
    }

    private fun executeGeminiWithSchemaFallback(
        systemPrompt: String,
        userPrompt: String,
        encodedImages: List<String>,
        customKey: String,
        userJwt: String,
        schemaOverride: JSONObject? = null
    ): String {
        val schema = schemaOverride ?: buildBillResponseSchema()
        return try {
            val strictPayload = buildRequestPayload(
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                encodedImages = encodedImages,
                includeStrictSchema = true,
                includeSystemInstruction = true,
                schemaOverride = schema
            )
            extractResponseJsonText(dispatchRequest(strictPayload, customKey, userJwt))
        } catch (e: Exception) {
            val msg = (e.message ?: "").lowercase(Locale.ROOT)
            val isSchemaOrInstructionReject =
                msg.contains("400") &&
                    (msg.contains("responseschema") ||
                        msg.contains("systeminstruction") ||
                        msg.contains("unknown name") ||
                        msg.contains("schema"))
            if (!isSchemaOrInstructionReject) throw e

            val compatPayload = buildRequestPayload(
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                encodedImages = encodedImages,
                includeStrictSchema = false,
                includeSystemInstruction = false,
                schemaOverride = schema
            )
            extractResponseJsonText(dispatchRequest(compatPayload, customKey, userJwt))
        }
    }

    private fun dispatchRequest(
        requestJson: JSONObject,
        customKey: String,
        userJwt: String
    ): String {
        val candidateModels = listOf(
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite"
        )
        var lastException: Exception? = null
        var responseStr: String? = null
        val http = activeClient()

        if (customKey.isNotBlank()) {
            for (modelName in candidateModels) {
                try {
                    val url = buildGenerateContentUrl(modelName)
                    val body = requestJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                    val request = Request.Builder()
                        .url(url)
                        .header("x-goog-api-key", customKey)
                        .post(body)
                        .build()

                    http.newCall(request).execute().use { response ->
                        val bodyStr = response.body?.string()
                        if (response.isSuccessful && !bodyStr.isNullOrBlank()) {
                            responseStr = bodyStr
                        } else {
                            val friendlyError = try {
                                val errObj = JSONObject(bodyStr ?: "").optJSONObject("error")
                                errObj?.optString("message") ?: bodyStr
                            } catch (e: Exception) {
                                android.util.Log.d("GeminiBillScanner", "Failed to parse Gemini error JSON: ${e.message}")
                                bodyStr
                            }
                            lastException = Exception("Gemini ($modelName) failed (${response.code}): $friendlyError")
                        }
                    }
                    if (responseStr != null) break
                } catch (e: Exception) {
                    lastException = e
                }
            }
        } else {
            val baseUrl = BuildConfig.SUPABASE_URL.trim().trim('"', '\'').trimEnd('/')
            val apiKey = BuildConfig.SUPABASE_KEY.trim().trim('"', '\'')
            val proxyPayload = JSONObject().apply {
                put("models", JSONArray(candidateModels))
                put("requestBody", requestJson)
            }
            val request = Request.Builder()
                .url(buildEdgeProxyUrl(baseUrl))
                .header("apikey", apiKey)
                .header("Authorization", "Bearer $userJwt")
                .header("Content-Type", "application/json")
                .post(proxyPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                http.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string()
                    if (response.isSuccessful && !bodyStr.isNullOrBlank()) {
                        responseStr = bodyStr
                    } else {
                        val friendlyError = try {
                            val errObj = JSONObject(bodyStr ?: "")
                            errObj.optJSONObject("error")?.optString("message")
                                ?: errObj.optString("error").takeIf { it.isNotBlank() }
                                ?: errObj.optString("message").takeIf { it.isNotBlank() }
                                ?: bodyStr
                        } catch (_: Exception) {
                            bodyStr
                        }
                        lastException = Exception("Gemini Edge Proxy failed (${response.code}): $friendlyError")
                    }
                }
            } catch (e: Exception) {
                lastException = e
            }
        }

        return responseStr ?: throw (lastException ?: Exception("Failed to get response from Gemini vision service."))
    }

    private fun extractResponseJsonText(responseStr: String): String {
        val root = JSONObject(responseStr)
        val candidates = root.optJSONArray("candidates") ?: throw Exception("No candidates in Gemini response.")
        val firstCandidate = candidates.optJSONObject(0) ?: throw Exception("Empty candidates list.")
        val content = firstCandidate.optJSONObject("content") ?: throw Exception("No content object.")
        val parts = content.optJSONArray("parts") ?: throw Exception("No parts array.")

        val textBuilder = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val partText = part.optString("text", "")
            if (partText.isNotBlank()) {
                textBuilder.append(partText)
            }
        }
        val text = if (textBuilder.isNotEmpty()) textBuilder.toString() else parts.optJSONObject(0)?.optString("text", "") ?: ""
        val trimmedText = text.trim()
        val withoutFences = if (trimmedText.startsWith("```")) {
            trimmedText.substringAfter("\n").substringBeforeLast("```").trim()
        } else {
            trimmedText
        }
        val firstBrace = withoutFences.indexOf('{')
        val lastBrace = withoutFences.lastIndexOf('}')
        return if (firstBrace != -1 && lastBrace != -1 && lastBrace > firstBrace) {
            withoutFences.substring(firstBrace, lastBrace + 1)
        } else {
            withoutFences
        }
    }

    private fun JSONObject.safeDouble(key: String, default: Double = 0.0): Double {
        if (!has(key) || isNull(key)) return default
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN() || v.isInfinite()) default else v
    }

    internal fun parseBillJsonResponse(
        responseJsonText: String,
        inventoryItems: List<Item>,
        aliases: Map<String, String> = emptyMap(),
        verificationPasses: Int = 1
    ): ParsedBillResult {
        val billObj = JSONObject(responseJsonText)
        val supplierName = billObj.optString("supplierName", "").trim()
        val billNumber = billObj.optString("billNumber", "").trim()
        val date = billObj.optString("date", "").trim()
        val totalAmount = billObj.safeDouble("totalAmount", 0.0)
        val rawItemsSubtotal = billObj.safeDouble("itemsSubtotal", -1.0)
        val previousBalance = billObj.safeDouble("previousBalance", 0.0)
        val discountAmount = abs(billObj.safeDouble("discountAmount", 0.0))
        val gstAmount = billObj.safeDouble("gstAmount", 0.0).coerceAtLeast(0.0)
        val otherCharges = billObj.safeDouble("otherCharges", 0.0)
        val roundOff = billObj.safeDouble("roundOff", 0.0)
        val taxInclusive = billObj.optBoolean("taxInclusive", false)

        val itemsArray = billObj.optJSONArray("items") ?: JSONArray()
        val billItems = mutableListOf<ParsedBillItem>()

        for (i in 0 until itemsArray.length()) {
            val itemObj = itemsArray.optJSONObject(i) ?: continue
            val rawParticulars = itemObj.optString("rawParticulars", "")
                .ifBlank { itemObj.optString("particulars", "") }
                .trim()
            val aiParticulars = itemObj.optString("particulars", rawParticulars).trim()
            val cleanedParticulars = if (aliases.isNotEmpty()) {
                BillAliasManager.applyAliases(aiParticulars, aliases)
            } else {
                aiParticulars
            }

            val quantity = itemObj.safeDouble("quantity", 1.0)
            val rate = itemObj.safeDouble("rate", 0.0)
            val reportedAmount = itemObj.safeDouble("amount", quantity * rate)
            val calcAmount = quantity * rate
            val lineTol = max(1.0, max(reportedAmount, calcAmount) * 0.02)
            val lineMismatch = reportedAmount > 0.0 && abs(calcAmount - reportedAmount) > lineTol

            val packSize = itemObj.optString("packSize", "").trim()
            val unit = itemObj.optString("unit", "pcs").ifBlank { "pcs" }.trim()
            val category = itemObj.optString("category", "").trim()
            val brand = itemObj.optString("brand", "").trim()
            val skuCode = itemObj.optString("skuCode", "").trim()
            val suggestedMatchName = itemObj.optString("matchedItemName", "").trim()

            // Verify AI suggestion doesn't violate pack-size constraints before blindly accepting
            val candidateByAi = if (suggestedMatchName.isNotBlank()) {
                inventoryItems.firstOrNull { it.name.trim().equals(suggestedMatchName, ignoreCase = true) }
            } else null
            val aiMatchSizeConflict = candidateByAi != null &&
                hasConflictingPackSize(cleanedParticulars, packSize, candidateByAi)

            val matched = if (candidateByAi != null && !aiMatchSizeConflict) {
                candidateByAi
            } else {
                findBestMatchingInventoryItem(cleanedParticulars, packSize, inventoryItems)
            }

            val confidence = when {
                lineMismatch -> "low"
                matched != null && (matched.name.equals(cleanedParticulars, true) || (candidateByAi != null && !aiMatchSizeConflict)) -> "high"
                matched != null -> "medium"
                else -> "new"
            }

            billItems.add(
                ParsedBillItem(
                    particulars = cleanedParticulars,
                    quantity = quantity,
                    rate = rate,
                    amount = reportedAmount.takeIf { it > 0.0 } ?: calcAmount,
                    packSize = packSize,
                    unit = unit,
                    category = category,
                    brand = brand,
                    skuCode = skuCode,
                    matchedItem = matched,
                    confidence = confidence,
                    rawParticulars = rawParticulars,
                    reportedAmount = reportedAmount,
                    mathMismatch = lineMismatch
                )
            )
        }

        val computedItemsTotal = billItems.sumOf { it.quantity * it.rate }
        val effectiveItemsSubtotal = if (rawItemsSubtotal >= 0.0) rawItemsSubtotal else {
            if (totalAmount > 0.0 && previousBalance > 0.0 && discountAmount == 0.0 && gstAmount == 0.0) {
                (totalAmount - previousBalance).coerceAtLeast(0.0)
            } else {
                totalAmount
            }
        }

        val computedNetBeforePrev = computedItemsTotal - discountAmount + gstAmount + otherCharges + roundOff
        val expectedNetFromGrand = if (totalAmount > 0.0) (totalAmount - previousBalance).coerceAtLeast(0.0) else 0.0

        val subtotalMismatch = if (effectiveItemsSubtotal > 0.0 && billItems.isNotEmpty()) {
            val subTol = max(2.0, effectiveItemsSubtotal * 0.02)
            val directDiff = abs(computedItemsTotal - effectiveItemsSubtotal)
            val netDiff = if (expectedNetFromGrand > 0.0) abs(computedNetBeforePrev - expectedNetFromGrand) else directDiff
            directDiff > subTol && netDiff > subTol
        } else if (expectedNetFromGrand > 0.0 && billItems.isNotEmpty()) {
            val totTol = max(2.0, totalAmount * 0.02)
            abs(computedNetBeforePrev - expectedNetFromGrand) > totTol
        } else {
            false
        }

        val mismatchedRowsCount = billItems.count { it.mathMismatch }
        val hasMathDiscrepancy = subtotalMismatch || mismatchedRowsCount > 0

        val warningParts = mutableListOf<String>()
        if (mismatchedRowsCount > 0) {
            warningParts.add("$mismatchedRowsCount row(s) have Qty × Rate ≠ Line Amount")
        }
        if (subtotalMismatch) {
            val targetCompare = if (effectiveItemsSubtotal > 0.0) effectiveItemsSubtotal else expectedNetFromGrand
            val diff = computedItemsTotal - targetCompare
            val sign = if (diff >= 0) "+" else "-"
            warningParts.add("Items sum ₹${computedItemsTotal.roundToInt()} differs from bill ₹${targetCompare.roundToInt()} ($sign₹${abs(diff).roundToInt()})")
        }

        return ParsedBillResult(
            supplierName = supplierName,
            billNumber = billNumber,
            date = date,
            totalAmount = totalAmount,
            itemsSubtotal = effectiveItemsSubtotal,
            previousBalance = previousBalance,
            items = billItems,
            discountAmount = discountAmount,
            gstAmount = gstAmount,
            otherCharges = otherCharges,
            roundOff = roundOff,
            taxInclusive = taxInclusive,
            computedItemsTotal = computedItemsTotal,
            hasMathDiscrepancy = hasMathDiscrepancy,
            mathWarning = warningParts.joinToString(" • "),
            verificationPasses = verificationPasses
        )
    }

    private fun errorScore(result: ParsedBillResult): Double {
        val rowError = result.items.sumOf { item ->
            if (item.reportedAmount > 0.0) abs((item.quantity * item.rate) - item.reportedAmount) else 0.0
        }
        val subtotalError = when {
            result.itemsSubtotal > 0.0 -> abs(result.computedItemsTotal - result.itemsSubtotal)
            result.totalAmount > 0.0 -> {
                val net = result.computedItemsTotal - result.discountAmount + result.gstAmount + result.otherCharges + result.roundOff
                abs(net - (result.totalAmount - result.previousBalance))
            }
            else -> 0.0
        }
        return rowError + subtotalError
    }

    private fun buildDiscrepancyPrompt(pass1: ParsedBillResult, pass1Json: String): String {
        val sb = StringBuilder()
        sb.appendLine("ARITHMETIC VERIFICATION FAILED ON INITIAL OCR EXTRACTION.")
        sb.appendLine("Re-inspect the bill image(s) carefully digit by digit to fix misread quantities, rates, decimal points, or missing rows:")
        pass1.items.forEachIndexed { idx, item ->
            if (item.mathMismatch) {
                val calc = item.quantity * item.rate
                sb.appendLine("- Row ${idx + 1} ('${item.rawParticulars}'): qty ${item.quantity} × rate ${item.rate} = $calc, but bill amount read as ${item.reportedAmount}")
            }
        }
        if (pass1.mathWarning.isNotBlank()) {
            sb.appendLine("- Summary check: ${pass1.mathWarning}")
        }
        sb.appendLine()
        sb.appendLine("Initial extracted JSON to check & correct:")
        sb.appendLine(pass1Json)
        sb.appendLine()
        sb.appendLine("Check blurred digits (3 vs 8, 5 vs 6, 1 vs 7, 4 vs 9), 1x6 / 500x8 multipliers, missed lines, GST/discount, and return corrected JSON matching the schema.")
        return sb.toString()
    }

    internal data class NormalizedPack(val kind: String, val value: Double)

    internal fun extractPackTokens(text: String): List<NormalizedPack> {
        if (text.isBlank()) return emptyList()
        var clean = text.lowercase(Locale.ROOT)
        clean = FRACTION_HALF_REGEX.replace(clean, "0.5")
        clean = FRACTION_QUARTER_REGEX.replace(clean, "0.25")
        clean = FRACTION_THREE_QUARTER_REGEX.replace(clean, "0.75")

        val packs = mutableListOf<NormalizedPack>()
        VOL_ML_REGEX.findAll(clean).forEach { m ->
            m.groupValues[1].toDoubleOrNull()?.let { v ->
                packs.add(NormalizedPack("VOL", v))
            }
        }
        VOL_L_REGEX.findAll(clean).forEach { m ->
            m.groupValues[1].toDoubleOrNull()?.let { v ->
                // Special Indian shorthand: "500ml" is handled above; e.g. "0.5l" -> 500ml, "1l" -> 1000ml
                packs.add(NormalizedPack("VOL", v * 1000.0))
            }
        }
        WT_G_REGEX.findAll(clean).forEach { m ->
            m.groupValues[1].toDoubleOrNull()?.let { v ->
                packs.add(NormalizedPack("WT", v))
            }
        }
        WT_KG_REGEX.findAll(clean).forEach { m ->
            m.groupValues[1].toDoubleOrNull()?.let { v ->
                packs.add(NormalizedPack("WT", v * 1000.0))
            }
        }
        DIM_MM_REGEX.findAll(clean).forEach { m ->
            m.groupValues[1].toDoubleOrNull()?.let { v ->
                packs.add(NormalizedPack("MM", v))
            }
        }
        DIM_INCH_REGEX.findAll(clean).forEach { m ->
            m.groupValues[1].toDoubleOrNull()?.let { v ->
                packs.add(NormalizedPack("INCH", v))
            }
        }
        return packs.distinct()
    }

    private fun hasConflictingPackSize(particulars: String, packSize: String, item: Item): Boolean {
        val queryPacks = extractPackTokens("$particulars $packSize")
        val itemPacks = extractPackTokens("${item.name} ${item.size}")
        if (queryPacks.isEmpty() || itemPacks.isEmpty()) return false
        for (qp in queryPacks) {
            val sameKind = itemPacks.filter { it.kind == qp.kind }
            if (sameKind.isNotEmpty() && sameKind.none { abs(it.value - qp.value) < 0.01 }) {
                return true
            }
        }
        return false
    }

    internal fun findBestMatchingInventoryItem(
        particulars: String,
        packSize: String,
        items: List<Item>
    ): Item? {
        if (items.isEmpty() || particulars.isBlank()) return null
        val pClean = particulars.trim().uppercase(Locale.ROOT)
        val rawTokens = pClean.split(TOKEN_SPLIT_REGEX).filter { it.length > 1 }
        val nameTokens = rawTokens.filterNot { PACK_ONLY_TOKEN_REGEX.matches(it.lowercase(Locale.ROOT)) }
        val queryPacks = extractPackTokens("$particulars $packSize")

        var bestScore = 0
        var bestItem: Item? = null

        for (item in items) {
            var score = 0
            val nameUpper = item.name.trim().uppercase(Locale.ROOT)
            val codeUpper = item.code.trim().uppercase(Locale.ROOT)
            val barcodeUpper = item.barcode.trim().uppercase(Locale.ROOT)
            val aliasEntries = item.aliases.split(",", ";", "\n")
                .map { it.trim().uppercase(Locale.ROOT) }
                .filter { it.isNotBlank() }
            val aliasesUpper = item.aliases.uppercase(Locale.ROOT)
            val sizeUpper = item.size.uppercase(Locale.ROOT)

            if (nameUpper == pClean || codeUpper == pClean || (barcodeUpper.isNotBlank() && barcodeUpper == pClean)) {
                score += 100
            } else if (aliasEntries.any { it == pClean }) {
                score += 85
            } else if (nameUpper.contains(pClean) || (nameUpper.length >= 4 && pClean.contains(nameUpper))) {
                score += 70
            } else if (aliasesUpper.contains(pClean)) {
                score += 60
            } else {
                val searchTokens = if (nameTokens.isNotEmpty()) nameTokens else rawTokens
                val itemWords = "$nameUpper $aliasesUpper ${item.brand.uppercase(Locale.ROOT)}"
                    .split(TOKEN_SPLIT_REGEX)
                    .filter { it.length > 1 }
                var matchedTokens = 0
                for (token in searchTokens) {
                    val directHit = nameUpper.contains(token) || aliasesUpper.contains(token)
                    val fuzzyHit = !directHit && token.length >= 4 && itemWords.any { iw ->
                        iw.length >= 4 && abs(iw.length - token.length) <= 1 &&
                            ItemSearchMatcher.levenshtein(token.lowercase(Locale.ROOT), iw.lowercase(Locale.ROOT)) <= 1
                    }
                    if (directHit) {
                        score += 22
                        matchedTokens++
                    } else if (fuzzyHit) {
                        score += 14
                        matchedTokens++
                    }
                }
                if (searchTokens.isNotEmpty() && matchedTokens == searchTokens.size) {
                    score += 18
                }
            }

            // Canonical Pack-Size Awareness (rewards exact size match, penalizes wrong pack size)
            val itemPacks = extractPackTokens("${item.name} ${item.size}")
            if (queryPacks.isNotEmpty() && itemPacks.isNotEmpty()) {
                var sizeMatched = false
                var sizeConflict = false
                for (qp in queryPacks) {
                    val sameKind = itemPacks.filter { it.kind == qp.kind }
                    if (sameKind.isNotEmpty()) {
                        if (sameKind.any { abs(it.value - qp.value) < 0.01 }) {
                            sizeMatched = true
                        } else {
                            sizeConflict = true
                        }
                    }
                }
                if (sizeMatched && !sizeConflict) {
                    score += 35
                } else if (sizeConflict && !sizeMatched) {
                    score -= 45
                }
            } else if (packSize.isNotBlank() && sizeUpper.isNotBlank()) {
                val cleanPack = packSize.uppercase(Locale.ROOT).replace(" ", "")
                val cleanSize = sizeUpper.replace(" ", "")
                if (cleanSize == cleanPack || cleanSize.contains(cleanPack) || cleanPack.contains(cleanSize)) {
                    score += 25
                }
            }

            if (score > bestScore && score >= 40) {
                bestScore = score
                bestItem = item
            }
        }
        return bestItem
    }

    fun toBillRows(parsed: ParsedBillResult, allItems: List<Item>): List<BillRowData> {
        return parsed.items.mapIndexed { index, item ->
            val matched = item.matchedItem
            val finalName = matched?.name ?: item.particulars
            val currentPrice = matched?.price ?: (if (item.rate > 0) item.rate * 1.20 else 0.0)

            BillRowData(
                id = "row_${System.currentTimeMillis()}_$index",
                name = finalName,
                rate = item.rate,
                qty = item.quantity,
                type = matched?.type?.ifBlank { item.category } ?: item.category,
                brand = matched?.brand?.ifBlank { item.brand } ?: item.brand,
                size = matched?.size?.ifBlank { item.packSize } ?: item.packSize,
                unit = matched?.unit?.ifBlank { item.unit } ?: item.unit,
                matchedItem = matched,
                include = true,
                updateCost = true,
                updateStock = true,
                sellingPrice = currentPrice,
                updateSellingPrice = false,
                packSize = item.packSize,
                confidence = item.confidence,
                rawParticulars = item.rawParticulars,
                reportedAmount = item.reportedAmount,
                mathMismatch = item.mathMismatch
            )
        }
    }
}
