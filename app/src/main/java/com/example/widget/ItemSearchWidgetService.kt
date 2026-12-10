package com.example.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.model.Item
import com.example.data.pref.AppSettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.text.DecimalFormat

class ItemSearchWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return ItemSearchRemoteViewsFactory(applicationContext)
    }
}

class ItemSearchRemoteViewsFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    private val settingsManager = AppSettingsManager(context.applicationContext)
    private var items: List<Item> = emptyList()

    override fun onCreate() {
        reloadItemsFromDb()
    }

    override fun onDataSetChanged() {
        reloadItemsFromDb()
    }

    internal fun reloadItemsFromDb() {
        val allItems = try {
            runBlocking(Dispatchers.IO) {
                AppDatabase.getDatabase(context.applicationContext).itemDao().getAllItemsList()
            }
        } catch (_: Throwable) {
            emptyList()
        }
        val filterMode = WidgetSearchPreferences.getFilterMode(context)
        val pinnedQuery = WidgetSearchPreferences.getPinnedQuery(context)
        val facetFilters = WidgetSearchPreferences.getFacetFilters(context)
        items = WidgetSearchPreferences.filterItemsForWidget(
            items = allItems,
            filterMode = filterMode,
            pinnedQuery = pinnedQuery,
            facetFilters = facetFilters,
            limit = 50
        )
    }

    internal fun setItemsForTesting(testItems: List<Item>) {
        items = testItems
    }

    override fun onDestroy() {
        items = emptyList()
    }

    override fun getCount(): Int = items.size

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_item_row)
        val item = items.getOrNull(position) ?: return views

        views.setTextViewText(R.id.widget_row_name, item.name)
        views.setTextViewText(R.id.widget_row_meta, buildMetaSummary(item))
        views.setTextViewText(R.id.widget_row_price, "Cost ₹${formatCompactNumber(item.cost)}")

        val qtyLabel = if (item.qty <= 0.0) {
            "OUT • 0 ${item.unit}"
        } else {
            "${formatCompactNumber(item.qty)} ${item.unit}"
        }
        views.setTextViewText(R.id.widget_row_qty_badge, qtyLabel)

        val (badgeBgRes, badgeColorRes) = when {
            item.qty <= 0.0 -> R.drawable.bg_widget_badge_out to R.color.widget_danger
            settingsManager.isLowStockOnly(item) -> R.drawable.bg_widget_badge_low to R.color.widget_warning
            else -> R.drawable.bg_widget_badge_ok to R.color.widget_positive
        }
        views.setInt(R.id.widget_row_qty_badge, "setBackgroundResource", badgeBgRes)
        views.setTextColor(
            R.id.widget_row_qty_badge,
            ContextCompat.getColor(context, badgeColorRes)
        )

        val fillInIntent = Intent().apply {
            putExtra(ItemSearchWidgetProvider.EXTRA_WIDGET_OPEN_ITEM_ID, item.id)
        }
        views.setOnClickFillInIntent(R.id.widget_row_root, fillInIntent)

        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long {
        return items.getOrNull(position)?.id?.hashCode()?.toLong() ?: position.toLong()
    }

    override fun hasStableIds(): Boolean = true

    companion object {
        private val COMPACT_DF = DecimalFormat("#,##0.##")

        internal fun buildMetaSummary(item: Item): String {
            val parts = listOfNotNull(
                item.code.trim().takeIf { it.isNotEmpty() },
                item.brand.trim().takeIf { it.isNotEmpty() },
                item.size.trim().takeIf { it.isNotEmpty() },
                item.shelfLocation?.trim()?.takeIf { it.isNotEmpty() }?.let { "Shelf $it" }
            )
            return if (parts.isNotEmpty()) {
                parts.joinToString(" • ")
            } else {
                item.type.trim().ifBlank { item.unit }
            }
        }

        internal fun formatCompactNumber(value: Double): String {
            return if (value % 1.0 == 0.0) {
                DecimalFormat("#,##0").format(value)
            } else {
                COMPACT_DF.format(value)
            }
        }
    }
}
