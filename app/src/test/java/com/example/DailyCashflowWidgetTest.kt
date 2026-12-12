package com.example

import android.app.Application
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.DailyCashflowRecord
import com.example.ui.theme.StockManagerTheme
import com.example.widget.DailyCashflowWidgetProvider
import com.example.widget.TodayCashflowSummary
import com.example.widget.WidgetQuickCashflowActivity
import com.example.widget.WidgetQuickCashflowOverlayScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DailyCashflowWidgetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Application
    private val fixedMillis = 1765458000000L // 2025-12-11
    private val todayKey: String
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(fixedMillis))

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
    fun `computeTodaySummary aggregates only today entries and formats INR`() {
        val records = listOf(
            DailyCashflowRecord("1", "SALE", 2500.0, "Counter Sale", "Counter Sale", "Cash", todayKey, "", ""),
            DailyCashflowRecord("2", "SALE", 1500.5, "Paint", "Retail", "UPI", "${todayKey}T10:30:00Z", "", ""),
            DailyCashflowRecord("3", "EXPENSE", 800.0, "Purchase", "Product Purchase (No GST)", "Cash", todayKey, "", ""),
            DailyCashflowRecord("4", "SALE", 9999.0, "Old Sale", "Counter Sale", "Cash", "2020-01-01", "", "")
        )

        val summary = DailyCashflowWidgetProvider.computeTodaySummary(records, fixedMillis)
        assertEquals(4000.5, summary.totalSales, 0.001)
        assertEquals(800.0, summary.totalExpenses, 0.001)
        assertEquals(3200.5, summary.net, 0.001)
        assertEquals(2, summary.salesCount)
        assertEquals(1, summary.expenseCount)

        assertEquals("₹1,25,400", DailyCashflowWidgetProvider.formatWidgetInr(125400.0))
        assertEquals("+₹4,500", DailyCashflowWidgetProvider.formatWidgetInr(4500.0, signed = true))
        assertEquals("-₹850", DailyCashflowWidgetProvider.formatWidgetInr(-850.0, signed = true))
    }

    @Test
    fun `buildRemoteViews renders today sales, expenses, counts, and signed net`() {
        val records = listOf(
            DailyCashflowRecord("1", "SALE", 3200.0, "Counter Sale", "Counter Sale", "Cash", todayKey, "", ""),
            DailyCashflowRecord("2", "EXPENSE", 1200.0, "Stock", "Product Purchase (No GST)", "Cash", todayKey, "", "")
        )

        val remoteViews = DailyCashflowWidgetProvider.buildRemoteViews(context, records, fixedMillis)
        assertNotNull(remoteViews)

        val inflated = remoteViews.apply(context, FrameLayout(context))
        assertEquals("₹3,200", inflated.findViewById<TextView>(R.id.widget_cashflow_sales_amount).text.toString())
        assertEquals("₹1,200", inflated.findViewById<TextView>(R.id.widget_cashflow_expense_amount).text.toString())
        assertEquals("1 entry", inflated.findViewById<TextView>(R.id.widget_cashflow_sales_count).text.toString())
        assertEquals("1 entry", inflated.findViewById<TextView>(R.id.widget_cashflow_expense_count).text.toString())
        assertEquals("Net +₹2,000", inflated.findViewById<TextView>(R.id.widget_cashflow_net_badge).text.toString())
    }

    @Test
    fun `saveQuickCashflowRecord stores record locally and enqueues cloud sync`() {
        val record = WidgetQuickCashflowActivity.buildCashflowRecord(
            type = "EXPENSE",
            amount = 750.0,
            category = "",
            paymentMode = "UPI",
            note = "Birla putty bag",
            nowMillis = fixedMillis
        )
        assertEquals("EXPENSE", record.type)
        assertEquals(WidgetQuickCashflowActivity.DEFAULT_EXPENSE_CATEGORY, record.category)
        assertEquals("Birla putty bag", record.title)

        runBlocking(Dispatchers.IO) {
            WidgetQuickCashflowActivity.saveQuickCashflowRecord(context, record, fixedMillis)
            val db = AppDatabase.getDatabase(context)
            val saved = db.dailyCashflowDao().getAllCashflowList()
            val queue = db.syncQueueDao().getAll()
            assertEquals(1, saved.size)
            assertEquals(750.0, saved.first().amount, 0.001)
            assertTrue(queue.any { it.type == "upsertCashflow" && it.payloadJson.contains(record.id) })
        }
    }

    @Test
    fun `overlay defaults expense to Product Purchase No GST and submits quick amount`() {
        var savedRecord: DailyCashflowRecord? = null
        val summary = TodayCashflowSummary(
            dateKey = todayKey,
            displayDate = "11 Dec",
            totalSales = 1500.0,
            totalExpenses = 400.0,
            salesCount = 1,
            expenseCount = 1
        )

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                WidgetQuickCashflowOverlayScreen(
                    initialType = "EXPENSE",
                    todaySummary = summary,
                    onSave = { savedRecord = it },
                    onOpenHistory = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("widget_cashflow_quick_amount_500").performClick()
        composeRule.onNodeWithTag("widget_cashflow_quick_amount_100").performClick()
        composeRule.onNodeWithTag("widget_cashflow_mode_UPI").performScrollTo().performClick()
        composeRule.onNodeWithTag("widget_cashflow_note_input").performScrollTo().performTextInput("Hardware bolts")
        composeRule.onNodeWithTag("widget_cashflow_save_button").performScrollTo().performClick()

        val result = savedRecord
        assertNotNull(result)
        assertEquals("EXPENSE", result!!.type)
        assertEquals(600.0, result.amount, 0.001)
        assertEquals("Product Purchase (No GST)", result.category)
        assertEquals("UPI", result.paymentMode)
        assertEquals("Hardware bolts", result.note)
    }

    @Test
    fun `overlay switches between Sale and Expense and validates empty amount`() {
        var savedRecord: DailyCashflowRecord? = null
        val summary = TodayCashflowSummary(todayKey, "11 Dec", 0.0, 0.0, 0, 0)

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                WidgetQuickCashflowOverlayScreen(
                    initialType = "EXPENSE",
                    todaySummary = summary,
                    onSave = { savedRecord = it },
                    onOpenHistory = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("widget_cashflow_save_button").performScrollTo().performClick()
        composeRule.onNodeWithText("Enter an amount greater than 0").assertIsDisplayed()
        assertEquals(null, savedRecord)

        composeRule.onNodeWithTag("widget_cashflow_toggle_sale").performScrollTo().performClick()
        composeRule.onNodeWithTag("widget_cashflow_quick_amount_1000").performScrollTo().performClick()
        composeRule.onNodeWithTag("widget_cashflow_save_button").performScrollTo().performClick()

        assertNotNull(savedRecord)
        assertEquals("SALE", savedRecord!!.type)
        assertEquals("Counter Sale", savedRecord!!.category)
        assertEquals(1000.0, savedRecord!!.amount, 0.001)
    }
}
