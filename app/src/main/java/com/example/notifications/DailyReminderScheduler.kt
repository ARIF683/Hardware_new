package com.example.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.auth.AuthManager
import com.example.data.local.AppDatabase
import com.example.data.model.DailyCashflowRecord
import com.example.data.model.SyncQueueItem
import com.example.data.remote.SupabaseClient
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

object DailyReminderScheduler {
    private const val TAG = "DailyReminderScheduler"
    private const val PREFS_NAME = "daily_reminder_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_FIRED_DATE = "last_fired_date"
    private const val KEY_PERMISSION_PROMPTED = "permission_prompted"
    private const val KEY_SCHEDULED_AT = "scheduled_at_millis"

    const val CHANNEL_ID = "daily_sales_expense_reminder"
    const val NOTIFICATION_ID = 7001
    const val REQUEST_CODE_ALARM = 7001
    const val REQUEST_CODE_OPEN_APP = 7002
    const val REQUEST_CODE_QUICK_SALE = 7003
    const val REQUEST_CODE_QUICK_EXPENSE = 7004

    const val ACTION_DAILY_REMINDER = "com.example.ACTION_DAILY_SALES_REMINDER"
    const val ACTION_QUICK_ADD_SALE = "com.example.ACTION_QUICK_ADD_SALE"
    const val ACTION_QUICK_ADD_EXPENSE = "com.example.ACTION_QUICK_ADD_EXPENSE"

    const val KEY_SALE_INPUT = "key_quick_sale_input"
    const val KEY_EXPENSE_INPUT = "key_quick_expense_input"

    const val EXTRA_OPEN_ROUTE = "open_route"
    const val ROUTE_DAILY_CASHFLOW = "daily_sales_expenses"

    // 7:00 PM start with a 30-minute OS-batched window (7:00 - 7:30 PM) so Android groups
    // the single daily wakeup with existing system maintenance without breaking Doze.
    const val TARGET_HOUR = 19
    const val TARGET_MINUTE = 0
    const val WINDOW_LENGTH_MILLIS = 30L * 60L * 1000L

