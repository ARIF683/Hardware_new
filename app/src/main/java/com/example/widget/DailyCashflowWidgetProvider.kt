package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.model.DailyCashflowRecord
import com.example.notifications.DailyReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

data class TodayCashflowSummary(
    val dateKey: String,
    val displayDate: String,
    val totalSales: Double,
    val totalExpenses: Double,
    val salesCount: Int,
    val expenseCount: Int
) {
    val net: Double
        get() = totalSales - totalExpenses
}

class DailyCashflowWidgetProvider : AppWidgetProvider() {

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
        widgetScope.launch {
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
            ACTION_REFRESH_CASHFLOW_WIDGET,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                notifyDataChanged(context)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_CASHFLOW_WIDGET = "com.example.widget.ACTION_REFRESH_CASHFLOW_WIDGET"
        private const val REQUEST_CODE_OPEN_HISTORY = 301
        private const val REQUEST_CODE_REFRESH = 302
        private const val REQUEST_CODE_PIN_CALLBACK = 303
        private const val REQUEST_CODE_ADD_SALE = 304
        private const val REQUEST_CODE_ADD_EXPENSE = 305

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun computeTodaySummary(
            records: List<DailyCashflowRecord>,
            nowMillis: Long = System.currentTimeMillis()
        ): TodayCashflowSummary {
            val nowDate = Date(nowMillis)
            val dateKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(nowDate)
            val displayDate = SimpleDateFormat("d MMM", Locale.getDefault()).format(nowDate)
            var totalSales = 0.0
            var totalExpenses = 0.0
            var salesCount = 0
            var expenseCount = 0
            for (record in records) {
                val recDate = record.date.trim()
                if (!recDate.startsWith(dateKey)) continue
                val amount = record.amount.takeIf { it.isFinite() && it > 0.0 } ?: continue
                if (record.type.equals("EXPENSE", ignoreCase = true)) {
                    totalExpenses += amount
                    expenseCount += 1
                } else {
                    totalSales += amount
                    salesCount += 1
                }
            }
            return TodayCashflowSummary(
                dateKey = dateKey,
                displayDate = displayDate,
                totalSales = totalSales,
                totalExpenses = totalExpenses,
                salesCount = salesCount,
                expenseCount = expenseCount
            )
        }

        fun formatWidgetInr(amount: Double, signed: Boolean = false): String {
            val safe = if (amount.isFinite()) amount else 0.0
            val roundedPaise = (abs(safe) * 100.0).roundToLong()
            val whole = roundedPaise / 100L
            val paise = (roundedPaise % 100L).toInt()
            val digits = whole.toString()
            val groupedWhole = if (digits.length <= 3) {
                digits
            } else {
                val lastThree = digits.takeLast(3)
                val leading = digits.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
                "$leading,$lastThree"
            }
            val formatted = when {
                paise == 0 -> groupedWhole
                paise % 10 == 0 -> "$groupedWhole.${paise / 10}"
                else -> "$groupedWhole.${paise.toString().padStart(2, '0')}"
            }
            val prefix = when {
                safe < 0.0 && roundedPaise > 0L -> "-₹"
                signed && safe > 0.0 && roundedPaise > 0L -> "+₹"
                else -> "₹"
            }
            return "$prefix$formatted"
        }

        fun notifyDataChanged(context: Context) {
            try {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext) ?: return
                val component = ComponentName(appContext, DailyCashflowWidgetProvider::class.java)
                val widgetIds = manager.getAppWidgetIds(component)
                if (widgetIds.isEmpty()) return
                widgetScope.launch {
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
                val provider = ComponentName(appContext, DailyCashflowWidgetProvider::class.java)
                val successIntent = Intent(appContext, DailyCashflowWidgetProvider::class.java).apply {
                    action = ACTION_REFRESH_CASHFLOW_WIDGET
                }
                val callback = PendingIntent.getBroadcast(
                    appContext,
                    REQUEST_CODE_PIN_CALLBACK,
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
            appWidgetIds: IntArray,
            nowMillis: Long = System.currentTimeMillis()
        ) {
            val records = try {
                AppDatabase.getDatabase(context).dailyCashflowDao().getAllCashflowList()
            } catch (_: Throwable) {
                emptyList()
            }
            val views = buildRemoteViews(context, records, nowMillis)
            appWidgetIds.forEach { appWidgetId ->
                appWidgetManager.updateAppWidget(appWidgetId, views)
            }
        }

        internal fun buildRemoteViews(
            context: Context,
            records: List<DailyCashflowRecord>,
            nowMillis: Long = System.currentTimeMillis()
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_daily_cashflow)
            val summary = computeTodaySummary(records, nowMillis)

            views.setTextViewText(
                R.id.widget_cashflow_date_label,
                context.getString(R.string.daily_cashflow_widget_today_format, summary.displayDate)
            )
            views.setTextViewText(
                R.id.widget_cashflow_sales_amount,
                formatWidgetInr(summary.totalSales)
            )
            views.setTextViewText(
                R.id.widget_cashflow_expense_amount,
                formatWidgetInr(summary.totalExpenses)
            )
            views.setTextViewText(
                R.id.widget_cashflow_sales_count,
                formatEntryCount(summary.salesCount)
            )
            views.setTextViewText(
                R.id.widget_cashflow_expense_count,
                formatEntryCount(summary.expenseCount)
            )

            val isNegativeNet = summary.net < 0.0
            views.setTextViewText(
                R.id.widget_cashflow_net_badge,
                context.getString(
                    R.string.daily_cashflow_widget_net_format,
                    formatWidgetInr(summary.net, signed = true)
                )
            )
            views.setInt(
                R.id.widget_cashflow_net_badge,
                "setBackgroundResource",
                if (isNegativeNet) R.drawable.bg_widget_badge_out else R.drawable.bg_widget_badge_ok
            )
            views.setTextColor(
                R.id.widget_cashflow_net_badge,
                ContextCompat.getColor(
                    context,
                    if (isNegativeNet) R.color.widget_danger else R.color.widget_positive
                )
            )

            // Tap header or KPI tiles -> open Daily Sales & Expenses inside app
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(DailyReminderScheduler.EXTRA_OPEN_ROUTE, DailyReminderScheduler.ROUTE_DAILY_CASHFLOW)
            }
            val openAppPendingIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE_OPEN_HISTORY,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_cashflow_header, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_cashflow_sales_tile, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_cashflow_expense_tile, openAppPendingIntent)

            // Refresh button
            val refreshIntent = Intent(context, DailyCashflowWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_CASHFLOW_WIDGET
            }
            val refreshPendingIntent = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_REFRESH,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_cashflow_refresh_button, refreshPendingIntent)

            // One-tap + Sale and + Expense buttons -> floating quick-add overlay
            views.setOnClickPendingIntent(
                R.id.widget_cashflow_add_sale_button,
                buildQuickAddPendingIntent(context, "SALE", REQUEST_CODE_ADD_SALE)
            )
            views.setOnClickPendingIntent(
                R.id.widget_cashflow_add_expense_button,
                buildQuickAddPendingIntent(context, "EXPENSE", REQUEST_CODE_ADD_EXPENSE)
            )

            return views
        }

        private fun formatEntryCount(count: Int): String = when (count) {
            0 -> "0"
            1 -> "1 entry"
            else -> "$count entries"
        }

        private fun buildQuickAddPendingIntent(
            context: Context,
            entryType: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, WidgetQuickCashflowActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(WidgetQuickCashflowActivity.EXTRA_INITIAL_TYPE, entryType)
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
