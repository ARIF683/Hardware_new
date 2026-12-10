package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.DailyCashflowRecord
import com.example.ui.StockViewModel
import com.example.ui.screens.AddEditCashflowDialog
import com.example.ui.screens.TransactionsScreen
import com.example.ui.theme.StockManagerTheme
import com.example.util.CashflowMetaCodec
import com.example.util.CashflowNoteMeta
import com.example.util.DateTimeHelper
import com.example.util.XlsExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CashflowBillPhotoTest {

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
    fun `cashflowMetaCodec round-trips note and bill photo URL cleanly`() {
        val plain = CashflowMetaCodec.encode(CashflowNoteMeta(cleanNote = "Cash counter slip", billPhotoUrl = ""))
        assertEquals("Cash counter slip", plain)
        assertEquals("", CashflowMetaCodec.billPhotoUrl(plain))

        val encoded = CashflowMetaCodec.encode(
            CashflowNoteMeta(
                cleanNote = "Paid supplier for putty",
                billPhotoUrl = "https://res.cloudinary.com/demo/image/upload/v1/raw_expense_bill.jpg"
            )
        )
        val parsed = CashflowMetaCodec.parse(encoded)
        assertEquals("Paid supplier for putty", parsed.cleanNote)
        assertEquals("https://res.cloudinary.com/demo/image/upload/v1/raw_expense_bill.jpg", parsed.billPhotoUrl)

        val photoOnly = CashflowMetaCodec.encode(
            CashflowNoteMeta(
                cleanNote = "",
                billPhotoUrl = "file:///data/user/0/com.example/files/khata_raw_bills/bill.jpg"
            )
        )
        val parsedPhotoOnly = CashflowMetaCodec.parse(photoOnly)
        assertEquals("", parsedPhotoOnly.cleanNote)
        assertEquals("file:///data/user/0/com.example/files/khata_raw_bills/bill.jpg", parsedPhotoOnly.billPhotoUrl)
    }

    @Test
    fun `addEditCashflowDialog displays gallery and camera upload buttons and preserves attached bill photo`() {
        var savedNote = ""
        val existing = DailyCashflowRecord(
            id = "cf-exp-1",
            type = "EXPENSE",
            amount = 1850.0,
            title = "Berger Primer Cans",
            category = "Product Purchase (No GST)",
            paymentMode = "UPI",
            date = "2026-12-10",
            note = CashflowMetaCodec.encode(
                CashflowNoteMeta(
                    cleanNote = "Wholesale slip #42",
                    billPhotoUrl = "https://example.com/expense_bill.jpg"
                )
            ),
            createdAt = "2026-12-10T10:00:00Z"
        )

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                AddEditCashflowDialog(
                    recordToEdit = existing,
                    initialType = "EXPENSE",
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _, note -> savedNote = note }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_cashflow_bill_photo_picker").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cashflow_entry_bill_photo_preview").assertIsDisplayed()
        composeRule.onNodeWithText("Uploaded as-is without cropping").assertIsDisplayed()
        composeRule.onNodeWithTag("cashflow_bill_photo_gallery_button").assertIsDisplayed()
        composeRule.onNodeWithTag("cashflow_bill_photo_camera_button").assertIsDisplayed()

        composeRule.onNodeWithTag("dialog_save_cashflow_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val savedMeta = CashflowMetaCodec.parse(savedNote)
        assertEquals("Wholesale slip #42", savedMeta.cleanNote)
        assertEquals("https://example.com/expense_bill.jpg", savedMeta.billPhotoUrl)
    }

    @Test
    fun `addEditCashflowDialog shows Sale Bill Photo uploader and allows removing attached photo`() {
        var savedNote = ""
        val existingSale = DailyCashflowRecord(
            id = "cf-sale-1",
            type = "SALE",
            amount = 4200.0,
            title = "Counter Sale",
            category = "Counter Sale",
            paymentMode = "Cash",
            date = "2026-12-10",
            note = CashflowMetaCodec.encode(
                CashflowNoteMeta(
                    cleanNote = "Receipt attached",
                    billPhotoUrl = "https://example.com/sale_bill.jpg"
                )
            ),
            createdAt = "2026-12-10T11:00:00Z"
        )

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                AddEditCashflowDialog(
                    recordToEdit = existingSale,
                    initialType = "SALE",
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _, note -> savedNote = note }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sale Bill Photo Attached").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cashflow_bill_photo_remove_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dialog_save_cashflow_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("Receipt attached", savedNote)
        assertEquals("", CashflowMetaCodec.billPhotoUrl(savedNote))
    }

    @Test
    fun `transactionsScreen renders uncropped bill photo thumbnail for sales and expenses and opens full viewer`() {
        val db = AppDatabase.getDatabase(context)
        val today = DateTimeHelper.localDateKey()
        runBlocking(Dispatchers.IO) {
            db.dailyCashflowDao().insertAll(
                listOf(
                    DailyCashflowRecord(
                        id = "cf-sale-photo",
                        type = "SALE",
                        amount = 3150.0,
                        title = "Counter Paint Sale",
                        category = "Counter Sale",
                        paymentMode = "UPI",
                        date = today,
                        note = CashflowMetaCodec.encode(
                            CashflowNoteMeta(
                                cleanNote = "Customer parchi",
                                billPhotoUrl = "https://example.com/sale_uncropped.jpg"
                            )
                        ),
                        createdAt = "2026-12-10T09:00:00Z"
                    ),
                    DailyCashflowRecord(
                        id = "cf-exp-photo",
                        type = "EXPENSE",
                        amount = 1490.0,
                        title = "Hardware Purchase",
                        category = "Product Purchase (No GST)",
                        paymentMode = "Cash",
                        date = today,
                        note = CashflowMetaCodec.encode(
                            CashflowNoteMeta(
                                cleanNote = "Supplier slip",
                                billPhotoUrl = "https://example.com/expense_uncropped.jpg"
                            )
                        ),
                        createdAt = "2026-12-10T10:00:00Z"
                    )
                )
            )
        }
        val vm = StockViewModel(context)

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                TransactionsScreen(viewModel = vm, isEmbeddedInHub = true)
            }
        }

        composeRule.waitUntil(timeoutMillis = 6000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.allDailyCashflow.value.size >= 2
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_cashflow_list")
            .performScrollToNode(hasTestTag("cashflow_bill_thumbnail_cf-exp-photo"))
        composeRule.waitForIdle()

        // Metadata JSON marker must never leak in the UI
        assertTrue(composeRule.onAllNodesWithText("||CFMETA:", substring = true).fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("cashflow_bill_thumbnail_cf-exp-photo").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("khata_full_raw_bill_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("khata_full_raw_bill_image").assertIsDisplayed()
        composeRule.onNodeWithTag("khata_full_raw_bill_close").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("khata_full_raw_bill_dialog").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `xlsExporter strips CFMETA marker and exports bill photo url cleanly`() {
        val xml = XlsExporter.buildTransactionsWorkbookXml(
            cashflow = listOf(
                DailyCashflowRecord(
                    id = "cf-xls-1",
                    type = "EXPENSE",
                    amount = 750.0,
                    title = "Fastener Lot",
                    category = "Product Purchase (No GST)",
                    date = "2026-12-10",
                    note = CashflowMetaCodec.encode(
                        CashflowNoteMeta(
                            cleanNote = "Cash slip #9",
                            billPhotoUrl = "https://example.com/slip9.jpg"
                        )
                    ),
                    createdAt = "2026-12-10T10:00:00Z"
                )
            ),
            stockMovements = emptyList()
        )

        assertFalse(xml.contains("||CFMETA:"))
        assertTrue(xml.contains("Cash slip #9"))
        assertTrue(xml.contains("https://example.com/slip9.jpg"))
    }
}
