package com.example.widget

import android.content.Context
import com.example.data.model.Item
import com.example.util.ItemSearchMatcher
import org.json.JSONArray

enum class WidgetFilterMode {
    ALL,
    FACETS,
    PINNED
}

enum class WidgetFacetDimension(val label: String) {
    TYPE("Type"),
    BRAND("Brand"),
    SIZE("Size"),
    SHELF("Shelf"),
    UNIT("Unit")
}

data class WidgetFacetFilters(
    val type: String = "",
    val brand: String = "",
    val size: String = "",
    val shelf: String = "",
    val unit: String = ""
) {
    fun hasAny(): Boolean =
        type.isNotBlank() || brand.isNotBlank() || size.isNotBlank() || shelf.isNotBlank() || unit.isNotBlank()

    fun valueFor(dimension: WidgetFacetDimension): String = when (dimension) {
        WidgetFacetDimension.TYPE -> type
        WidgetFacetDimension.BRAND -> brand
        WidgetFacetDimension.SIZE -> size
        WidgetFacetDimension.SHELF -> shelf
        WidgetFacetDimension.UNIT -> unit
    }

    fun withDimension(dimension: WidgetFacetDimension, value: String): WidgetFacetFilters {
        val clean = value.trim()
        return when (dimension) {
            WidgetFacetDimension.TYPE -> copy(type = clean)
            WidgetFacetDimension.BRAND -> copy(brand = clean)
            WidgetFacetDimension.SIZE -> copy(size = clean)
            WidgetFacetDimension.SHELF -> copy(shelf = clean)
            WidgetFacetDimension.UNIT -> copy(unit = clean)
        }
    }

    fun summaryLabel(): String = buildList {
        if (type.isNotBlank()) add("Type: $type")
        if (brand.isNotBlank()) add("Brand: $brand")
        if (this@WidgetFacetFilters.size.isNotBlank()) add("Size: ${this@WidgetFacetFilters.size}")
        if (shelf.isNotBlank()) add("Shelf: $shelf")
        if (unit.isNotBlank()) add("Unit: $unit")
    }.joinToString(" • ")

    fun moreSummaryLabel(): String {
        val sizeVal = this@WidgetFacetFilters.size
        val extras = buildList {
            if (sizeVal.isNotBlank()) add(sizeVal)
            if (shelf.isNotBlank()) add("Shelf $shelf")
            if (unit.isNotBlank()) add(unit)
        }
        return when {
            extras.isEmpty() -> "More ▾"
            extras.size == 1 -> extras.first()
            else -> "${extras.size} Filters"
        }
    }
}

object WidgetSearchPreferences {
    private const val PREFS_NAME = "widget_item_search_prefs"
    private const val KEY_FILTER_MODE = "filter_mode"
    private const val KEY_PINNED_QUERY = "pinned_query"
    private const val KEY_RECENT_QUERIES = "recent_queries"
    private const val KEY_FILTER_TYPE = "filter_type"
    private const val KEY_FILTER_BRAND = "filter_brand"
    private const val KEY_FILTER_SIZE = "filter_size"
    private const val KEY_FILTER_SHELF = "filter_shelf"
    private const val KEY_FILTER_UNIT = "filter_unit"
    private const val MAX_RECENT_QUERIES = 8

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFilterMode(context: Context): WidgetFilterMode {
        val raw = prefs(context).getString(KEY_FILTER_MODE, WidgetFilterMode.ALL.name)
        val parsed = runCatching { WidgetFilterMode.valueOf(raw ?: WidgetFilterMode.ALL.name) }
            .getOrDefault(WidgetFilterMode.ALL)
        return when {
            parsed == WidgetFilterMode.PINNED && getPinnedQuery(context).isBlank() -> {
                if (getFacetFilters(context).hasAny()) WidgetFilterMode.FACETS else WidgetFilterMode.ALL
            }
            parsed == WidgetFilterMode.FACETS && !getFacetFilters(context).hasAny() -> WidgetFilterMode.ALL
            else -> parsed
        }
    }

    fun setFilterMode(context: Context, mode: WidgetFilterMode) {
        val safeMode = when {
            mode == WidgetFilterMode.PINNED && getPinnedQuery(context).isBlank() -> {
                if (getFacetFilters(context).hasAny()) WidgetFilterMode.FACETS else WidgetFilterMode.ALL
            }
            mode == WidgetFilterMode.FACETS && !getFacetFilters(context).hasAny() -> WidgetFilterMode.ALL
            else -> mode
        }
        prefs(context).edit().putString(KEY_FILTER_MODE, safeMode.name).apply()
    }

    fun getFacetFilters(context: Context): WidgetFacetFilters {
        val p = prefs(context)
        return WidgetFacetFilters(
            type = p.getString(KEY_FILTER_TYPE, "")?.trim().orEmpty(),
            brand = p.getString(KEY_FILTER_BRAND, "")?.trim().orEmpty(),
            size = p.getString(KEY_FILTER_SIZE, "")?.trim().orEmpty(),
            shelf = p.getString(KEY_FILTER_SHELF, "")?.trim().orEmpty(),
            unit = p.getString(KEY_FILTER_UNIT, "")?.trim().orEmpty()
        )
    }

