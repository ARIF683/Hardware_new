package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.DailyCashflowRecord
import com.example.data.repository.StockRepository
import com.example.ui.StockViewModel
import com.example.ui.screens.AddEditCashflowDialog
import com.example.ui.screens.TransactionsScreen
import com.example.ui.theme.StockManagerTheme
import com.example.util.DateTimeHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DailyCashflowExpenseCategoryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        clearSingletonDb()
    }

    private fun clearSingletonDb() {
        java.util.concurrent.Executors.newSingleThreadExecutor().use { exec ->
            exec.submit {
                AppDatabase.getDatabase(context).clearAllTables()
            }.get()
        }
    }

    @Test
    fun `new expense dialog defaults to Product Purchase (No GST) instead of Shop Rent`() {
        var savedType = ""
        var savedAmount = 0.0
        var savedTitle = ""
        var savedCategory = ""

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                AddEditCashflowDialog(
                    recordToEdit = null,
                    initialType = "EXPENSE",
                    onDismiss = {},
                    onSave = { type, amount, title, category, _, _, _ ->
                        savedType = type
                        savedAmount = amount
                        savedTitle = title
                        savedCategory = category
                    }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_category_chip_Product Purchase (No GST)")
            .assertIsDisplayed()
            .assertIsSelected()

        composeRule.onNodeWithTag("dialog_cashflow_amount_field").performTextReplacement("2500")
        composeRule.onNodeWithTag("dialog_cashflow_title_field").performTextReplacement("Wholesale Hardware Lot")
        composeRule.onNodeWithTag("dialog_save_cashflow_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("EXPENSE", savedType)
        assertEquals(2500.0, savedAmount, 0.001)
        assertEquals("Wholesale Hardware Lot", savedTitle)
        assertEquals("Product Purchase (No GST)", savedCategory)
    }

    @Test
    fun `switching from Sale to Expense defaults category to Product Purchase (No GST) and leaves title intact`() {
        var savedCategory = ""
        var savedTitle = ""

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                AddEditCashflowDialog(
                    recordToEdit = null,
                    initialType = "SALE",
                    onDismiss = {},
                    onSave = { _, _, title, category, _, _, _ ->
                        savedTitle = title
                        savedCategory = category
                    }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_type_expense").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dialog_category_chip_Product Purchase (No GST)")
            .assertIsSelected()

        composeRule.onNodeWithTag("dialog_cashflow_amount_field").performTextReplacement("1200")
        composeRule.onNodeWithTag("dialog_save_cashflow_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("Product Purchase (No GST)", savedCategory)
        assertEquals("Product Purchase (No GST)", savedTitle)
    }

    @Test
    fun `repository recategorizeExpenseCategory moves Shop Rent expenses while keeping custom titles`() = runTest {
        val db = AppDatabase.getDatabase(context)
        val repo = StockRepository(context = context, database = db)

        val monthKey = "2026-12"
        db.dailyCashflowDao().insertAll(
            listOf(
                DailyCashflowRecord(
                    id = "exp-default-title",
                    type = "EXPENSE",
                    amount = 1500.0,
                    title = "Shop Rent",
                    category = "Shop Rent",
                    paymentMode = "Cash",
                    date = "$monthKey-02",
                    createdAt = "2026-12-02T10:00:00Z"
                ),
                DailyCashflowRecord(
                    id = "exp-custom-title",
                    type = "EXPENSE",
                    amount = 3200.0,
                    title = "PVC Pipes 100ft",
                    category = "Shop Rent",
                    paymentMode = "UPI",
                    date = "$monthKey-03",
                    createdAt = "2026-12-03T10:00:00Z"
                ),
                DailyCashflowRecord(
                    id = "exp-other-cat",
                    type = "EXPENSE",
                    amount = 800.0,
                    title = "Electricity Bill",
                    category = "Electricity",
                    paymentMode = "Cash",
                    date = "$monthKey-04",
                    createdAt = "2026-12-04T10:00:00Z"
                )
            )
        )

        val res = repo.recategorizeExpenseCategory(
            fromCategory = "Shop Rent",
            toCategory = "Product Purchase (No GST)",
            monthPrefix = monthKey
        )

        assertEquals(2, res.getOrThrow())

        val allAfter = db.dailyCashflowDao().getAllCashflowList().associateBy { it.id }
        assertEquals("Product Purchase (No GST)", allAfter["exp-default-title"]?.category)
        assertEquals("Product Purchase (No GST)", allAfter["exp-default-title"]?.title)
        assertEquals("Product Purchase (No GST)", allAfter["exp-custom-title"]?.category)
        assertEquals("PVC Pipes 100ft", allAfter["exp-custom-title"]?.title)
        assertEquals("Electricity", allAfter["exp-other-cat"]?.category)
    }

    @Test
    fun `transactions screen shows Shop Rent fix banner when multiple Shop Rent expenses exist`() {
        val db = AppDatabase.getDatabase(context)
        val today = DateTimeHelper.localDateKey()
        runBlocking(Dispatchers.IO) {
            db.dailyCashflowDao().insertAll(
                listOf(
                    DailyCashflowRecord(
                        id = "sr-1",
                        type = "EXPENSE",
                        amount = 1000.0,
                        title = "Putty Bags",
                        category = "Shop Rent",
                        paymentMode = "Cash",
                        date = today,
                        createdAt = "2026-12-04T08:00:00Z"
                    ),
                    DailyCashflowRecord(
                        id = "sr-2",
                        type = "EXPENSE",
                        amount = 2000.0,
                        title = "Brush Set",
                        category = "Shop Rent",
                        paymentMode = "Cash",
                        date = today,
                        createdAt = "2026-12-04T09:00:00Z"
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
            .performScrollToNode(hasTestTag("shop_rent_fix_banner"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shop_rent_fix_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("shop_rent_fix_all_button").assertIsDisplayed()
    }
}
