package com.example.widget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.MainActivity
import com.example.R
import com.example.data.auth.AuthManager
import com.example.data.local.AppDatabase
import com.example.data.model.Item
import com.example.data.pref.AppSettingsManager
import com.example.data.repository.StockRepository
import com.example.ui.components.AstryxButton
import com.example.ui.components.AstryxButtonSize
import com.example.ui.components.AstryxButtonVariant
import com.example.ui.theme.AstryxTokens
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.StockManagerTheme
import com.example.util.ItemSearchMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class WidgetItemSearchActivity : ComponentActivity() {

    private val initialQueryState = mutableStateOf("")
    private val voiceTriggerNonce = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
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
            val settingsManager = remember { AppSettingsManager(context.applicationContext) }
            val itemsFlow = remember {
                AppDatabase.getDatabase(applicationContext).itemDao().getAllItems()
            }
            val observedItems by itemsFlow.collectAsState(initial = null)
            val allItems = observedItems ?: emptyList()
            val isLoaded = observedItems != null
            var isSyncingCloud by remember { mutableStateOf(false) }

            suspend fun syncFromCloudIfPossible() {
                if (isSyncingCloud) return
                isSyncingCloud = true
                try {
                    withContext(Dispatchers.IO) {
                        val authManager = AuthManager(applicationContext)
                        if (authManager.isAuthed.value && authManager.activeTeam.value != null) {
                            val repo = StockRepository(
                                context = applicationContext,
                                database = AppDatabase.getDatabase(applicationContext),
                                authManager = authManager,
                                appSettingsManager = settingsManager
                            )
                            repo.loadFromRemote()
                            ItemSearchWidgetProvider.notifyDataChanged(applicationContext)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    isSyncingCloud = false
                }
            }

            // If local DB is currently empty when opening from home widget, try a background cloud sync
            LaunchedEffect(isLoaded) {
                if (isLoaded && allItems.isEmpty()) {
                    syncFromCloudIfPossible()
                }
            }

            val incomingQuery by initialQueryState
            val voiceNonce by voiceTriggerNonce

            StockManagerTheme(darkTheme = darkTheme, customThemeColor = savedThemeColor) {
                WidgetItemSearchOverlayScreen(
                    allItems = allItems,
                    isLoaded = isLoaded,
                    isSyncing = isSyncingCloud,
                    settingsManager = settingsManager,
                    initialQuery = incomingQuery,
                    voiceTriggerNonce = voiceNonce,
                    onRefreshCatalog = {
                        scope.launch { syncFromCloudIfPossible() }
                    },
                    onOpenItem = { item, activeQuery ->
                        if (activeQuery.isNotBlank()) {
                            WidgetSearchPreferences.addRecentQuery(context, activeQuery)
                        }
                        launchMainWithExtra(
                            key = ItemSearchWidgetProvider.EXTRA_WIDGET_OPEN_ITEM_ID,
                            value = item.id
                        )
                    },
                    onOpenInItems = { activeQuery ->
                        if (activeQuery.isNotBlank()) {
                            WidgetSearchPreferences.addRecentQuery(context, activeQuery)
                        }
                        launchMainWithExtra(
                            key = ItemSearchWidgetProvider.EXTRA_WIDGET_OPEN_SEARCH_QUERY,
                            value = activeQuery
                        )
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
        val nextQuery = intent?.getStringExtra(EXTRA_INITIAL_QUERY).orEmpty()
        initialQueryState.value = nextQuery
        if (intent?.getBooleanExtra(EXTRA_START_VOICE, false) == true) {
            voiceTriggerNonce.intValue += 1
        }
    }

    private fun launchMainWithExtra(key: String, value: String) {
        val mainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(key, value)
        }
        startActivity(mainIntent)
        finish()
    }

    companion object {
        const val EXTRA_INITIAL_QUERY = "extra_widget_initial_query"
        const val EXTRA_START_VOICE = "extra_widget_start_voice"
    }
}

@Composable
fun WidgetItemSearchOverlayScreen(
    allItems: List<Item>,
    isLoaded: Boolean,
    settingsManager: AppSettingsManager,
    initialQuery: String = "",
    startVoiceImmediately: Boolean = false,
    voiceTriggerNonce: Int = if (startVoiceImmediately) 1 else 0,
    isSyncing: Boolean = false,
    onRefreshCatalog: (() -> Unit)? = null,
    onOpenItem: (Item, String) -> Unit,
    onOpenInItems: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var stockFilter by remember { mutableStateOf(WidgetStockFilter.ALL) }
    var pinnedQuery by remember { mutableStateOf(WidgetSearchPreferences.getPinnedQuery(context)) }
    var recentQueries by remember { mutableStateOf(WidgetSearchPreferences.getRecentQueries(context)) }

    // Synchronous derivation so typing filters immediately with zero coroutine delay or cancellation races
    val filteredResults = remember(allItems, query, stockFilter, settingsManager) {
        val statusFiltered = WidgetSearchPreferences.filterByStockStatus(
            items = allItems,
            settingsManager = settingsManager,
            stockFilter = stockFilter
        )
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            statusFiltered.take(50)
        } else {
            statusFiltered.mapNotNull { item ->
                val score = ItemSearchMatcher.matchScore(item, trimmed)
                if (score > 0) item to score else null
            }.sortedByDescending { it.second }
                .map { it.first }
                .take(50)
        }
    }

    val focusRequester = remember { FocusRequester() }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val normalized = ItemSearchMatcher.normalizeVoiceInput(spoken)
                query = normalized
                WidgetSearchPreferences.addRecentQuery(context, normalized)
                recentQueries = WidgetSearchPreferences.getRecentQueries(context)
            }
        }
    }

    fun triggerVoiceSearch() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak item name, code, or size")
            }
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                "Voice recognition is not available on this device",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    LaunchedEffect(voiceTriggerNonce) {
        if (voiceTriggerNonce > 0) {
            triggerVoiceSearch()
        } else {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val ext = LocalExtendedColors.current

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
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 580.dp)
                .heightIn(max = 640.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .testTag("widget_search_dialog_card"),
            shape = RoundedCornerShape(AstryxTokens.RadiusPage),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, ext.borderEmphasized),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                // Header row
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
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Inventory2,
                                contentDescription = "Stock Search",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.item_search_overlay_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when {
                                    isSyncing -> "Syncing inventory…"
                                    !isLoaded -> "Loading items…"
                                    else -> "${filteredResults.size} of ${allItems.size} items"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onRefreshCatalog != null) {
                            IconButton(
                                onClick = onRefreshCatalog,
                                enabled = !isSyncing,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("widget_search_sync_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Refresh items",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        val cleanQuery = query.trim()
                        val isCurrentlyPinned = cleanQuery.isNotBlank() &&
                            pinnedQuery.equals(cleanQuery, ignoreCase = true)

                        if (cleanQuery.isNotBlank() || pinnedQuery.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    if (isCurrentlyPinned || cleanQuery.isBlank()) {
                                        WidgetSearchPreferences.setPinnedQuery(context, "", activatePinnedFilter = false)
                                        pinnedQuery = ""
                                        Toast.makeText(context, "Unpinned query from widget", Toast.LENGTH_SHORT).show()
                                    } else {
                                        WidgetSearchPreferences.setPinnedQuery(context, cleanQuery, activatePinnedFilter = true)
                                        WidgetSearchPreferences.addRecentQuery(context, cleanQuery)
                                        pinnedQuery = cleanQuery
                                        recentQueries = WidgetSearchPreferences.getRecentQueries(context)
                                        Toast.makeText(context, "Pinned \"$cleanQuery\" to widget", Toast.LENGTH_SHORT).show()
                                    }
                                    ItemSearchWidgetProvider.notifyDataChanged(context)
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("widget_search_pin_button")
                            ) {
                                Icon(
                                    imageVector = if (isCurrentlyPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                    contentDescription = if (isCurrentlyPinned) "Unpin query from widget" else "Pin query to widget",
                                    tint = if (isCurrentlyPinned || pinnedQuery.isNotBlank()) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("widget_search_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close Search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (isSyncing) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Search TextField
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("widget_search_input"),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "Name, code, size (20L), brand, shelf…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Search",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (query.isNotEmpty()) {
                                IconButton(
                                    onClick = { query = "" },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("widget_search_clear_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(
                                onClick = { triggerVoiceSearch() },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("widget_search_voice_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Mic,
                                    contentDescription = "Voice search",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            filteredResults.firstOrNull()?.let { firstItem ->
                                onOpenItem(firstItem, query.trim())
                            }
                        }
                    ),
                    shape = RoundedCornerShape(AstryxTokens.RadiusContainer),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = ext.borderEmphasized
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Stock filter pills
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(WidgetStockFilter.entries) { filter ->
                        val selected = stockFilter == filter
                        Surface(
                            shape = RoundedCornerShape(AstryxTokens.RadiusElement),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            border = if (selected) null else BorderStroke(1.dp, ext.borderSubtle),
                            modifier = Modifier
                                .heightIn(min = 34.dp)
                                .clip(RoundedCornerShape(AstryxTokens.RadiusElement))
                                .clickable { stockFilter = filter }
                                .testTag("widget_filter_chip_${filter.name.lowercase()}")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = filter.label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                // Recent searches row (compact single row when query is empty & recent queries exist)
                if (query.isBlank() && recentQueries.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        item {
                            TextButton(
                                onClick = {
                                    WidgetSearchPreferences.clearRecentQueries(context)
                                    recentQueries = emptyList()
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.testTag("widget_clear_recent_button")
                            ) {
                                Text(
                                    text = "Clear",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        items(recentQueries) { recent ->
                            Surface(
                                shape = RoundedCornerShape(AstryxTokens.RadiusInner),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AstryxTokens.RadiusInner))
                                    .clickable { query = recent }
                            ) {
                                Text(
                                    text = recent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = ext.borderSubtle)
                Spacer(modifier = Modifier.height(8.dp))

                // Results list - always given guaranteed visible minimum height even with keyboard open
                if (isLoaded && filteredResults.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 110.dp)
                            .weight(1f, fill = false)
                            .padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = when {
                                    allItems.isEmpty() -> "No inventory items cached yet"
                                    query.isBlank() -> "No matching stock items"
                                    else -> "No items found for \"$query\""
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (allItems.isEmpty()) {
                                    "Open Stock or tap Refresh to load your catalog"
                                } else {
                                    "Try code, brand, size (20l), shelf, or switch filter"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp)
                            .weight(1f, fill = false)
                            .testTag("widget_search_results_list"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredResults, key = { it.id }) { item ->
                            WidgetSearchResultRow(
                                item = item,
                                settingsManager = settingsManager,
                                onClick = { onOpenItem(item, query.trim()) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = ext.borderSubtle)
                Spacer(modifier = Modifier.height(8.dp))

                // Bottom footer: Pinned indicator + Open in Items button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pinnedQuery.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .padding(end = 8.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { query = pinnedQuery }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PushPin,
                                    contentDescription = "Pinned widget filter",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Widget: $pinnedQuery",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    AstryxButton(
                        text = stringResource(R.string.item_search_open_in_items),
                        leadingIcon = Icons.AutoMirrored.Filled.OpenInNew,
                        variant = AstryxButtonVariant.Secondary,
                        size = AstryxButtonSize.Sm,
                        modifier = Modifier.testTag("widget_open_in_items_button"),
                        onClick = { onOpenInItems(query.trim()) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetSearchResultRow(
    item: Item,
    settingsManager: AppSettingsManager,
    onClick: () -> Unit
) {
    val ext = LocalExtendedColors.current
    val badgeColors = when {
        item.qty <= 0.0 -> ext.dangerContainer to ext.danger
        settingsManager.isLowStockOnly(item) -> ext.warningContainer to ext.warning
        else -> ext.positiveContainer to ext.positive
    }
    val meta = remember(item.id, item.code, item.brand, item.size, item.shelfLocation, item.type, item.unit) {
        ItemSearchRemoteViewsFactory.buildMetaSummary(item)
    }
    val priceFormatted = remember(item.cost) {
        "Cost ₹${ItemSearchRemoteViewsFactory.formatCompactNumber(item.cost)}"
    }
    val qtyFormatted = remember(item.qty, item.unit) {
        if (item.qty <= 0.0) {
            "OUT • 0 ${item.unit}"
        } else {
            "${ItemSearchRemoteViewsFactory.formatCompactNumber(item.qty)} ${item.unit}"
        }
    }

    Surface(
        shape = RoundedCornerShape(AstryxTokens.RadiusElement),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, ext.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(AstryxTokens.RadiusElement))
            .clickable(onClick = onClick)
            .testTag("widget_search_item_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = priceFormatted,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(3.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeColors.first)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = qtyFormatted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeColors.second
                    )
                }
            }
        }
    }
}
