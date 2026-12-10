package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.model.Item
import com.example.data.pref.AppSettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ItemSearchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = try {
            goAsync()
        } catch (_: Throwable) {
            null
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                updateWidgetsNow(context.applicationContext, appWidgetManager, appWidgetIds)
            } finally {
                try {
                    pendingResult?.finish()
                } catch (_: Throwable) {
                }
            }
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        notifyDataChanged(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        onUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_SET_WIDGET_FILTER -> {
                val rawMode = intent.getStringExtra(EXTRA_WIDGET_FILTER_MODE)
                val nextMode = runCatching {
                    WidgetFilterMode.valueOf(rawMode ?: WidgetFilterMode.ALL.name)
                }.getOrDefault(WidgetFilterMode.ALL)
                if (nextMode == WidgetFilterMode.ALL) {
                    WidgetSearchPreferences.clearAllFilters(context)
                } else {
                    WidgetSearchPreferences.setFilterMode(context, nextMode)
                }
                notifyDataChanged(context)
            }
            ACTION_REFRESH_WIDGET -> {
                notifyDataChanged(context)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "com.example.widget.ACTION_REFRESH_WIDGET"
        const val ACTION_SET_WIDGET_FILTER = "com.example.widget.ACTION_SET_WIDGET_FILTER"
        const val EXTRA_WIDGET_FILTER_MODE = "extra_widget_filter_mode"
        const val EXTRA_WIDGET_OPEN_ITEM_ID = "extra_widget_open_item_id"
        const val EXTRA_WIDGET_OPEN_SEARCH_QUERY = "extra_widget_open_search_query"

        fun notifyDataChanged(context: Context) {
            try {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext) ?: return
                val componentName = ComponentName(appContext, ItemSearchWidgetProvider::class.java)
                val widgetIds = manager.getAppWidgetIds(componentName)
                if (widgetIds.isEmpty()) return

                @Suppress("DEPRECATION")
                manager.notifyAppWidgetViewDataChanged(widgetIds, R.id.widget_items_list)

                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    updateWidgetsNow(appContext, manager, widgetIds)
                }
            } catch (_: Throwable) {
            }
        }

        fun requestPinWidget(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
            return try {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext) ?: return false
                if (!manager.isRequestPinAppWidgetSupported) return false
                val provider = ComponentName(appContext, ItemSearchWidgetProvider::class.java)
                val successIntent = Intent(appContext, ItemSearchWidgetProvider::class.java).apply {
                    action = ACTION_REFRESH_WIDGET
                }
                val callback = PendingIntent.getBroadcast(
                    appContext,
                    901,
                    successIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                manager.requestPinAppWidget(provider, null, callback)
            } catch (_: Throwable) {
                false
            }
        }

        internal suspend fun updateWidgetsNow(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            val allItems = try {
                AppDatabase.getDatabase(context).itemDao().getAllItemsList()
            } catch (_: Throwable) {
                emptyList()
            }
            appWidgetIds.forEach { appWidgetId ->
                val views = buildRemoteViews(context, appWidgetId, allItems)
                appWidgetManager.updateAppWidget(appWidgetId, views)
                @Suppress("DEPRECATION")
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_items_list)
            }
        }

        internal fun buildRemoteViews(
            context: Context,
            appWidgetId: Int,
            allItems: List<Item>
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_item_search)
            val filterMode = WidgetSearchPreferences.getFilterMode(context)
            val pinnedQuery = WidgetSearchPreferences.getPinnedQuery(context)
            val facetFilters = WidgetSearchPreferences.getFacetFilters(context)
            val filteredCount = WidgetSearchPreferences.filterItemsForWidget(
                items = allItems,
                filterMode = filterMode,
                pinnedQuery = pinnedQuery,
                facetFilters = facetFilters,
                limit = 50
            ).size

            // Search bar hint reflects active facet or pinned query when configured
            val hintText = when {
                filterMode == WidgetFilterMode.PINNED && pinnedQuery.isNotBlank() ->
                    "Pinned: $pinnedQuery  •  Tap to search"
                facetFilters.hasAny() ->
                    "${facetFilters.summaryLabel()}  •  Tap to search"
                pinnedQuery.isNotBlank() ->
                    "Pinned: $pinnedQuery  •  Tap to search"
                else -> context.getString(R.string.item_search_widget_hint)
            }
            views.setTextViewText(R.id.widget_search_hint, hintText)

            // Search bar -> launch floating search overlay
            val searchIntent = Intent(context, WidgetItemSearchActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (filterMode == WidgetFilterMode.PINNED && pinnedQuery.isNotBlank()) {
                    putExtra(WidgetItemSearchActivity.EXTRA_INITIAL_QUERY, pinnedQuery)
                }
            }
            val searchPendingIntent = PendingIntent.getActivity(
                context,
                101,
                searchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_search_bar, searchPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_search_hint, searchPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_search_icon, searchPendingIntent)

            // Mic button -> launch floating search overlay with voice trigger
            val voiceIntent = Intent(context, WidgetItemSearchActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(WidgetItemSearchActivity.EXTRA_START_VOICE, true)
            }
            val voicePendingIntent = PendingIntent.getActivity(
                context,
                102,
                voiceIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_voice_button, voicePendingIntent)

            // Refresh button -> reload DB into widget
            val refreshIntent = Intent(context, ItemSearchWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
            }
            val refreshPendingIntent = PendingIntent.getBroadcast(
                context,
                103,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh_button, refreshPendingIntent)

            // Chips: All / Type / Brand / More / Pinned
            val whiteColor = ContextCompat.getColor(context, android.R.color.white)
            val normalTextColor = ContextCompat.getColor(context, R.color.widget_text_primary)

            val isAllSelected = filterMode == WidgetFilterMode.ALL && !facetFilters.hasAny()
            views.setTextViewText(R.id.widget_chip_all, "All (${allItems.size})")
            views.setInt(
                R.id.widget_chip_all,
                "setBackgroundResource",
                if (isAllSelected) R.drawable.bg_widget_chip_selected else R.drawable.bg_widget_chip_unselected
            )
            views.setTextColor(R.id.widget_chip_all, if (isAllSelected) whiteColor else normalTextColor)
            views.setOnClickPendingIntent(
                R.id.widget_chip_all,
                buildFilterPendingIntent(context, WidgetFilterMode.ALL, 104)
            )

            val isTypeSelected = facetFilters.type.isNotBlank()
            views.setTextViewText(
                R.id.widget_chip_type,
                if (isTypeSelected) facetFilters.type else "Type ▾"
            )
            views.setInt(
                R.id.widget_chip_type,
                "setBackgroundResource",
                if (isTypeSelected) R.drawable.bg_widget_chip_selected else R.drawable.bg_widget_chip_unselected
            )
            views.setTextColor(R.id.widget_chip_type, if (isTypeSelected) whiteColor else normalTextColor)
            views.setOnClickPendingIntent(
                R.id.widget_chip_type,
                buildOpenFacetFilterPendingIntent(context, WidgetFacetDimension.TYPE, 105)
            )

            val isBrandSelected = facetFilters.brand.isNotBlank()
            views.setTextViewText(
                R.id.widget_chip_brand,
                if (isBrandSelected) facetFilters.brand else "Brand ▾"
            )
            views.setInt(
                R.id.widget_chip_brand,
                "setBackgroundResource",
                if (isBrandSelected) R.drawable.bg_widget_chip_selected else R.drawable.bg_widget_chip_unselected
            )
            views.setTextColor(R.id.widget_chip_brand, if (isBrandSelected) whiteColor else normalTextColor)
            views.setOnClickPendingIntent(
                R.id.widget_chip_brand,
                buildOpenFacetFilterPendingIntent(context, WidgetFacetDimension.BRAND, 106)
            )

            val isMoreSelected = facetFilters.size.isNotBlank() ||
                facetFilters.shelf.isNotBlank() ||
                facetFilters.unit.isNotBlank()
            val initialMoreDimension = when {
                facetFilters.size.isNotBlank() -> WidgetFacetDimension.SIZE
                facetFilters.shelf.isNotBlank() -> WidgetFacetDimension.SHELF
                facetFilters.unit.isNotBlank() -> WidgetFacetDimension.UNIT
                else -> WidgetFacetDimension.SIZE
            }
            views.setTextViewText(R.id.widget_chip_more, facetFilters.moreSummaryLabel())
            views.setInt(
                R.id.widget_chip_more,
                "setBackgroundResource",
                if (isMoreSelected) R.drawable.bg_widget_chip_selected else R.drawable.bg_widget_chip_unselected
            )
            views.setTextColor(R.id.widget_chip_more, if (isMoreSelected) whiteColor else normalTextColor)
            views.setOnClickPendingIntent(
                R.id.widget_chip_more,
                buildOpenFacetFilterPendingIntent(context, initialMoreDimension, 107)
            )

            if (pinnedQuery.isNotBlank()) {
                val isPinnedSelected = filterMode == WidgetFilterMode.PINNED
                val label = if (pinnedQuery.length > 14) "★ ${pinnedQuery.take(14)}…" else "★ $pinnedQuery"
                views.setViewVisibility(R.id.widget_chip_pinned, View.VISIBLE)
                views.setTextViewText(R.id.widget_chip_pinned, label)
                views.setInt(
                    R.id.widget_chip_pinned,
                    "setBackgroundResource",
                    if (isPinnedSelected) R.drawable.bg_widget_chip_selected else R.drawable.bg_widget_chip_unselected
                )
                views.setTextColor(
                    R.id.widget_chip_pinned,
                    if (isPinnedSelected) whiteColor else normalTextColor
                )
                views.setOnClickPendingIntent(
                    R.id.widget_chip_pinned,
                    buildFilterPendingIntent(context, WidgetFilterMode.PINNED, 108)
                )
            } else {
                views.setViewVisibility(R.id.widget_chip_pinned, View.GONE)
            }

            // Empty message contextualized by active filter
            val emptyMessage = when {
                facetFilters.hasAny() && filteredCount == 0 && allItems.isNotEmpty() ->
                    "No items match ${facetFilters.summaryLabel()}.\nTap All to reset filters."
                filterMode == WidgetFilterMode.PINNED && filteredCount == 0 ->
                    "No items match \"$pinnedQuery\".\nTap Search to try another query."
                else -> context.getString(R.string.item_search_widget_empty)
            }
            views.setTextViewText(R.id.widget_empty_view, emptyMessage)

            // RemoteViewsService ListView adapter + template PendingIntent
            val serviceIntent = Intent(context, ItemSearchWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.widget_items_list, serviceIntent)
            views.setEmptyView(R.id.widget_items_list, R.id.widget_empty_view)

            val itemClickTemplate = Intent(context, MainActivity::class.java).apply {
                setPackage(context.packageName)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val templatePendingIntent = PendingIntent.getActivity(
                context,
                200 + appWidgetId,
                itemClickTemplate,
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
            )
            views.setPendingIntentTemplate(R.id.widget_items_list, templatePendingIntent)

            return views
        }

        private fun buildFilterPendingIntent(
            context: Context,
            mode: WidgetFilterMode,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, ItemSearchWidgetProvider::class.java).apply {
                action = ACTION_SET_WIDGET_FILTER
                putExtra(EXTRA_WIDGET_FILTER_MODE, mode.name)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildOpenFacetFilterPendingIntent(
            context: Context,
            dimension: WidgetFacetDimension,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, WidgetItemSearchActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(WidgetItemSearchActivity.EXTRA_INITIAL_FILTER_TAB, dimension.name)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
