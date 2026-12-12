package com.example.widget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.MainActivity
import com.example.R
import com.example.data.auth.AuthManager
import com.example.data.local.AppDatabase
import com.example.data.model.DailyCashflowRecord
import com.example.data.model.SyncQueueItem
import com.example.data.pref.AppSettingsManager
import com.example.data.repository.StockRepository
import com.example.notifications.DailyReminderScheduler
import com.example.ui.theme.AstryxTokens
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.StockManagerTheme
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class WidgetQuickCashflowActivity : ComponentActivity() {

    private val initialTypeState = mutableStateOf("SALE")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyIntentExtras(intent)

        val themePrefs = getSharedPreferences("theme_prefs", Context.MODE_PRIVATE)
        val savedThemeMode = themePrefs.getString("theme_mode", "system") ?: "system"
        val savedThemeColor = themePrefs.getString("theme_color", "#EA580C") ?: "#EA580C"

        setContent {
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (savedThemeMode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val allRecords by remember {
                AppDatabase.getDatabase(applicationContext).dailyCashflowDao().getAllCashflow()
            }.collectAsState(initial = emptyList())
            val todaySummary = remember(allRecords) {
                DailyCashflowWidgetProvider.computeTodaySummary(allRecords)
            }
            val incomingType by initialTypeState

            StockManagerTheme(darkTheme = darkTheme, customThemeColor = savedThemeColor) {
                WidgetQuickCashflowOverlayScreen(
                    initialType = incomingType,
                    todaySummary = todaySummary,
                    onSave = { record ->
                        scope.launch {
                            saveQuickCashflowRecord(applicationContext, record)
                            val kind = if (record.type == "SALE") {
                                getString(R.string.daily_cashflow_widget_type_sale)
                            } else {
                                getString(R.string.daily_cashflow_widget_type_expense)
                            }
                            val formatted = DailyCashflowWidgetProvider.formatWidgetInr(record.amount)
                            Toast.makeText(
                                context,
                                getString(R.string.daily_cashflow_widget_saved_toast, formatted, kind),
                                Toast.LENGTH_SHORT
                            ).show()
                            finish()
                        }
                    },
                    onOpenHistory = {
                        val mainIntent = Intent(this@WidgetQuickCashflowActivity, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra(
                                DailyReminderScheduler.EXTRA_OPEN_ROUTE,
                                DailyReminderScheduler.ROUTE_DAILY_CASHFLOW
                            )
                        }
                        startActivity(mainIntent)
                        finish()
                    },
                    onDismiss = { finish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentExtras(intent)
    }

    private fun applyIntentExtras(intent: Intent?) {
        val rawType = intent?.getStringExtra(EXTRA_INITIAL_TYPE).orEmpty()
        initialTypeState.value = normalizeEntryType(rawType)
    }

    companion object {
        const val EXTRA_INITIAL_TYPE = "extra_widget_cashflow_type"
        const val DEFAULT_SALE_CATEGORY = "Counter Sale"
        const val DEFAULT_EXPENSE_CATEGORY = "Product Purchase (No GST)"

        val SALE_CATEGORIES = listOf(
            DEFAULT_SALE_CATEGORY,
            "Wholesale",
            "Retail",
            "Services",
            "Custom Work",
            "Other Sale"
        )

        val EXPENSE_CATEGORIES = listOf(
            DEFAULT_EXPENSE_CATEGORY,
            "Stock Purchase",
            "Transport/Freight",
            "Shop Rent",
            "Electricity",
            "Staff Salary",
            "Tea & Snacks",
            "Maintenance",
            "Packaging",
            "Tools",
            "Stationery",
            "Other Expense"
        )

        val PAYMENT_MODES = listOf("Cash", "UPI", "Card", "Bank Transfer", "Cheque")
        val QUICK_ADD_AMOUNTS = listOf(100, 500, 1000, 5000)

        private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val cashflowListAdapter by lazy {
            val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
            val listType = Types.newParameterizedType(List::class.java, DailyCashflowRecord::class.java)
            moshi.adapter<List<DailyCashflowRecord>>(listType)
        }

        internal fun normalizeEntryType(raw: String): String =
            if (raw.equals("EXPENSE", ignoreCase = true)) "EXPENSE" else "SALE"

        internal fun sanitizeAmountInput(input: String): String {
            val filtered = input.filter { it.isDigit() || it == '.' }
            val dotIndex = filtered.indexOf('.')
            if (dotIndex < 0) return filtered.take(10)
            val whole = filtered.substring(0, dotIndex).take(10)
            val fraction = filtered.substring(dotIndex + 1).replace(".", "").take(2)
            return "$whole.$fraction"
        }

        internal fun buildCashflowRecord(
            type: String,
            amount: Double,
            category: String,
            paymentMode: String,
            note: String,
            nowMillis: Long = System.currentTimeMillis()
        ): DailyCashflowRecord {
            val normalizedType = normalizeEntryType(type)
            val defaultCategory = if (normalizedType == "SALE") {
                DEFAULT_SALE_CATEGORY
            } else {
                DEFAULT_EXPENSE_CATEGORY
            }
            val cleanCategory = category.trim().ifBlank { defaultCategory }
            val cleanNote = note.trim().take(200)
            val cleanTitle = cleanNote.ifBlank { cleanCategory }.take(80)
            val cleanMode = paymentMode.trim().ifBlank { "Cash" }
            val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))
            val createdAtStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(nowMillis))

            return DailyCashflowRecord(
                id = UUID.randomUUID().toString(),
                type = normalizedType,
                amount = amount,
                title = cleanTitle,
                category = cleanCategory,
                paymentMode = cleanMode,
                date = dateStr,
                note = cleanNote,
                createdAt = createdAtStr
            )
        }

        internal suspend fun saveQuickCashflowRecord(
            context: Context,
            record: DailyCashflowRecord,
            nowMillis: Long = System.currentTimeMillis()
        ) {
            val appContext = context.applicationContext
            withContext(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(appContext)
                db.dailyCashflowDao().insert(record)
                db.syncQueueDao().insert(
                    SyncQueueItem(
                        type = "upsertCashflow",
                        payloadJson = cashflowListAdapter.toJson(listOf(record)),
                        timestamp = nowMillis
                    )
                )
            }
            DailyCashflowWidgetProvider.notifyDataChanged(appContext)

            // Flush to cloud asynchronously without delaying dismissal of the floating overlay
            syncScope.launch {
                try {
                    val authManager = AuthManager(appContext)
                    if (authManager.isAuthed.value && authManager.activeTeam.value != null) {
                        val repo = StockRepository(
                            context = appContext,
                            database = AppDatabase.getDatabase(appContext),
                            authManager = authManager,
                            appSettingsManager = AppSettingsManager(appContext)
                        )
                        repo.flushQueue()
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }
}

@Composable
fun WidgetQuickCashflowOverlayScreen(
    initialType: String = "SALE",
    todaySummary: TodayCashflowSummary,
    onSave: (DailyCashflowRecord) -> Unit,
    onOpenHistory: () -> Unit,
    onDismiss: () -> Unit
) {
    val ext = LocalExtendedColors.current
    var entryType by remember(initialType) {
        mutableStateOf(WidgetQuickCashflowActivity.normalizeEntryType(initialType))
    }
    var amountText by remember { mutableStateOf("") }
    var saleCategory by remember { mutableStateOf(WidgetQuickCashflowActivity.DEFAULT_SALE_CATEGORY) }
    var expenseCategory by remember { mutableStateOf(WidgetQuickCashflowActivity.DEFAULT_EXPENSE_CATEGORY) }
    var paymentMode by remember { mutableStateOf("Cash") }
    var note by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val isSale = entryType == "SALE"
    val accentColor = if (isSale) ext.positive else ext.danger
    val accentContainer = if (isSale) ext.positiveContainer else ext.dangerContainer
    val categories = if (isSale) {
        WidgetQuickCashflowActivity.SALE_CATEGORIES
    } else {
        WidgetQuickCashflowActivity.EXPENSE_CATEGORIES
    }
    val selectedCategory = if (isSale) saleCategory else expenseCategory
    val invalidAmountMessage = stringResource(R.string.daily_cashflow_widget_invalid_amount)

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    fun submit() {
        if (isSaving) return
        val parsed = amountText.trim().toDoubleOrNull()
        if (parsed == null || parsed <= 0.0 || !parsed.isFinite()) {
            errorText = invalidAmountMessage
            return
        }
        isSaving = true
        errorText = null
        val record = WidgetQuickCashflowActivity.buildCashflowRecord(
            type = entryType,
            amount = parsed,
            category = selectedCategory,
            paymentMode = paymentMode,
            note = note
        )
        onSave(record)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .testTag("widget_quick_cashflow_card"),
            shape = RoundedCornerShape(AstryxTokens.RadiusPage),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, ext.borderEmphasized),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(accentContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isSale) {
                                    Icons.AutoMirrored.Filled.TrendingUp
                                } else {
                                    Icons.AutoMirrored.Filled.TrendingDown
                                },
                                contentDescription = if (isSale) {
                                    stringResource(R.string.daily_cashflow_widget_type_sale)
                                } else {
                                    stringResource(R.string.daily_cashflow_widget_type_expense)
                                },
                                tint = accentColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(
                                    if (isSale) {
                                        R.string.daily_cashflow_widget_overlay_sale_title
                                    } else {
                                        R.string.daily_cashflow_widget_overlay_expense_title
                                    }
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(
                                    R.string.daily_cashflow_widget_today_strip,
                                    DailyCashflowWidgetProvider.formatWidgetInr(todaySummary.totalSales),
                                    DailyCashflowWidgetProvider.formatWidgetInr(todaySummary.totalExpenses)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("widget_quick_cashflow_today_strip")
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("widget_cashflow_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.daily_cashflow_widget_close_desc),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Sale / Expense Segmented Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QuickTypeToggleChip(
                        label = stringResource(R.string.daily_cashflow_widget_type_sale),
                        selected = isSale,
                        activeColor = ext.positive,
                        borderColor = ext.borderSubtle,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("widget_cashflow_toggle_sale"),
                        onClick = {
                            entryType = "SALE"
                            errorText = null
                        }
                    )
                    QuickTypeToggleChip(
                        label = stringResource(R.string.daily_cashflow_widget_type_expense),
                        selected = !isSale,
                        activeColor = ext.danger,
                        borderColor = ext.borderSubtle,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("widget_cashflow_toggle_expense"),
                        onClick = {
                            entryType = "EXPENSE"
                            errorText = null
                        }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Large Amount Input
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { raw ->
                        amountText = WidgetQuickCashflowActivity.sanitizeAmountInput(raw)
                        if (errorText != null) errorText = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("widget_cashflow_amount_input"),
                    singleLine = true,
                    isError = errorText != null,
                    textStyle = TextStyle(
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    prefix = {
                        Text(
                            text = "₹ ",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentColor
                        )
                    },
                    placeholder = {
                        Text(
                            text = "0",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        )
                    },
                    supportingText = errorText?.let { msg ->
                        {
                            Text(
                                text = msg,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    shape = RoundedCornerShape(AstryxTokens.RadiusContainer),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = ext.borderEmphasized,
                        cursorColor = accentColor
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Quick Additive Amount Chips
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(WidgetQuickCashflowActivity.QUICK_ADD_AMOUNTS, key = { it }) { delta ->
                        val label = when (delta) {
                            1000 -> "+₹1k"
                            5000 -> "+₹5k"
                            else -> "+₹$delta"
                        }
                        Surface(
                            shape = RoundedCornerShape(AstryxTokens.RadiusInner),
                            color = accentContainer.copy(alpha = 0.7f),
                            modifier = Modifier
                                .heightIn(min = 34.dp)
                                .clip(RoundedCornerShape(AstryxTokens.RadiusInner))
                                .clickable {
                                    val current = amountText.toDoubleOrNull() ?: 0.0
                                    val updated = current + delta
                                    amountText = if (updated % 1.0 == 0.0) {
                                        updated.toLong().toString()
                                    } else {
                                        String.format(Locale.US, "%.2f", updated)
                                    }
                                    errorText = null
                                }
                                .testTag("widget_cashflow_quick_amount_$delta")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor
                                )
                            }
                        }
                    }
                    if (amountText.isNotEmpty()) {
                        item(key = "clear_amt") {
                            Surface(
                                shape = RoundedCornerShape(AstryxTokens.RadiusInner),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .heightIn(min = 34.dp)
                                    .clip(RoundedCornerShape(AstryxTokens.RadiusInner))
                                    .clickable {
                                        amountText = ""
                                        errorText = null
                                    }
                                    .testTag("widget_cashflow_clear_amount")
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.daily_cashflow_widget_clear),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Category Chips
                Text(
                    text = stringResource(R.string.daily_cashflow_widget_category_label),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(5.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(categories, key = { it }) { cat ->
                        val selected = selectedCategory.equals(cat, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(AstryxTokens.RadiusElement),
                            color = if (selected) accentColor else MaterialTheme.colorScheme.surfaceVariant,
                            border = if (selected) null else BorderStroke(1.dp, ext.borderSubtle),
                            modifier = Modifier
                                .heightIn(min = 34.dp)
                                .clip(RoundedCornerShape(AstryxTokens.RadiusElement))
                                .clickable {
                                    if (isSale) saleCategory = cat else expenseCategory = cat
                                }
                                .testTag("widget_cashflow_cat_$cat")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = cat,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Payment Mode Chips
                Text(
                    text = stringResource(R.string.daily_cashflow_widget_payment_label),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(5.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(WidgetQuickCashflowActivity.PAYMENT_MODES, key = { it }) { mode ->
                        val selected = paymentMode == mode
                        Surface(
                            shape = RoundedCornerShape(AstryxTokens.RadiusElement),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = if (selected) null else BorderStroke(1.dp, ext.borderSubtle),
                            modifier = Modifier
                                .heightIn(min = 34.dp)
                                .clip(RoundedCornerShape(AstryxTokens.RadiusElement))
                                .clickable { paymentMode = mode }
                                .testTag("widget_cashflow_mode_$mode")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Optional Note Input
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(200) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("widget_cashflow_note_input"),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = stringResource(
                                if (isSale) {
                                    R.string.daily_cashflow_widget_note_sale_hint
                                } else {
                                    R.string.daily_cashflow_widget_note_expense_hint
                                }
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    shape = RoundedCornerShape(AstryxTokens.RadiusContainer),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = ext.borderEmphasized
                    )
                )

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = ext.borderSubtle)
                Spacer(modifier = Modifier.height(10.dp))

                // Footer Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onOpenHistory,
                        shape = RoundedCornerShape(AstryxTokens.RadiusContainer),
                        border = BorderStroke(1.dp, ext.borderEmphasized),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("widget_cashflow_open_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.daily_cashflow_widget_history),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = { submit() },
                        enabled = !isSaving,
                        shape = RoundedCornerShape(AstryxTokens.RadiusContainer),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("widget_cashflow_save_button")
                    ) {
                        Text(
                            text = stringResource(
                                if (isSale) {
                                    R.string.daily_cashflow_widget_save_sale
                                } else {
                                    R.string.daily_cashflow_widget_save_expense
                                }
                            ),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickTypeToggleChip(
    label: String,
    selected: Boolean,
    activeColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(AstryxTokens.RadiusContainer),
        color = if (selected) activeColor else MaterialTheme.colorScheme.surfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, borderColor),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(AstryxTokens.RadiusContainer))
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}