    fun setFacetFilters(
        context: Context,
        filters: WidgetFacetFilters,
        activateFacetFilter: Boolean = true
    ) {
        val editor = prefs(context).edit()
            .putString(KEY_FILTER_TYPE, filters.type.trim())
            .putString(KEY_FILTER_BRAND, filters.brand.trim())
            .putString(KEY_FILTER_SIZE, filters.size.trim())
            .putString(KEY_FILTER_SHELF, filters.shelf.trim())
            .putString(KEY_FILTER_UNIT, filters.unit.trim())

        if (filters.hasAny()) {
            if (activateFacetFilter) {
                editor.putString(KEY_FILTER_MODE, WidgetFilterMode.FACETS.name)
            }
        } else if (getFilterMode(context) == WidgetFilterMode.FACETS) {
            editor.putString(KEY_FILTER_MODE, WidgetFilterMode.ALL.name)
        }
        editor.apply()
    }

    fun clearAllFilters(context: Context) {
        prefs(context).edit()
            .remove(KEY_FILTER_TYPE)
            .remove(KEY_FILTER_BRAND)
            .remove(KEY_FILTER_SIZE)
            .remove(KEY_FILTER_SHELF)
            .remove(KEY_FILTER_UNIT)
            .putString(KEY_FILTER_MODE, WidgetFilterMode.ALL.name)
            .apply()
    }

    fun getPinnedQuery(context: Context): String {
        return prefs(context).getString(KEY_PINNED_QUERY, "")?.trim().orEmpty()
    }

    fun setPinnedQuery(context: Context, query: String, activatePinnedFilter: Boolean = true) {
        val clean = query.trim().take(60)
        val editor = prefs(context).edit().putString(KEY_PINNED_QUERY, clean)
        if (clean.isBlank()) {
            if (getFilterMode(context) == WidgetFilterMode.PINNED) {
                val fallback = if (getFacetFilters(context).hasAny()) {
                    WidgetFilterMode.FACETS
                } else {
                    WidgetFilterMode.ALL
                }
                editor.putString(KEY_FILTER_MODE, fallback.name)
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

    fun extractFacetOptions(
        items: List<Item>,
        dimension: WidgetFacetDimension
    ): List<Pair<String, Int>> {
        val grouped = linkedMapOf<String, Pair<String, Int>>()
        items.forEach { item ->
            val raw = when (dimension) {
                WidgetFacetDimension.TYPE -> item.type
                WidgetFacetDimension.BRAND -> item.brand
                WidgetFacetDimension.SIZE -> item.size
                WidgetFacetDimension.SHELF -> item.shelfLocation.orEmpty()
                WidgetFacetDimension.UNIT -> item.unit
            }.trim()
            if (raw.isNotEmpty()) {
                val key = raw.lowercase()
                val existing = grouped[key]
                grouped[key] = if (existing == null) {
                    raw to 1
                } else {
                    existing.first to (existing.second + 1)
                }
            }
        }
        return grouped.values
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
    }

    fun filterByFacets(
        items: List<Item>,
        facets: WidgetFacetFilters
    ): List<Item> {
        if (!facets.hasAny()) return items
        return items.filter { item ->
            val matchType = facets.type.isBlank() ||
                item.type.trim().equals(facets.type.trim(), ignoreCase = true)
            val matchBrand = facets.brand.isBlank() ||
                item.brand.trim().equals(facets.brand.trim(), ignoreCase = true)
            val matchSize = facets.size.isBlank() ||
                item.size.trim().equals(facets.size.trim(), ignoreCase = true)
            val matchShelf = facets.shelf.isBlank() ||
                item.shelfLocation.orEmpty().trim().equals(facets.shelf.trim(), ignoreCase = true)
            val matchUnit = facets.unit.isBlank() ||
                item.unit.trim().equals(facets.unit.trim(), ignoreCase = true)
            matchType && matchBrand && matchSize && matchShelf && matchUnit
        }
    }

    fun filterItemsForWidget(
        items: List<Item>,
        filterMode: WidgetFilterMode,
        pinnedQuery: String,
        facetFilters: WidgetFacetFilters = WidgetFacetFilters(),
        limit: Int = 50
    ): List<Item> {
        val filtered = when (filterMode) {
            WidgetFilterMode.ALL -> filterByFacets(items, facetFilters)
            WidgetFilterMode.FACETS -> filterByFacets(items, facetFilters)
            WidgetFilterMode.PINNED -> {
                val base = filterByFacets(items, facetFilters)
                val q = pinnedQuery.trim()
                if (q.isBlank()) {
                    base
                } else {
                    base.mapNotNull { item ->
                        val score = ItemSearchMatcher.matchScore(item, q)
                        if (score > 0) item to score else null
                    }.sortedByDescending { it.second }.map { it.first }
                }
            }
        }
        return if (limit > 0) filtered.take(limit) else filtered
    }
}
