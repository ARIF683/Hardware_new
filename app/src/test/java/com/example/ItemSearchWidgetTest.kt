package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Item
import com.example.data.pref.AppSettingsManager
import com.example.ui.theme.StockManagerTheme
import com.example.widget.ItemSearchRemoteViewsFactory
import com.example.widget.ItemSearchWidgetProvider
import com.example.widget.WidgetFilterMode
import com.example.widget.WidgetItemSearchOverlayScreen
import com.example.widget.WidgetSearchPreferences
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ItemSearchWidgetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Application
    private lateinit var settingsManager: AppSettingsManager

    private val sampleItems = listOf(
        Item(
            id = "item-1",
            o = 0,
            name = "Asian Paints Apex Ultima",
            code = "AP-20",
            barcode = "8901111111111",
            type = "Exterior Paint",
            brand = "Asian Paints",
            size = "20 ltr",
            aliases = "apex white 20l",
            price = 4850.0,
            cost = 3950.0,
            qty = 24.0,
            low = 5.0,
            unit = "buckets",
            shelfLocation = "A1"
        ),
        Item(
            id = "item-2",
            o = 1,
            name = "Birla Wall Putty Coarse",
            code = "BW-40",
            type = "Putty",
            brand = "Birla White",
            size = "40 kg",
            aliases = "wallcare putty",
            price = 890.0,
            cost = 680.0,
            qty = 3.0,
            low = 10.0,
            unit = "bags",
            shelfLocation = "B2"
        ),
        Item(
            id = "item-3",
            o = 2,
            name = "3M Masking Tape 2 Inch",
            code = "MT-02",
            type = "Tools",
            brand = "3M",
            size = "2 inch",
            price = 95.0,
            cost = 62.0,
            qty = 0.0,
            low = 5.0,
            unit = "pcs",
            shelfLocation = "C4"
        )
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("widget_item_search_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        settingsManager = AppSettingsManager(context)
        java.util.concurrent.Executors.newSingleThreadExecutor().use { exec ->
            exec.submit {
                AppDatabase.getDatabase(context).clearAllTables()
            }.get()
        }
    }

    @Test
    fun `pinned query and recent history persist and filter matching items`() {
        WidgetSearchPreferences.setPinnedQuery(context, "20l", activatePinnedFilter = true)
        assertEquals("20l", WidgetSearchPreferences.getPinnedQuery(context))
        assertEquals(WidgetFilterMode.PINNED, WidgetSearchPreferences.getFilterMode(context))

        val pinnedMatches = WidgetSearchPreferences.filterItemsForWidget(
            items = sampleItems,
            settingsManager = settingsManager,
            filterMode = WidgetFilterMode.PINNED,
            pinnedQuery = "20l"
        )
        assertEquals(listOf("item-1"), pinnedMatches.map { it.id })

        val lowMatches = WidgetSearchPreferences.filterItemsForWidget(
            items = sampleItems,
            settingsManager = settingsManager,
            filterMode = WidgetFilterMode.LOW,
            pinnedQuery = ""
        )
        assertEquals(listOf("item-3", "item-2"), lowMatches.map { it.id })

        WidgetSearchPreferences.addRecentQuery(context, "Birla")
        WidgetSearchPreferences.addRecentQuery(context, "20l")
        WidgetSearchPreferences.addRecentQuery(context, "birla")
        assertEquals(listOf("birla", "20l"), WidgetSearchPreferences.getRecentQueries(context))

        WidgetSearchPreferences.setPinnedQuery(context, "", activatePinnedFilter = false)
        assertEquals(WidgetFilterMode.ALL, WidgetSearchPreferences.getFilterMode(context))
    }

    @Test
    fun `remote views factory loads Room items and builds rows with fillInIntent`() {
        runBlocking(Dispatchers.IO) {
            AppDatabase.getDatabase(context).itemDao().insertAll(sampleItems)
        }

        val factory = ItemSearchRemoteViewsFactory(context)
        factory.onCreate()
        assertEquals(3, factory.count)

        val firstRow = factory.getViewAt(0)
        assertNotNull(firstRow)

        val rowView = firstRow.apply(context, android.widget.FrameLayout(context))
        val priceText = rowView.findViewById<android.widget.TextView>(R.id.widget_row_price).text.toString()
        assertEquals("Cost ₹3,950", priceText)
        assertTrue(!priceText.contains("4,850"))

        val meta = ItemSearchRemoteViewsFactory.buildMetaSummary(sampleItems.first())
        assertTrue(meta.contains("AP-20"))
        assertTrue(meta.contains("Shelf A1"))

        WidgetSearchPreferences.setFilterMode(context, WidgetFilterMode.LOW)
        factory.onDataSetChanged()
        assertEquals(2, factory.count)
        assertEquals("item-3".hashCode().toLong(), factory.getItemId(0))
    }

    @Test
    fun `provider handles filter broadcast and builds RemoteViews`() {
        WidgetSearchPreferences.setPinnedQuery(context, "Putty", activatePinnedFilter = false)
        val views = ItemSearchWidgetProvider.buildRemoteViews(
            context = context,
            appWidgetId = 42,
            allItems = sampleItems,
            settingsManager = settingsManager
        )
        assertNotNull(views)

        val provider = ItemSearchWidgetProvider()
        provider.onReceive(
            context,
            Intent(ItemSearchWidgetProvider.ACTION_SET_WIDGET_FILTER).apply {
                putExtra(ItemSearchWidgetProvider.EXTRA_WIDGET_FILTER_MODE, WidgetFilterMode.LOW.name)
            }
        )
        assertEquals(WidgetFilterMode.LOW, WidgetSearchPreferences.getFilterMode(context))
    }

    @Test
    fun `overlay filters live by code or size, supports status pills, pins query, and opens item`() {
        var openedItemId = ""
        var openedQueryInItems = ""

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                WidgetItemSearchOverlayScreen(
                    allItems = sampleItems,
                    isLoaded = true,
                    settingsManager = settingsManager,
                    onOpenItem = { item, _ -> openedItemId = item.id },
                    onOpenInItems = { query -> openedQueryInItems = query },
                    onDismiss = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5000) {
            composeRule.onAllNodesWithTag("widget_search_item_item-1").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("widget_search_input").performTextReplacement("ap-20")
        composeRule.waitUntil(timeoutMillis = 5000) {
            composeRule.onAllNodesWithTag("widget_search_item_item-2").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("widget_search_item_item-1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("widget_search_item_item-1").assertIsDisplayed()
        composeRule.onNodeWithText("Cost ₹3,950").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("widget_search_item_item-1").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText("₹4,850").assertDoesNotExist()
        composeRule.onNodeWithText("Cost ₹4,850").assertDoesNotExist()

        // Pin query to widget
        composeRule.onNodeWithTag("widget_search_pin_button").performClick()
        assertEquals("ap-20", WidgetSearchPreferences.getPinnedQuery(context))

        // Open in Items keeps active query
        composeRule.onNodeWithTag("widget_open_in_items_button").performClick()
        assertEquals("ap-20", openedQueryInItems)

        // Clear search and test OUT filter pill
        composeRule.onNodeWithTag("widget_search_clear_button").performClick()
        composeRule.onNodeWithTag("widget_filter_chip_out_of_stock").performClick()
        composeRule.waitUntil(timeoutMillis = 5000) {
            composeRule.onAllNodesWithTag("widget_search_item_item-3").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("widget_search_item_item-1").fetchSemanticsNodes().isEmpty()
        }

        composeRule.onNodeWithText("3M Masking Tape 2 Inch").assertIsDisplayed()
        composeRule.onNodeWithText("Cost ₹62").assertIsDisplayed()
        composeRule.onNodeWithText("₹95").assertDoesNotExist()
        composeRule.onNodeWithTag("widget_search_item_item-3").performClick()
        assertEquals("item-3", openedItemId)
    }

    @Test
    fun `overlay searches items by shelfLocation`() {
        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                WidgetItemSearchOverlayScreen(
                    allItems = sampleItems,
                    isLoaded = true,
                    settingsManager = settingsManager,
                    onOpenItem = { _, _ -> },
                    onOpenInItems = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("widget_search_input").performTextReplacement("B2")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("widget_search_item_item-2").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("widget_search_item_item-1").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `homeScreen does not render quick search card`() {
        runBlocking(Dispatchers.IO) {
            AppDatabase.getDatabase(context).itemDao().insertAll(sampleItems)
        }
        val vm = com.example.ui.StockViewModel(context)

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                com.example.ui.screens.HomeScreen(viewModel = vm)
            }
        }

        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("home_quick_search_card").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("home_quick_search_input").fetchSemanticsNodes().isEmpty())
    }
}
