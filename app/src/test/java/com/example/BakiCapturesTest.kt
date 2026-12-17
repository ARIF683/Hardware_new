package com.example

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.BakiCapture
import com.example.data.remote.SupabaseClient
import com.example.ui.StockViewModel
import com.example.ui.screens.LedgerScreen
import com.example.ui.theme.StockManagerTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BakiCapturesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        java.util.concurrent.Executors.newSingleThreadExecutor().use { exec ->
            exec.submit {
                AppDatabase.getDatabase(context).clearAllTables()
            }.get()
        }
    }

    @Test
    fun `fetchBakiCaptures queries exact columns without team_id and falls back to anon key`() = runTest {
        val seenUrls = mutableListOf<String>()
        val seenAuthHeaders = mutableListOf<String>()
        val seenApiKeys = mutableListOf<String>()

        val sampleJson = """
            [
              {
                "id": 101,
                "local_entry_id": 42,
                "image_url": "http://res.cloudinary.com/demo/image/upload/v1/baki_101.jpg",
                "cloudinary_public_id": "baki_101",
                "customer_name": "Ramesh Contractor",
                "amount_rupees": 2450,
                "note": "2 bags white cement + primer",
                "is_settled": false,
                "created_at": "2026-12-16T06:30:00Z",
                "settled_at": null
              },
              {
                "id": 102,
                "local_entry_id": null,
                "image_url": "https://res.cloudinary.com/demo/image/upload/v1/baki_102.jpg",
                "cloudinary_public_id": null,
                "customer_name": "Suresh Painter",
                "amount_rupees": 800,
                "note": "",
                "is_settled": true,
                "created_at": "2026-12-15T14:15:00Z",
                "settled_at": "2026-12-16T05:00:00Z"
              }
            ]
        """.trimIndent()

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            seenUrls.add(req.url.toString())
            seenAuthHeaders.add(req.header("Authorization").orEmpty())
            seenApiKeys.add(req.header("apikey").orEmpty())

            if (req.header("Authorization") == "Bearer expired-or-scoped-jwt") {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .body("""{"message":"permission denied for table baki_captures"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sampleJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }

        val okHttp = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val client = SupabaseClient(
            baseUrl = "https://example.supabase.co",
            apiKey = "anon-key-123",
            okHttpClient = okHttp
        ).apply {
            configureAuth(accessTokenProvider = { "expired-or-scoped-jwt" })
            configureTeamProvider { "team_abc" }
        }

        val captures = client.fetchBakiCaptures(limit = 50)

        assertEquals(2, seenUrls.size)
        assertTrue(seenUrls.first().contains("/rest/v1/baki_captures?select=id,local_entry_id,image_url,cloudinary_public_id,customer_name,amount_rupees,note,is_settled,created_at,settled_at&order=created_at.desc&limit=50"))
        assertFalse(seenUrls.first().contains("team_id=eq."))
        assertEquals(listOf("Bearer expired-or-scoped-jwt", "Bearer anon-key-123"), seenAuthHeaders)
        assertEquals(listOf("anon-key-123", "anon-key-123"), seenApiKeys)

        assertEquals(2, captures.size)
        val first = captures[0]
        assertEquals(101L, first.id)
        assertEquals(42L, first.localEntryId)
        assertEquals("https://res.cloudinary.com/demo/image/upload/v1/baki_101.jpg", first.imageUrl)
        assertEquals("baki_101", first.cloudinaryPublicId)
        assertEquals("Ramesh Contractor", first.customerName)
        assertEquals(2450, first.amountRupees)
        assertEquals("2 bags white cement + primer", first.note)
        assertFalse(first.isSettled)
        assertNull(first.settledAt)

        val second = captures[1]
        assertEquals(102L, second.id)
        assertNull(second.localEntryId)
        assertNull(second.cloudinaryPublicId)
        assertTrue(second.isSettled)
        assertEquals("2026-12-16T05:00:00Z", second.settledAt)
    }

    @Test
    fun `updateBakiCaptureSettled patches baki_captures row cleanly`() = runTest {
        val patchedUrls = mutableListOf<String>()
        val patchedBodies = mutableListOf<String>()

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            patchedUrls.add(req.url.toString())
            val buf = Buffer()
            req.body?.writeTo(buf)
            patchedBodies.add(buf.readUtf8())
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(204)
                .message("No Content")
                .body("".toResponseBody("application/json".toMediaType()))
                .build()
        }

        val client = SupabaseClient(
            baseUrl = "https://example.supabase.co",
            apiKey = "anon-key-123",
            okHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()
        )

        client.updateBakiCaptureSettled(id = 101L, isSettled = true, settledAt = "2026-12-16T08:00:00Z")

        assertEquals(1, patchedUrls.size)
        assertEquals("https://example.supabase.co/rest/v1/baki_captures?id=eq.101", patchedUrls.single())
        val payload = JSONObject(patchedBodies.single())
        assertTrue(payload.getBoolean("is_settled"))
        assertEquals("2026-12-16T08:00:00Z", payload.getString("settled_at"))
    }

    @Test
    fun `deleteBakiCapture uses return representation and falls back to anon key when user jwt deletes 0 rows`() = runTest {
        val seenMethods = mutableListOf<String>()
        val seenUrls = mutableListOf<String>()
        val seenAuths = mutableListOf<String>()
        val seenPrefers = mutableListOf<String>()

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            seenMethods.add(req.method)
            seenUrls.add(req.url.toString())
            seenAuths.add(req.header("Authorization").orEmpty())
            seenPrefers.add(req.header("Prefer").orEmpty())
            if (req.header("Authorization") == "Bearer user-jwt") {
                // Simulates PostgREST silently deleting 0 rows when RLS only allows `anon`
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("[]".toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""[{"id":101}]""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }

        val client = SupabaseClient(
            baseUrl = "https://example.supabase.co",
            apiKey = "anon-key-123",
            okHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()
        ).apply {
            configureAuth(accessTokenProvider = { "user-jwt" })
            configureTeamProvider { "team_abc" }
        }

        client.deleteBakiCapture(id = 101L)

        assertEquals(listOf("DELETE", "DELETE"), seenMethods)
        assertEquals(listOf("return=representation", "return=representation"), seenPrefers)
        assertEquals(
            listOf(
                "https://example.supabase.co/rest/v1/baki_captures?id=eq.101",
                "https://example.supabase.co/rest/v1/baki_captures?id=eq.101"
            ),
            seenUrls
        )
        assertEquals(listOf("Bearer user-jwt", "Bearer anon-key-123"), seenAuths)
    }

    @Test
    fun `deleteBakiCapture throws when RLS silently blocks delete and row still exists in DB`() = runTest {
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            if (req.method == "DELETE") {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("[]".toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                // Verification GET confirms the row is still in Supabase
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""[{"id":101}]""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }

        val client = SupabaseClient(
            baseUrl = "https://example.supabase.co",
            apiKey = "anon-key-123",
            okHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()
        ).apply {
            configureAuth(accessTokenProvider = { "user-jwt" })
        }

        var caught: Throwable? = null
        try {
            client.deleteBakiCapture(id = 101L)
        } catch (e: Throwable) {
            caught = e
        }
        assertTrue("Expected IOException when RLS blocks delete", caught is java.io.IOException)
        assertTrue(caught?.message.orEmpty().contains("RLS", ignoreCase = true))
    }

    @Test
    fun `appDatabase migration 9 to 10 creates baki_captures table cleanly`() {
        val dbName = "baki_migration_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val rawHelper = object : SQLiteOpenHelper(context, dbName, null, 9) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS items (id TEXT PRIMARY KEY NOT NULL)")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        val writable = rawHelper.writableDatabase
        writable.close()

        val supportConfig = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(10) {
                override fun onCreate(db: SupportSQLiteDatabase) {}
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    AppDatabase.MIGRATION_9_10.migrate(db)
                }
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(supportConfig)
        val migratedDb = helper.writableDatabase
        migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='baki_captures'").use { cursor ->
            assertTrue("MIGRATION_9_10 must create baki_captures table", cursor.moveToFirst())
        }
        migratedDb.close()
        File(dbFile.path).delete()
    }

    @Test
    fun `khataScreen displays Baki Captures tab, filters captures, and opens uncropped zoom viewer`() {
        runBlocking {
            AppDatabase.getDatabase(context).bakiCaptureDao().insertAll(
                listOf(
                    BakiCapture(
                        id = 501L,
                        localEntryId = 11L,
                        imageUrl = "https://res.cloudinary.com/demo/image/upload/v1/ramesh_baki.jpg",
                        cloudinaryPublicId = "ramesh_baki",
                        customerName = "Ramesh Hardware",
                        amountRupees = 1750,
                        note = "PVC elbows & solvent",
                        isSettled = false,
                        createdAt = "2026-12-16T06:00:00Z",
                        settledAt = null
                    ),
                    BakiCapture(
                        id = 502L,
                        localEntryId = 12L,
                        imageUrl = "https://res.cloudinary.com/demo/image/upload/v1/aman_baki.jpg",
                        cloudinaryPublicId = "aman_baki",
                        customerName = "Aman Plumber",
                        amountRupees = 600,
                        note = "Paid cash evening",
                        isSettled = true,
                        createdAt = "2026-12-15T11:30:00Z",
                        settledAt = "2026-12-16T04:00:00Z"
                    )
                )
            )
        }

        val viewModel = StockViewModel(context)

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                LedgerScreen(viewModel = viewModel)
            }
        }

        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("khata_baki_captures_tab").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("khata_ledger_lazy_column")
            .performScrollToNode(hasTestTag("baki_capture_card_501"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("baki_capture_card_501").assertIsDisplayed()
        composeRule.onNodeWithText("Ramesh Hardware").assertIsDisplayed()
        composeRule.onNodeWithTag("baki_capture_amount_501").assertIsDisplayed()

        // Filter to Settled captures only
        composeRule.onNodeWithTag("khata_ledger_lazy_column")
            .performScrollToNode(hasTestTag("khata_baki_filter_settled"))
        composeRule.onNodeWithTag("khata_baki_filter_settled").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("baki_capture_card_501").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("khata_ledger_lazy_column")
            .performScrollToNode(hasTestTag("baki_capture_card_502"))
        composeRule.onNodeWithTag("baki_capture_card_502").assertIsDisplayed()

        // Switch back to All and verify search + uncropped photo zoom dialog
        composeRule.onNodeWithTag("khata_ledger_lazy_column")
            .performScrollToNode(hasTestTag("khata_baki_filter_all"))
        composeRule.onNodeWithTag("khata_baki_filter_all").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("khata_ledger_lazy_column")
            .performScrollToNode(hasTestTag("khata_search_input"))
        composeRule.onNodeWithTag("khata_search_input").performTextReplacement("PVC")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("khata_ledger_lazy_column")
            .performScrollToNode(hasTestTag("baki_capture_card_501"))
        composeRule.onNodeWithTag("baki_capture_card_501").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("baki_capture_card_502").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("baki_capture_image_501").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("khata_full_raw_bill_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("khata_full_raw_bill_close").performClick()
        composeRule.waitForIdle()

        // Verify delete button opens confirmation dialog and can be cancelled safely
        composeRule.onNodeWithTag("baki_capture_delete_501").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("khata_baki_delete_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("khata_baki_delete_confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("khata_baki_delete_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("khata_baki_delete_dialog").fetchSemanticsNodes().size)
    }
}