    private val quickSyncOkHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    private val moshi: Moshi by lazy {
        Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    }
    private val cashflowListAdapter by lazy {
        moshi.adapter<List<DailyCashflowRecord>>(
            Types.newParameterizedType(List::class.java, DailyCashflowRecord::class.java)
        ).serializeNulls()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) {
            scheduleNext(context)
        } else {
            cancel(context)
        }
    }

    fun wasPermissionPrompted(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PERMISSION_PROMPTED, false)

    fun markPermissionPrompted(context: Context) {
        prefs(context).edit().putBoolean(KEY_PERMISSION_PROMPTED, true).apply()
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return

            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.daily_reminder_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.daily_reminder_channel_desc)
                enableVibration(true)
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
    }

    internal fun computeNextTriggerMillis(
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, TARGET_HOUR)
            set(Calendar.MINUTE, TARGET_MINUTE)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    internal fun computeNextDayTriggerMillis(
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, TARGET_HOUR)
            set(Calendar.MINUTE, TARGET_MINUTE)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun buildAlarmPendingIntent(
        context: Context,
        createIfMissing: Boolean = true
    ): PendingIntent? {
        val intent = Intent(context.applicationContext, DailyReminderReceiver::class.java).apply {
            action = ACTION_DAILY_REMINDER
        }
        val flags = if (createIfMissing) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            REQUEST_CODE_ALARM,
            intent,
            flags
        )
    }

    private fun buildReplyPendingIntent(
        context: Context,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context.applicationContext, DailyReminderReceiver::class.java).apply {
            this.action = action
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            requestCode,
            intent,
            flags
        )
    }

    fun ensureScheduled(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        ensureNotificationChannel(context)
        if (!isEnabled(context)) return

        val existingPendingIntent = buildAlarmPendingIntent(context, createIfMissing = false)
        val scheduledAt = prefs(context).getLong(KEY_SCHEDULED_AT, 0L)
        if (existingPendingIntent != null && scheduledAt > nowMillis) {
            return
        }
        scheduleNext(context, nowMillis)
    }

    fun scheduleNext(context: Context, nowMillis: Long = System.currentTimeMillis()): Long? {
        ensureNotificationChannel(context)
        if (!isEnabled(context)) {
            cancel(context)
            return null
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return null
        val triggerAt = computeNextTriggerMillis(nowMillis)
        val pendingIntent = buildAlarmPendingIntent(context, createIfMissing = true) ?: return null

        try {
            // Inexact OS-batched window (7:00 - 7:30 PM): avoids Doze-breaking wakeups and background drain.
            alarmManager.setWindow(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                WINDOW_LENGTH_MILLIS,
                pendingIntent
            )
            prefs(context).edit().putLong(KEY_SCHEDULED_AT, triggerAt).apply()
            Log.d(TAG, "Scheduled daily sales & expenses window starting ${Date(triggerAt)}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed scheduling daily reminder alarm", e)
        }
        return triggerAt
    }

    fun scheduleNextDay(context: Context, nowMillis: Long = System.currentTimeMillis()): Long? {
        ensureNotificationChannel(context)
        if (!isEnabled(context)) {
            cancel(context)
            return null
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return null
        val triggerAt = computeNextDayTriggerMillis(nowMillis)
        val pendingIntent = buildAlarmPendingIntent(context, createIfMissing = true) ?: return null

        try {
            alarmManager.setWindow(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                WINDOW_LENGTH_MILLIS,
                pendingIntent
            )
            prefs(context).edit().putLong(KEY_SCHEDULED_AT, triggerAt).apply()
            Log.d(TAG, "Scheduled tomorrow's daily reminder window starting ${Date(triggerAt)}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed scheduling tomorrow's daily reminder alarm", e)
        }
        return triggerAt
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val existing = buildAlarmPendingIntent(context, createIfMissing = false)
        if (existing != null) {
            alarmManager?.cancel(existing)
            existing.cancel()
        }
        prefs(context).edit().remove(KEY_SCHEDULED_AT).apply()
    }

    internal fun todayKey(nowMillis: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))

    internal fun parseQuickCashflowInput(
        rawText: String,
        type: String,
        nowMillis: Long = System.currentTimeMillis()
    ): DailyCashflowRecord? {
        val normalizedType = if (type.uppercase(Locale.US) == "EXPENSE") "EXPENSE" else "SALE"
        val cleaned = rawText.trim()
        if (cleaned.isBlank()) return null

        // Extract first numeric amount (handles commas, decimals, currency prefixes like ₹ or Rs.)
        val amountRegex = Regex("""(?:₹|rs\.?\s*)?(\d[\d,]*(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
        val match = amountRegex.find(cleaned) ?: return null
        val amount = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0 || amount.isNaN() || amount.isInfinite()) return null

        var remainder = (cleaned.substring(0, match.range.first) + " " + cleaned.substring(match.range.last + 1))
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('-', ':', '|', ',')
            .trim()

        val lower = remainder.lowercase(Locale.US)
        val paymentMode = when {
            Regex("""\b(upi|gpay|phonepe|paytm)\b""").containsMatchIn(lower) -> "UPI"
            Regex("""\b(card|debit|credit)\b""").containsMatchIn(lower) -> "Card"
            Regex("""\b(bank|neft|rtgs|imps|transfer)\b""").containsMatchIn(lower) -> "Bank"
            else -> "Cash"
        }

        // Strip standalone payment keywords from title if descriptive text exists alongside them
        val strippedNote = remainder
            .replace(Regex("""\b(upi|gpay|phonepe|paytm|cash|card|bank)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val defaultTitle = if (normalizedType == "SALE") "Counter Sale" else "Product Purchase (No GST)"
        val resolvedTitle = strippedNote.ifBlank { defaultTitle }.take(80)
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))
        val createdAtStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(nowMillis))

        return DailyCashflowRecord(
            id = UUID.randomUUID().toString(),
            type = normalizedType,
            amount = amount,
            title = resolvedTitle,
            category = resolvedTitle,
            paymentMode = paymentMode,
            date = dateStr,
            note = strippedNote,
            createdAt = createdAtStr
        )
    }

    private fun formatInr(amount: Double): String {
        val nf = NumberFormat.getNumberInstance(Locale("en", "IN"))
        nf.maximumFractionDigits = if (amount % 1.0 == 0.0) 0 else 2
        return "₹${nf.format(amount)}"
    }

    suspend fun handleQuickAddFromNotification(
        context: Context,
        type: String,
        rawInput: String,
        nowMillis: Long = System.currentTimeMillis()
    ): DailyCashflowRecord? {
        val parsed = parseQuickCashflowInput(rawInput, type, nowMillis)
        if (parsed == null) {
            postOrUpdateNotification(
                context = context,
                title = "Could not read amount",
                shortText = "Example: 1500 or 1500 Paint (or 450 Transport)",
                expandedText = "Try typing a valid amount like '2500' or '2500 Paint' inside + Add Sale / + Add Expense.",
                silentUpdate = true
            )
            return null
        }

        val appContext = context.applicationContext
        val db = AppDatabase.getDatabase(appContext)
        db.dailyCashflowDao().insert(parsed)
        com.example.widget.DailyCashflowWidgetProvider.notifyDataChanged(appContext)

        val payloadJson = cashflowListAdapter.toJson(listOf(parsed))
        val queueId = db.syncQueueDao().insert(
            SyncQueueItem(
                type = "upsertCashflow",
                payloadJson = payloadJson,
                timestamp = nowMillis
            )
        )

        var syncedCloud = false
        if (isNetworkAvailable(appContext)) {
            try {
                val authManager = AuthManager(appContext)
                authManager.ensureValidSessionBlocking()
                val client = SupabaseClient(okHttpClient = quickSyncOkHttp).apply {
                    configureAuth(
                        accessTokenProvider = { authManager.activeAccessToken() },
                        onRefreshSession = { authManager.refreshSessionBlocking() },
                        onRefreshSessionWithToken = { failed -> authManager.refreshSessionBlocking(failed) }
                    )
                }
                if (client.isConfigured()) {
                    val synced = withTimeoutOrNull(4_000L) {
                        client.upsertCashflow(listOf(parsed))
                        true
                    } ?: false
                    if (synced) {
                        db.syncQueueDao().deleteById(queueId)
                        syncedCloud = true
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Background cloud sync deferred for quick cashflow entry", e)
            }
        }

        val kindLabel = if (parsed.type == "SALE") "Sale" else "Expense"
        val formattedAmt = formatInr(parsed.amount)
        val syncLabel = if (syncedCloud) "Synced to cloud" else "Saved locally (syncs automatically)"
        postOrUpdateNotification(
            context = appContext,
            title = "✓ Saved $formattedAmt $kindLabel",
            shortText = "${parsed.title} (${parsed.paymentMode}) • Add another below",
            expandedText = "✓ Recorded $formattedAmt $kindLabel — ${parsed.title} (${parsed.paymentMode}).\n$syncLabel. Use + Add Sale or + Add Expense below to add more.",
            silentUpdate = true
        )
        return parsed
    }

    fun showReminderNotification(
        context: Context,
        forceTest: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!forceTest && !isEnabled(context)) return false
        ensureNotificationChannel(context)

        if (!hasNotificationPermission(context)) {
            Log.w(TAG, "POST_NOTIFICATIONS permission missing; skipping reminder notification")
            return false
        }

        val today = todayKey(nowMillis)
        if (!forceTest) {
            val lastFired = prefs(context).getString(KEY_LAST_FIRED_DATE, null)
            if (lastFired == today) {
                Log.d(TAG, "Daily reminder already shown today ($today); rescheduling for tomorrow")
                scheduleNextDay(context, nowMillis)
                return false
            }
            prefs(context).edit().putString(KEY_LAST_FIRED_DATE, today).apply()
        }

        return postOrUpdateNotification(
            context = context,
            title = context.getString(R.string.daily_reminder_title),
            shortText = context.getString(R.string.daily_reminder_body),
            expandedText = context.getString(R.string.daily_reminder_expanded),
            silentUpdate = false
        )
    }

    private fun postOrUpdateNotification(
        context: Context,
        title: String,
        shortText: String,
        expandedText: String,
        silentUpdate: Boolean
    ): Boolean {
        ensureNotificationChannel(context)
        if (!hasNotificationPermission(context)) return false

        val tapIntent = Intent(context.applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_ROUTE, ROUTE_DAILY_CASHFLOW)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context.applicationContext,
            REQUEST_CODE_OPEN_APP,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val saleRemoteInput = RemoteInput.Builder(KEY_SALE_INPUT)
            .setLabel(context.getString(R.string.daily_reminder_hint_sale))
            .build()
        val saleAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notification_reminder,
            context.getString(R.string.daily_reminder_action_sale),
            buildReplyPendingIntent(context, ACTION_QUICK_ADD_SALE, REQUEST_CODE_QUICK_SALE)
        )
            .addRemoteInput(saleRemoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val expenseRemoteInput = RemoteInput.Builder(KEY_EXPENSE_INPUT)
            .setLabel(context.getString(R.string.daily_reminder_hint_expense))
            .build()
        val expenseAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notification_reminder,
            context.getString(R.string.daily_reminder_action_expense),
            buildReplyPendingIntent(context, ACTION_QUICK_ADD_EXPENSE, REQUEST_CODE_QUICK_EXPENSE)
        )
            .addRemoteInput(expenseRemoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val largeLogo = buildAppLogoLargeIcon(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_reminder)
            .setColor(0xFFEA580C.toInt())
            .setContentTitle(title)
            .setContentText(shortText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(silentUpdate)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(saleAction)
            .addAction(expenseAction)
        if (largeLogo != null) {
            builder.setLargeIcon(largeLogo)
        }

        if (!silentUpdate) {
            builder.setDefaults(NotificationCompat.DEFAULT_ALL)
        } else {
            builder.setSilent(true)
        }

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission denied when posting reminder", e)
            false
        }
    }

    private fun buildAppLogoLargeIcon(context: Context): Bitmap? {
        return try {
            val size = 192
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val radius = size / 2f

            val clipPath = Path().apply {
                addCircle(radius, radius, radius, Path.Direction.CW)
            }
            canvas.save()
            canvas.clipPath(clipPath)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawCircle(radius, radius, radius, bgPaint)

            val logoDrawable = ContextCompat.getDrawable(context, R.drawable.ic_app_logo_foreground)
                ?: ContextCompat.getDrawable(context, R.mipmap.ic_launcher_round)
                ?: return null
            val inset = (size * 0.14f).toInt()
            logoDrawable.setBounds(inset, inset, size - inset, size - inset)
            logoDrawable.draw(canvas)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE2E8F0.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawCircle(radius, radius, radius - 1.5f, borderPaint)
            canvas.restore()
            bitmap
        } catch (e: Exception) {
            Log.w(TAG, "Failed to render app logo large icon for notification", e)
            null
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
