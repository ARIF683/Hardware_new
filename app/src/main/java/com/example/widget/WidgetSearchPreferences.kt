package com.example.widget

import android.content.Context
import com.example.data.model.Item
import com.example.data.pref.AppSettingsManager
import com.example.util.ItemSearchMatcher
import org.json.JSONArray

enum class WidgetFilterMode {
    ALL,
    LOW,
    PINNED
}

enum class WidgetStockFilter(val label: String) {
    ALL("All"),
    IN_STOCK("In Stock"),
    LOW_STOCK("Low Stock"),
    OUT_OF_STOCK("Out")
}

object WidgetSearchPreferences {
    private const val PREFS_NAME = "widget_item_search_prefs"
    private const val KEY_FILTER_MODE = "filter_mode"
    private const val KEY_PINNED_QUERY = "pinned_query"
    private const val KEY_RECENT_QUERIES = "recent_queries"
    private const val MAX_RECENT_QUERIES = 8

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFilterMode(context: Context): WidgetFilterMode {
        val raw = prefs(context).getString(KEY_FILTER_MODE, WidgetFilterMode.ALL.name)
        val parsed = runCatching { WidgetFilterMode.valueOf(raw ?: WidgetFilterMode.ALL.name) }
            .getOrDefault(WidgetFilterMode.ALL)
        return if (parsed == WidgetFilterMode.PINNED && getPinnedQuery(context).isBlank()) {
            WidgetFilterMode.ALL
        } else {
            parsed
        }
    }

    fun setFilterMode(context: Context, mode: WidgetFilterMode) {
        val safeMode = if (mode == WidgetFilterMode.PINNED && getPinnedQuery(context).isBlank()) {
            WidgetFilterMode.ALL
        } else {
            mode
        }
        prefs(context).edit().putString(KEY_FILTER_MODE, safeMode.name).apply()
    }

    fun getPinnedQuery(context: Context): String {
        return prefs(context).getString(KEY_PINNED_QUERY, "")?.trim().orEmpty()
    }

    fun setPinnedQuery(context: Context, query: String, activatePinnedFilter: Boolean = true) {
        val clean = query.trim().take(60)
        val editor = prefs(context).edit().putString(KEY_PINNED_QUERY, clean)
        if (clean.isBlank()) {
            if (getFilterMode(context) == WidgetFilterMode.PINNED) {
                editor.putString(KEY_FILTER_MODE, WidgetFilterMode.ALL.name)
            }
        } else if (activatePinnedFilter) {
            editor.putString(KEY_FILTER_MODE, WidgetFilterMode.PINNED.name)
        }
        editor.apply()
    }

    fun getRecentQueries(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_RECENT_QUERIES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "").trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addRecentQuery(context: Context, query: String) {
        val clean = query.trim().take(60)
        if (clean.length < 2) return
        val existing = getRecentQueries(context)
            .filterNot { it.equals(clean, ignoreCase = true) }
        val updated = (listOf(clean) + existing).take(MAX_RECENT_QUERIES)
        val arr = JSONArray()
        updated.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_RECENT_QUERIES, arr.toString()).apply()
    }

    fun clearRecentQueries(context: Context) {
        prefs(context).edit().remove(KEY_RECENT_QUERIES).apply()
    }

    fun filterByStockStatus(
        items: List<Item>,
        settingsManager: AppSettingsManager,
        stockFilter: WidgetStockFilter
    ): List<Item> {
        return when (stockFilter) {
            WidgetStockFilter.ALL -> items
            WidgetStockFilter.IN_STOCK -> items.filter { it.qty > 0.0 }
            WidgetStockFilter.LOW_STOCK -> items.filter { settingsManager.isLowStockOnly(it) }
            WidgetStockFilter.OUT_OF_STOCK -> items.filter { it.qty <= 0.0 }
        }
    }

    fun filterItemsForWidget(
        items: List<Item>,
        settingsManager: AppSettingsManager,
        filterMode: WidgetFilterMode,
        pinnedQuery: String,
        limit: Int = 50
    ): List<Item> {
        val filtered = when (filterMode) {
            WidgetFilterMode.ALL -> items
            WidgetFilterMode.LOW -> items.filter { settingsManager.isLowOrOutOfStock(it) }
                .sortedWith(compareBy<Item> { it.qty > 0.0 }.thenBy { it.qty }.thenBy { it.o })
            WidgetFilterMode.PINNED -> {
                val q = pinnedQuery.trim()
                if (q.isBlank()) {
                    items
                } else {
                    items.mapNotNull { item ->
                        val score = ItemSearchMatcher.matchScore(item, q)
                        if (score > 0) item to score else null
                    }.sortedByDescending { it.second }.map { it.first }
                }
            }
        }
        return if (limit > 0) filtered.take(limit) else filtered
    }
}
