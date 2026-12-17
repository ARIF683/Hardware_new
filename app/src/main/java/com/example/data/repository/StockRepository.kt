package com.example.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.data.auth.AuthManager
import com.example.data.local.AppDatabase
import com.example.data.model.BakiCapture
import com.example.data.model.ColorTintLog
import com.example.data.model.DailyCashflowRecord
import com.example.data.model.GstBillRecord
import com.example.data.model.Item
import com.example.data.model.LedgerAccount
import com.example.data.model.PurchaseLine
import com.example.data.model.PurchaseRecord
import com.example.data.model.SyncQueueItem
import com.example.data.model.TransactionRecord
import com.example.data.pref.AppSettingsManager
import com.example.data.pref.BankingPreferenceManager
import com.example.data.pref.FestivalPreferenceManager
import com.example.data.pref.FestivalStudioCodec
import com.example.data.pref.FestivalStudioConfig
import com.example.data.pref.LogoPreferenceManager
import com.example.data.pref.StoreProfilePreferenceManager
import com.example.data.remote.RemoteStoreProfile
import com.example.data.remote.StoreProfileSyncCodec
import com.example.data.remote.SupabaseClient
import com.example.util.DateTimeHelper
import com.example.util.KhataAccountMeta
import com.example.util.KhataBalanceHelper
import com.example.util.KhataEntryMeta
import com.example.util.KhataMath
import com.example.util.KhataMetaCodec
import java.io.File
import kotlin.math.abs
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.WebSocket
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class BillRowData(
    val id: String = "",
    val name: String,
    val rate: Double,
    val qty: Double,
    val type: String = "",
    val brand: String = "",
    val size: String = "",
    val unit: String = "pcs",
    val matchedItem: Item? = null,
    val include: Boolean = true,
    val updateCost: Boolean = true,
    val updateStock: Boolean = true,
    val sellingPrice: Double = 0.0,
    val updateSellingPrice: Boolean = false,
    val packSize: String = "",
    val confidence: String = "auto",
    val rawParticulars: String = "",
    val reportedAmount: Double = 0.0,
    val mathMismatch: Boolean = false
)



    

class StockRepository(
    private val context: Context,
    private val database: AppDatabase = AppDatabase.getDatabase(context),
    private val supabaseClient: SupabaseClient = SupabaseClient(),
    private val authManager: AuthManager = AuthManager(context),
    val appSettingsManager: AppSettingsManager = AppSettingsManager(context)
) {
    private val tag = "StockRepository"
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val logoPreferenceManager by lazy { LogoPreferenceManager(context) }
    private val bankingPreferenceManager by lazy { BankingPreferenceManager(context) }
    private val storeProfilePreferenceManager by lazy { StoreProfilePreferenceManager(context) }
    private val festivalPreferenceManager by lazy { FestivalPreferenceManager(context) }
    @Volatile
    private var lastKnownRemoteProfile: RemoteStoreProfile? = null

    init {
        supabaseClient.configureAuth(
            accessTokenProvider = { authManager.activeAccessToken() },
            onRefreshSession = { authManager.refreshSessionBlocking() },
            onRefreshSessionWithToken = { failed -> authManager.refreshSessionBlocking(failed) }
        )
        supabaseClient.configureTeamProvider { authManager.activeTeam.value?.id }
        authManager.onSessionClearedListener = {
            pauseBackgroundWork()
            lastKnownRemoteProfile = null
        }
    }

    val allItems: Flow<List<Item>> = database.itemDao().getAllItems()
    val allTransactions: Flow<List<TransactionRecord>> = database.transactionDao().getAllTransactions()
    val recentTransactions: Flow<List<TransactionRecord>> = database.transactionDao().getRecentTransactions(5)
    val allTintLogs: Flow<List<ColorTintLog>> = database.colorTintDao().getAllTintLogs()
    val pendingQueueCount: Flow<Int> = database.syncQueueDao().getCountFlow()

    val allAuditLogs: Flow<List<com.example.data.local.AuditLogEntity>> = database.auditLogDao().getAllAuditLogs()

    suspend fun recordAudit(action: String, details: String) {
        val email = authManager.currentUserEmail.value?.trim()?.takeIf { it.isNotBlank() } ?: "system@hardware.com"
        val record = com.example.data.model.AuditLogRecord(
            id = "audit_${UUID.randomUUID()}",
            userEmail = email,
            action = action,
            details = details,
            createdAt = nowIso()
        )
        try {
            database.auditLogDao().insertAuditLog(
                com.example.data.local.AuditLogEntity(
                    id = record.id,
                    userEmail = record.userEmail,
                    action = record.action,
                    details = record.details,
                    createdAt = record.createdAt
                )
            )
            enqueueOp("audit", auditLogAdapter.toJson(record))
        } catch (e: Exception) {
            Log.w(tag, "Failed to record audit log: ${e.message}")
        }
    }

    suspend fun syncAuditLogsFromCloud() = withContext(Dispatchers.IO) {
        if (!authManager.isAdmin.value || !supabaseClient.isConfigured()) return@withContext
        try {
            val remoteLogs = supabaseClient.fetchAllAuditLogs()
            if (remoteLogs.isNotEmpty()) {
                val entities = remoteLogs.map {
                    com.example.data.local.AuditLogEntity(
                        id = it.id,
                        userEmail = it.userEmail,
                        action = it.action,
                        details = it.details,
                        createdAt = it.createdAt
                    )
                }
                database.auditLogDao().insertAuditLogs(entities)
            }
        } catch (e: Exception) {
            Log.w(tag, "Failed to sync audit logs from cloud", e)
        }
    }

    suspend fun getAllItemsList(): List<Item> = database.itemDao().getAllItemsList()



    private fun notifySearchWidgetChanged() {
        com.example.widget.ItemSearchWidgetProvider.notifyDataChanged(context)
    }

    private fun notifyCashflowWidgetChanged() {
        com.example.widget.DailyCashflowWidgetProvider.notifyDataChanged(context)
    }

    suspend fun updateItem(item: Item) = withContext(Dispatchers.IO) {
        database.itemDao().insert(item)
        notifySearchWidgetChanged()
        recordAudit("UPDATE_ITEM", "Updated item: ${item.name} (Code: ${item.code})")
        enqueueOp("upsert", itemListAdapter.toJson(listOf(item)))
        flushQueue()
    }


    private val _syncStatus = MutableStateFlow("Connecting…")
    val syncStatus: StateFlow<String> = _syncStatus.asStateFlow()

    private val _isRealtimeLive = MutableStateFlow(false)
    val isRealtimeLive: StateFlow<Boolean> = _isRealtimeLive.asStateFlow()

    private var realtimeWs: WebSocket? = null
    private var isFlushing = false
    private var autoSyncJob: Job? = null
    @Volatile
    private var isPausedForBackground = false

    class SafeStringAdapter {
        @com.squareup.moshi.FromJson
        fun fromJson(reader: com.squareup.moshi.JsonReader): String {
            if (reader.peek() == com.squareup.moshi.JsonReader.Token.NULL) {
                reader.nextNull<Unit>()
                return ""
            }
            return reader.nextString()
        }

        @com.squareup.moshi.ToJson
        fun toJson(writer: com.squareup.moshi.JsonWriter, value: String?) {
            writer.value(value ?: "")
        }
    }

    private val moshi: Moshi = Moshi.Builder()
        .add(SafeStringAdapter())
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val itemListAdapter = moshi.adapter<List<Item>>(
        Types.newParameterizedType(List::class.java, Item::class.java)
    ).serializeNulls()
    private val txListAdapter = moshi.adapter<List<TransactionRecord>>(
        Types.newParameterizedType(List::class.java, TransactionRecord::class.java)
    ).serializeNulls()
    private val cashflowListAdapter = moshi.adapter<List<DailyCashflowRecord>>(
        Types.newParameterizedType(List::class.java, DailyCashflowRecord::class.java)
    ).serializeNulls()
    private val quotationListAdapter = moshi.adapter<List<com.example.data.model.QuotationRecord>>(
        Types.newParameterizedType(List::class.java, com.example.data.model.QuotationRecord::class.java)
    ).serializeNulls()
    private val ledgerAccountListAdapter = moshi.adapter<List<com.example.data.model.LedgerAccount>>(
        Types.newParameterizedType(List::class.java, com.example.data.model.LedgerAccount::class.java)
    ).serializeNulls()
    private val ledgerEntryListAdapter = moshi.adapter<List<com.example.data.model.LedgerEntry>>(
        Types.newParameterizedType(List::class.java, com.example.data.model.LedgerEntry::class.java)
    ).serializeNulls()
    private val purchaseAdapter = moshi.adapter(PurchaseRecord::class.java).serializeNulls()
    private val auditLogAdapter = moshi.adapter(com.example.data.model.AuditLogRecord::class.java).serializeNulls()
    private val gstBillListAdapter = moshi.adapter<List<GstBillRecord>>(
        Types.newParameterizedType(List::class.java, GstBillRecord::class.java)
    ).serializeNulls()
    private val colorTintLogListAdapter = moshi.adapter<List<ColorTintLog>>(
        Types.newParameterizedType(List::class.java, ColorTintLog::class.java)
    ).serializeNulls()

    init {
        if (authManager.isAuthed.value && authManager.activeTeam.value != null) {
            initRealtime()
            startPeriodicSync()
        }
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun nowIso(): String = DateTimeHelper.nowIso()

    private var reconnectJob: Job? = null

    fun isCloudConfigured(): Boolean = supabaseClient.isConfigured()

    @Synchronized
    fun initRealtime(force: Boolean = false) {
        if (isPausedForBackground && !force) return
        if (authManager.isAuthed.value && authManager.activeTeam.value == null) {
            try {
                realtimeWs?.close(1000, "no_team")
            } catch (_: Exception) {}
            realtimeWs = null
            _isRealtimeLive.value = false
            _syncStatus.value = "Select or create a team"
            return
        }
        if (!supabaseClient.isConfigured()) {
            _isRealtimeLive.value = false
            _syncStatus.value = "Local only · Set Supabase Secrets"
            // Call connectRealtime once only if needed to log single startup warning
            supabaseClient.connectRealtime(
                coroutineScope = repositoryScope,
                onStatusChanged = { _isRealtimeLive.value = false },
                onItemChanged = { _, _, _ -> },
                onClosedOrFailed = {}
            )
            return
        }
        if (realtimeWs != null && !force) return
        if (force) {
            try {
                realtimeWs?.close(1000, "reconnect")
            } catch (e: Exception) {
                Log.d(tag, "Failed closing previous realtime WebSocket on reconnect", e)
            }
            realtimeWs = null
        }
        reconnectJob?.cancel()

        realtimeWs = supabaseClient.connectRealtime(
            coroutineScope = repositoryScope,
            onStatusChanged = { live ->
                _isRealtimeLive.value = live
            },
            onItemChanged = { type, item, oldId ->
                repositoryScope.launch {
                    try {
                        val targetId = (item?.id ?: oldId)?.trim()
                        if (targetId.isNullOrEmpty()) {
                            if (type == "DELETE") loadFromRemote()
                            return@launch
                        }
                        val pending = database.syncQueueDao().getAll()
                        val hasPending = pending.any { q -> q.payloadJson.contains(targetId) }
                        if (hasPending) return@launch

                        when (type) {
                            "INSERT", "UPDATE" -> {
                                if (item != null) {
                                    val local = database.itemDao().getItemByIdOnce(item.id)
                                    if (local == null || item.updatedAt >= local.updatedAt) {
                                        val merged = if (item.price <= 0.0 && local != null && local.price > 0.0) {
                                            item.copy(
                                                price = local.price,
                                                cost = if (item.cost <= 0.0) local.cost else item.cost,
                                                shelfLocation = item.shelfLocation ?: local.shelfLocation,
                                                nfcTagId = item.nfcTagId ?: local.nfcTagId,
                                                secondaryUnit = item.secondaryUnit ?: local.secondaryUnit,
                                                conversionFactor = if (item.conversionFactor > 1.0) item.conversionFactor else local.conversionFactor,
                                                secondaryPrice = if (item.secondaryPrice > 0.0) item.secondaryPrice else local.secondaryPrice
                                            )
                                        } else {
                                            item.copy(
                                                shelfLocation = item.shelfLocation ?: local?.shelfLocation,
                                                nfcTagId = item.nfcTagId ?: local?.nfcTagId,
                                                secondaryUnit = item.secondaryUnit ?: local?.secondaryUnit,
                                                conversionFactor = if (item.conversionFactor > 1.0) item.conversionFactor else local?.conversionFactor ?: 1.0,
                                                secondaryPrice = if (item.secondaryPrice > 0.0) item.secondaryPrice else local?.secondaryPrice ?: 0.0
                                            )
                                        }
                                        database.itemDao().insert(merged)
                                        notifySearchWidgetChanged()
                                    }
                                }
                            }
                            "DELETE" -> {
                                database.itemDao().deleteById(targetId)
                                notifySearchWidgetChanged()
                                Log.d(tag, "Realtime removed item $targetId locally")
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(tag, "Error handling realtime event", e)
                    }
                }
            },
            onCashflowChanged = { type, cashflow, oldId ->
                repositoryScope.launch {
                    try {
                        val targetId = (cashflow?.id ?: oldId)?.trim()
                        if (targetId.isNullOrEmpty()) {
                            if (type == "DELETE") loadFromRemote()
                            return@launch
                        }
                        val pending = database.syncQueueDao().getAll()
                        val hasPending = pending.any { q -> q.payloadJson.contains(targetId) }
                        if (hasPending) return@launch

                        when (type) {
                            "INSERT", "UPDATE" -> {
                                if (cashflow != null) {
                                    database.dailyCashflowDao().insert(cashflow)
                                    notifyCashflowWidgetChanged()
                                }
                            }
                            "DELETE" -> {
                                database.dailyCashflowDao().deleteById(targetId)
                                notifyCashflowWidgetChanged()
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(tag, "Error handling realtime cashflow event", e)
                    }
                }
            },
            onQuotationChanged = { type, quotation, oldId ->
                repositoryScope.launch {
                    try {
                        val targetId = (quotation?.id ?: oldId)?.trim()
                        if (targetId.isNullOrEmpty()) {
                            if (type == "DELETE") loadFromRemote()
                            return@launch
                        }
                        val pending = database.syncQueueDao().getAll()
                        val hasPending = pending.any { q -> q.payloadJson.contains(targetId) }
                        if (hasPending) return@launch
                        when (type) {
                            "INSERT", "UPDATE" -> if (quotation != null) database.quotationDao().insert(quotation)
                            "DELETE" -> database.quotationDao().deleteById(targetId)
                        }
                    } catch (e: Exception) { Log.e(tag, "Error handling realtime quotation", e) }
                }
            },
            onLedgerAccountChanged = { type, account, oldId ->
                repositoryScope.launch {
                    try {
                        val targetId = (account?.id ?: oldId)?.trim()
                        if (targetId.isNullOrEmpty()) {
                            if (type == "DELETE") loadFromRemote()
                            return@launch
                        }
                        val pending = database.syncQueueDao().getAll()
                        val hasPending = pending.any { q -> q.payloadJson.contains(targetId) }
                        if (hasPending) return@launch
                        when (type) {
                            "INSERT", "UPDATE" -> if (account != null) database.ledgerDao().insertAccount(account)
                            "DELETE" -> database.ledgerDao().deleteAccountById(targetId)
                        }
                    } catch (e: Exception) { Log.e(tag, "Error handling realtime ledger account", e) }
                }
            },
            onLedgerEntryChanged = { type, entry, oldId ->
                repositoryScope.launch {
                    try {
                        val targetId = (entry?.id ?: oldId)?.trim()
                        if (targetId.isNullOrEmpty()) {
                            if (type == "DELETE") loadFromRemote()
                            return@launch
                        }
                        val pending = database.syncQueueDao().getAll()
                        val hasPending = pending.any { q -> q.payloadJson.contains(targetId) }
                        if (hasPending) return@launch
                        when (type) {
                            "INSERT", "UPDATE" -> if (entry != null) database.ledgerDao().insertEntry(entry)
                            "DELETE" -> database.ledgerDao().deleteEntryById(targetId)
                        }
                    } catch (e: Exception) { Log.e(tag, "Error handling realtime ledger entry", e) }
                }
            },
            onGstBillChanged = { type, bill, oldId ->
                repositoryScope.launch {
                    try {
                        val targetId = (bill?.id ?: oldId)?.trim()
                        if (targetId.isNullOrEmpty()) {
                            if (type == "DELETE") loadFromRemote()
                            return@launch
                        }
                        val pending = database.syncQueueDao().getAll()
                        val hasPending = pending.any { q -> q.payloadJson.contains(targetId) }
                        if (hasPending) return@launch
                        when (type) {
                            "INSERT", "UPDATE" -> if (bill != null) database.gstBillDao().insert(bill)
                            "DELETE" -> database.gstBillDao().deleteById(targetId)
                        }
                    } catch (e: Exception) { Log.e(tag, "Error handling realtime gst bill", e) }
                }
            },
            onColorTintLogChanged = { type, logRec, oldId ->
                repositoryScope.launch {
                    try {
                        val targetId = (logRec?.tintRecordId ?: oldId)?.trim()
                        if (targetId.isNullOrEmpty()) {
                            if (type == "DELETE") loadFromRemote()
                            return@launch
                        }
                        val pending = database.syncQueueDao().getAll()
                        val hasPending = pending.any { q -> q.payloadJson.contains(targetId) }
                        if (hasPending) return@launch
                        when (type) {
                            "INSERT", "UPDATE" -> if (logRec != null) database.colorTintDao().insert(logRec)
                            "DELETE" -> database.colorTintDao().deleteById(targetId)
                        }
                    } catch (e: Exception) { Log.e(tag, "Error handling realtime color tint log", e) }
                }
            },
            onBakiCaptureChanged = { type, capture, oldId ->
                repositoryScope.launch {
                    try {
                        when (type) {
                            "INSERT", "UPDATE" -> if (capture != null) database.bakiCaptureDao().insert(capture)
                            "DELETE" -> if (oldId != null) database.bakiCaptureDao().deleteById(oldId)
                        }
                    } catch (e: Exception) { Log.e(tag, "Error handling realtime baki capture", e) }
                }
            },
            onStoreProfileChanged = { remoteProfile ->
                repositoryScope.launch {
                    applyRemoteStoreProfile(remoteProfile)
                }
            },
            onClosedOrFailed = {
                realtimeWs = null
                _isRealtimeLive.value = false
                // Auto-reconnect after 5 seconds matching index.html (only while app is active)
                reconnectJob?.cancel()
                if (!isPausedForBackground) {
                    reconnectJob = repositoryScope.launch {
                        delay(5000)
                        if (!isPausedForBackground && isOnline()) {
                            initRealtime()
                        }
                    }
                }
            }
        )
    }

    private fun startPeriodicSync() {
        if (autoSyncJob?.isActive == true) return
        autoSyncJob = repositoryScope.launch {
            while (isActive && !isPausedForBackground) {
                if (isOnline() && supabaseClient.isConfigured()) {
                    authManager.ensureValidSessionBlocking()
                    flushQueue()
                }
                delay(15_000)
            }
        }
    }

    @Synchronized
    fun pauseBackgroundWork() {
        isPausedForBackground = true
        autoSyncJob?.cancel()
        autoSyncJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        try {
            realtimeWs?.close(1000, "background")
        } catch (e: Exception) {
            Log.d(tag, "Failed closing realtime WebSocket when moving to background", e)
        }
        realtimeWs = null
        _isRealtimeLive.value = false
    }

    @Synchronized
    fun resumeBackgroundWork() {
        if (authManager.isAuthed.value && authManager.activeTeam.value == null) {
            pauseBackgroundWork()
            _syncStatus.value = "Select or create a team"
            return
        }
        isPausedForBackground = false
        startPeriodicSync()
        repositoryScope.launch {
            if (isOnline() && supabaseClient.isConfigured()) {
                authManager.ensureValidSessionBlocking()
            }
            if (!isPausedForBackground) {
                initRealtime(force = false)
            }
        }
    }

    suspend fun switchTeamContext(team: com.example.data.auth.TeamInfo?) = withContext(Dispatchers.IO) {
        pauseBackgroundWork()
        isFlushing = false
        runCatching { database.clearAllTables() }
        lastKnownRemoteProfile = null
        context.getSharedPreferences("tint_machine_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        if (team != null) {
            isPausedForBackground = false
            startPeriodicSync()
            initRealtime(force = true)
            loadFromRemote()
        } else {
            _isRealtimeLive.value = false
            _syncStatus.value = "Select or create a team"
        }
    }

    private fun parsePendingIds(payloadJson: String): List<String> {
        return try {
            val trimmed = payloadJson.trim()
            if (trimmed.startsWith("[")) {
                val arr = org.json.JSONArray(trimmed)
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val item = arr.get(i)
                    if (item is JSONObject) {
                        when {
                            item.has("id") -> list.add(item.getString("id"))
                            item.has("tint_record_id") -> list.add(item.getString("tint_record_id"))
                            item.has("tintRecordId") -> list.add(item.getString("tintRecordId"))
                        }
                    } else if (item is String && item.isNotBlank()) {
                        list.add(item.trim())
                    }
                }
                list
            } else if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                when {
                    obj.has("id") -> listOf(obj.getString("id"))
                    obj.has("tint_record_id") -> listOf(obj.getString("tint_record_id"))
                    obj.has("tintRecordId") -> listOf(obj.getString("tintRecordId"))
                    else -> emptyList()
                }
            } else if (trimmed.contains(",")) {
                trimmed.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            } else if (trimmed.isNotBlank()) {
                listOf(trimmed)
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            payloadJson.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    suspend fun loadFromRemote() = withContext(Dispatchers.IO) {
        if (authManager.isAuthed.value && authManager.activeTeam.value == null) {
            _isRealtimeLive.value = false
            _syncStatus.value = "Select or create a team"
            return@withContext
        }
        if (!supabaseClient.isConfigured()) {
            _isRealtimeLive.value = false
            _syncStatus.value = "Local only · Set Supabase Secrets"
            return@withContext
        }
        _syncStatus.value = "Loading…"
        try {
            if (isOnline()) {
                authManager.ensureValidSessionBlocking()
                flushQueue()
            }

            var firstFetchError: String? = null
            fun <T> recordFetchError(e: Exception): T? {
                if (firstFetchError == null) {
                    firstFetchError = e.message ?: e.javaClass.simpleName
                }
                return null
            }
            val remoteItems = try { supabaseClient.fetchAllItems() } catch (e: Exception) { recordFetchError(e) }
            val remoteTx = try { supabaseClient.fetchRecentTransactions(500) } catch (e: Exception) { recordFetchError(e) }
            val remoteCashflow = try { supabaseClient.fetchAllCashflow() } catch (e: Exception) { recordFetchError(e) }
            val remoteQuotations = try { supabaseClient.fetchAllQuotations() } catch (e: Exception) { recordFetchError(e) }
            val remoteLedgerAcc = try { supabaseClient.fetchAllLedgerAccounts() } catch (e: Exception) { recordFetchError(e) }
            val remoteLedgerEntries = try { supabaseClient.fetchAllLedgerEntries() } catch (e: Exception) { recordFetchError(e) }
            val remoteGstBills = try { supabaseClient.fetchAllGstBills() } catch (e: Exception) { recordFetchError(e) }
            val remoteTintLogs = try { supabaseClient.fetchAllColorTintLogs() } catch (e: Exception) { recordFetchError(e) }

            if (remoteItems == null && remoteTx == null && remoteCashflow == null &&
                remoteQuotations == null && remoteLedgerAcc == null && remoteLedgerEntries == null &&
                remoteGstBills == null && remoteTintLogs == null && firstFetchError != null
            ) {
                _syncStatus.value = "Offline · $firstFetchError"
                initRealtime(force = false)
                return@withContext
            }

            val pendingQueue = database.syncQueueDao().getAll()

            // Reconcile Items (Purge records deleted remotely unless protected by queued local ops)
            if (remoteItems != null) {
                val itemPendingOps = pendingQueue.filter {
                    it.type in setOf("upsert", "upsertItems", "patch", "delete", "deleteBatch", "deleteAll")
                }
                val hasPendingDeleteAllItems = itemPendingOps.any { it.type == "deleteAll" }
                val pendingItemIds = itemPendingOps
                    .flatMap { parsePendingIds(it.payloadJson) }
                    .toSet()

                if (!hasPendingDeleteAllItems && remoteItems.isNotEmpty()) {
                    val localItemsMap = database.itemDao().getAllItemsList().associateBy { it.id }
                    val mergedRemote = remoteItems
                        .filter { !pendingItemIds.contains(it.id) }
                        .map { r ->
                            val l = localItemsMap[r.id]
                            if (l != null) {
                                r.copy(
                                    price = if (r.price > 0.0) r.price else l.price,
                                    cost = if (r.cost > 0.0) r.cost else l.cost,
                                    shelfLocation = r.shelfLocation ?: l.shelfLocation,
                                    nfcTagId = r.nfcTagId ?: l.nfcTagId,
                                    secondaryUnit = r.secondaryUnit ?: l.secondaryUnit,
                                    conversionFactor = if (r.conversionFactor > 1.0) r.conversionFactor else l.conversionFactor,
                                    secondaryPrice = if (r.secondaryPrice > 0.0) r.secondaryPrice else l.secondaryPrice
                                )
                            } else r
                        }
                    if (mergedRemote.isNotEmpty()) {
                        database.itemDao().insertAll(mergedRemote)
                    }
                }
                if (!hasPendingDeleteAllItems && itemPendingOps.none { it.type == "delete" || it.type == "deleteBatch" }) {
                    val remoteItemIds = remoteItems.map { it.id }.toSet()
                    val localItems = database.itemDao().getAllItemsList()
                    for (local in localItems) {
                        if (!remoteItemIds.contains(local.id) && !pendingItemIds.contains(local.id)) {
                            database.itemDao().deleteById(local.id)
                        }
                    }
                }
                notifySearchWidgetChanged()
            }
            if (remoteTx != null && remoteTx.isNotEmpty()) database.transactionDao().insertAll(remoteTx)

            // Reconcile Cashflow
            if (remoteCashflow != null) {
                val cashflowPendingOps = pendingQueue.filter { it.type.contains("Cashflow", ignoreCase = true) }
                val hasPendingDeleteAllCashflow = cashflowPendingOps.any { it.type == "deleteAllCashflow" }
                val pendingCashflowIds = cashflowPendingOps.flatMap { parsePendingIds(it.payloadJson) }.toSet()

                if (!hasPendingDeleteAllCashflow && remoteCashflow.isNotEmpty()) {
                    val safeRemote = remoteCashflow.filter { !pendingCashflowIds.contains(it.id) }
                    if (safeRemote.isNotEmpty()) {
                        database.dailyCashflowDao().insertAll(safeRemote)
                    }
                }
                if (!hasPendingDeleteAllCashflow && cashflowPendingOps.none { it.type == "deleteCashflow" }) {
                    val remoteIds = remoteCashflow.map { it.id }.toSet()
                    val localCashflows = database.dailyCashflowDao().getAllCashflowList()
                    for (local in localCashflows) {
                        if (!remoteIds.contains(local.id) && !pendingCashflowIds.contains(local.id)) {
                            database.dailyCashflowDao().deleteById(local.id)
                        }
                    }
                }
                notifyCashflowWidgetChanged()
            }

            // Reconcile Quotations
            if (remoteQuotations != null) {
                val quotePendingOps = pendingQueue.filter { it.type.contains("Quotation", ignoreCase = true) }
                val hasPendingDeleteAllQuotes = quotePendingOps.any { it.type == "deleteAllQuotations" }
                val pendingQuoteIds = quotePendingOps.flatMap { parsePendingIds(it.payloadJson) }.toSet()

                if (!hasPendingDeleteAllQuotes && remoteQuotations.isNotEmpty()) {
                    val safeRemote = remoteQuotations.filter { !pendingQuoteIds.contains(it.id) }
                    if (safeRemote.isNotEmpty()) {
                        database.quotationDao().insertAll(safeRemote)
                    }
                }
                val remoteIds = remoteQuotations.map { it.id }.toSet()
                val localQuotations = database.quotationDao().getAllQuotationsList()
                val missingFromRemote = localQuotations.filter { !remoteIds.contains(it.id) && !pendingQuoteIds.contains(it.id) }
                if (missingFromRemote.isNotEmpty() && !hasPendingDeleteAllQuotes) {
                    try {
                        supabaseClient.upsertQuotations(missingFromRemote)
                    } catch (e: Exception) {
                        Log.w(tag, "Auto-sync local quotations to Supabase failed", e)
                    }
                }
            }

            // Reconcile Ledger Accounts
            if (remoteLedgerAcc != null) {
                val accPendingOps = pendingQueue.filter { it.type.contains("LedgerAcc", ignoreCase = true) }
                val hasPendingDeleteAllAcc = accPendingOps.any { it.type == "deleteAllLedgerAccounts" }
                val pendingAccIds = accPendingOps.flatMap { parsePendingIds(it.payloadJson) }.toSet()

                if (!hasPendingDeleteAllAcc && remoteLedgerAcc.isNotEmpty()) {
                    val safeRemote = remoteLedgerAcc.filter { !pendingAccIds.contains(it.id) }
                    if (safeRemote.isNotEmpty()) {
                        database.ledgerDao().insertAllAccounts(safeRemote)
                    }
                }
                if (!hasPendingDeleteAllAcc && accPendingOps.none { it.type == "deleteLedgerAcc" }) {
                    val remoteIds = remoteLedgerAcc.map { it.id }.toSet()
                    val localAccounts = database.ledgerDao().getAllAccountsList()
                    for (local in localAccounts) {
                        if (!remoteIds.contains(local.id) && !pendingAccIds.contains(local.id)) {
                            database.ledgerDao().deleteAccountById(local.id)
                        }
                    }
                }
            }

            // Reconcile Ledger Entries
            if (remoteLedgerEntries != null) {
                val entryPendingOps = pendingQueue.filter { it.type.contains("LedgerEntry", ignoreCase = true) }
                val hasPendingDeleteAllEntries = entryPendingOps.any { it.type == "deleteAllLedgerEntries" }
                val pendingEntryIds = entryPendingOps.flatMap { parsePendingIds(it.payloadJson) }.toSet()

                if (!hasPendingDeleteAllEntries && remoteLedgerEntries.isNotEmpty()) {
                    val safeRemote = remoteLedgerEntries.filter { !pendingEntryIds.contains(it.id) }
                    if (safeRemote.isNotEmpty()) {
                        database.ledgerDao().insertAllEntries(safeRemote)
                    }
                }
                if (!hasPendingDeleteAllEntries && entryPendingOps.none { it.type == "deleteLedgerEntry" }) {
                    val remoteIds = remoteLedgerEntries.map { it.id }.toSet()
                    val localEntries = database.ledgerDao().getAllEntriesList()
                    for (local in localEntries) {
                        if (!remoteIds.contains(local.id) && !pendingEntryIds.contains(local.id)) {
                            database.ledgerDao().deleteEntryById(local.id)
                        }
                    }
                }
            }

            // Reconcile GST Bills
            if (remoteGstBills != null) {
                val gstPendingOps = pendingQueue.filter { it.type.contains("GstBill", ignoreCase = true) }
                val hasPendingDeleteAllGst = gstPendingOps.any { it.type == "deleteAllGstBills" }
                val pendingGstIds = gstPendingOps.flatMap { parsePendingIds(it.payloadJson) }.toSet()

                if (!hasPendingDeleteAllGst && remoteGstBills.isNotEmpty()) {
                    val safeRemote = remoteGstBills.filter { !pendingGstIds.contains(it.id) }
                    if (safeRemote.isNotEmpty()) {
                        database.gstBillDao().insertAll(safeRemote)
                    }
                }
                if (!hasPendingDeleteAllGst && gstPendingOps.none { it.type == "deleteGstBills" }) {
                    val remoteIds = remoteGstBills.map { it.id }.toSet()
                    val localBills = database.gstBillDao().getAllGstBillsList()
                    for (local in localBills) {
                        if (!remoteIds.contains(local.id) && !pendingGstIds.contains(local.id)) {
                            database.gstBillDao().deleteById(local.id)
                        }
                    }
                }
            }

            // Reconcile Color Tint Logs
            if (remoteTintLogs != null) {
                val tintPendingOps = pendingQueue.filter { it.type.contains("ColorTint", ignoreCase = true) }
                val hasPendingDeleteAllTint = tintPendingOps.any { it.type == "deleteAllColorTintLogs" }
                val pendingTintIds = tintPendingOps.flatMap { parsePendingIds(it.payloadJson) }.toSet()

                if (!hasPendingDeleteAllTint && remoteTintLogs.isNotEmpty()) {
                    val safeRemote = remoteTintLogs.filter { !pendingTintIds.contains(it.tintRecordId) }
                    if (safeRemote.isNotEmpty()) {
                        database.colorTintDao().insertAll(safeRemote)
                    }
                }
                if (!hasPendingDeleteAllTint && tintPendingOps.none { it.type == "deleteColorTintLogs" }) {
                    val remoteIds = remoteTintLogs.map { it.tintRecordId }.toSet()
                    val localLogs = database.colorTintDao().getAllTintLogsList()
                    for (local in localLogs) {
                        if (!remoteIds.contains(local.tintRecordId) && !pendingTintIds.contains(local.tintRecordId)) {
                            database.colorTintDao().deleteById(local.tintRecordId)
                        }
                    }
                }
            }

            try {
                refreshBakiCaptures()
            } catch (e: Exception) {
                Log.w(tag, "Failed to sync baki captures from Supabase", e)
            }

            try {
                val hasPendingProfilePush = pendingQueue.any { it.type == "upsertStoreProfile" }
                if (!hasPendingProfilePush) {
                    val remoteProfile = supabaseClient.fetchStoreProfile()
                    if (remoteProfile != null) {
                        applyRemoteStoreProfile(remoteProfile)
                    }
                    syncUnsyncedLocalProfileMediaIfNeeded(remoteProfile)
                }
            } catch (e: Exception) {
                Log.w(tag, "Failed to sync store profile from Supabase", e)
            }

            reconcileSequenceCountersFromDb()

            _syncStatus.value = "Synced ✓"
            flushQueue()
            initRealtime(force = false)
        } catch (e: Exception) {
            Log.e(tag, "Failed to load from remote", e)
            _syncStatus.value = "Offline · ${e.message ?: "Sync error"}"
            initRealtime(force = false)
        }
    }

    suspend fun uploadItemImage(bytes: ByteArray): Result<String> {
        return supabaseClient.uploadImageToCloudinary(bytes)
    }

    suspend fun saveItem(
        id: String?,
        name: String,
        code: String,
        barcode: String,
        type: String,
        brand: String,
        size: String,
        unit: String,
        mrp: Double?,
        cost: Double,
        price: Double,
        low: Double,
        aliases: String,
        openingQty: Double = 0.0,
        imageUrl: String? = null,
        nfcTagId: String? = null,
        shelfLocation: String? = null,
        secondaryUnit: String? = null,
        conversionFactor: Double = 1.0,
        secondaryPrice: Double = 0.0,
        preserveExistingOptionalFields: Boolean = false
    ): Item = withContext(Dispatchers.IO) {
        val now = nowIso()
        if (id != null) {
            // Edit existing item
            val existing = database.itemDao().getItemByIdOnce(id)
            val newQty = openingQty
            val updated = Item(
                id = id,
                o = existing?.o ?: 0,
                name = name,
                code = code,
                barcode = barcode,
                type = type,
                brand = brand,
                size = size,
                unit = unit,
                aliases = aliases,
                mrp = mrp,
                cost = cost,
                price = price,
                qty = newQty,
                low = low,
                imageUrl = if (preserveExistingOptionalFields) (imageUrl ?: existing?.imageUrl) else imageUrl,
                nfcTagId = if (preserveExistingOptionalFields) (nfcTagId ?: existing?.nfcTagId) else nfcTagId,
                shelfLocation = if (preserveExistingOptionalFields) (shelfLocation ?: existing?.shelfLocation) else shelfLocation,
                secondaryUnit = if (preserveExistingOptionalFields) (secondaryUnit ?: existing?.secondaryUnit) else secondaryUnit,
                conversionFactor = if (conversionFactor > 0) conversionFactor else if (preserveExistingOptionalFields) (existing?.conversionFactor ?: 1.0) else 1.0,
                secondaryPrice = if (preserveExistingOptionalFields) (if (secondaryPrice > 0) secondaryPrice else existing?.secondaryPrice ?: 0.0) else secondaryPrice,
                updatedAt = now
            )
            database.itemDao().insert(updated)
            recordAudit("UPDATE_ITEM", "Updated item: ${updated.name} (Code: ${updated.code})")
            enqueueOp("upsert", itemListAdapter.toJson(listOf(updated)))

            if (existing != null && newQty != existing.qty) {
                val diff = newQty - existing.qty
                val tx = TransactionRecord(
                    clientId = UUID.randomUUID().toString(),
                    itemId = updated.id,
                    itemName = updated.name,
                    action = if (diff > 0) "in" else "out",
                    qty = kotlin.math.abs(diff),
                    balance = newQty,
                    note = "Stock adjustment",
                    unit = updated.unit,
                    createdAt = now
                )
                database.transactionDao().insert(tx)
                enqueueOp("tx", txListAdapter.toJson(listOf(tx)))
            }

            flushQueue()
            notifySearchWidgetChanged()
            updated
        } else {
            // New item
            val maxO = database.itemDao().getMaxOrder() ?: -1
            val newId = System.currentTimeMillis().toString(36) + (1000..9999).random().toString(36)
            val newItem = Item(
                id = newId,
                o = maxO + 1,
                name = name,
                code = code,
                barcode = barcode,
                type = type,
                brand = brand,
                size = size,
                unit = unit,
                aliases = aliases,
                mrp = mrp,
                cost = cost,
                price = price,
                qty = openingQty,
                low = low,
                imageUrl = imageUrl,
                nfcTagId = nfcTagId,
                shelfLocation = shelfLocation,
                secondaryUnit = secondaryUnit,
                conversionFactor = if (conversionFactor > 0) conversionFactor else 1.0,
                secondaryPrice = secondaryPrice,
                updatedAt = now
            )
            database.itemDao().insert(newItem)
            recordAudit("ADD_ITEM", "Added new item: $name (Code: $code)")
            enqueueOp("upsert", itemListAdapter.toJson(listOf(newItem)))

            if (openingQty != 0.0) {
                val tx = TransactionRecord(
                    clientId = UUID.randomUUID().toString(),
                    itemId = newItem.id,
                    itemName = newItem.name,
                    action = "in",
                    qty = openingQty,
                    balance = openingQty,
                    note = "Opening stock",
                    unit = newItem.unit,
                    createdAt = now
                )
                database.transactionDao().insert(tx)
                enqueueOp("tx", txListAdapter.toJson(listOf(tx)))
            }
            flushQueue()
            notifySearchWidgetChanged()
            newItem
        }
    }

    suspend fun updateItemSellingPrice(id: String, newPrice: Double): Item? = withContext(Dispatchers.IO) {
        val existing = database.itemDao().getItemByIdOnce(id) ?: return@withContext null
        saveItem(
            id = existing.id,
            name = existing.name,
            code = existing.code,
            barcode = existing.barcode,
            type = existing.type,
            brand = existing.brand,
            size = existing.size,
            unit = existing.unit,
            mrp = existing.mrp,
            cost = existing.cost,
            price = newPrice,
            low = existing.low,
            aliases = existing.aliases,
            openingQty = existing.qty,
            imageUrl = existing.imageUrl,
            nfcTagId = existing.nfcTagId,
            shelfLocation = existing.shelfLocation,
            secondaryUnit = existing.secondaryUnit,
            conversionFactor = existing.conversionFactor,
            secondaryPrice = existing.secondaryPrice
        )
    }

    suspend fun performTransaction(
        itemId: String,
        action: String, // "in" or "out"
        qty: Double,
        note: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val item = database.itemDao().getItemByIdOnce(itemId)
            ?: return@withContext Result.failure(Exception("Item not found"))

        val newBalance = if (action == "in") item.qty + qty else item.qty - qty
        val now = nowIso()

        val updatedItem = item.copy(qty = newBalance, updatedAt = now)
        database.itemDao().insert(updatedItem)

        val tx = TransactionRecord(
            clientId = UUID.randomUUID().toString(),
            itemId = item.id,
            itemName = item.name,
            action = action,
            qty = qty,
            balance = newBalance,
            note = note,
            unit = item.unit,
            createdAt = now
        )
        database.transactionDao().insert(tx)

        // Queue for sync
        val patchObj = JSONObject().apply {
            put("qty", newBalance)
            put("updated_at", now)
        }
        enqueueOp("patch", JSONObject().apply {
            put("id", item.id)
            put("patch", patchObj)
        }.toString())

        enqueueOp("tx", txListAdapter.toJson(listOf(tx)))
        recordAudit(
            action = if (action == "in") "STOCK_IN" else "STOCK_OUT",
            details = "${if (action == "in") "Added" else "Deducted"} $qty ${item.unit} of ${item.name} (Balance: $newBalance ${item.unit})${if (note.isNotBlank()) " · Note: $note" else ""}"
        )
        flushQueue()
        notifySearchWidgetChanged()
        Result.success(Unit)
    }

    suspend fun deleteItem(id: String) = withContext(Dispatchers.IO) {
        val existing = database.itemDao().getItemByIdOnce(id)
        database.itemDao().deleteById(id)
        notifySearchWidgetChanged()
        val itemLabel = existing?.let {
            if (it.code.isNotBlank()) "${it.name} (Code: ${it.code})" else it.name
        } ?: id
        recordAudit("DELETE_ITEM", "Deleted item: $itemLabel")
        enqueueOp("delete", id)
        flushQueue()
    }

    suspend fun deleteItems(ids: List<String>) = withContext(Dispatchers.IO) {
        database.itemDao().deleteByIds(ids)
        notifySearchWidgetChanged()
        recordAudit(
            "DELETE_ITEMS",
            "Deleted ${ids.size} items (IDs: ${ids.take(5).joinToString(", ")}${if (ids.size > 5) "…" else ""})"
        )
        enqueueOp("deleteBatch", ids.joinToString(","))
        flushQueue()
    }

    suspend fun deleteAllData() = withContext(Dispatchers.IO) {
        database.itemDao().deleteAll()
        notifySearchWidgetChanged()
        enqueueOp("deleteAll", "{}")

        database.quotationDao().deleteAll()
        enqueueOp("deleteAllQuotations", "{}")

        database.ledgerDao().deleteAllEntries()
        enqueueOp("deleteAllLedgerEntries", "{}")

        database.ledgerDao().deleteAllAccounts()
        enqueueOp("deleteAllLedgerAccounts", "{}")

        database.dailyCashflowDao().deleteAll()
        notifyCashflowWidgetChanged()
        enqueueOp("deleteAllCashflow", "{}")

        database.gstBillDao().deleteAll()
        enqueueOp("deleteAllGstBills", "{}")

        database.colorTintDao().clearAll()
        enqueueOp("deleteAllColorTintLogs", "{}")

        recordAudit("DELETE_ALL_DATA", "Cleared all inventory, quotation, ledger, GST bill, tint log, and cashflow data")

        flushQueue()
    }

    suspend fun clearTransactionHistory() = withContext(Dispatchers.IO) {
        database.transactionDao().deleteAll()
        recordAudit("CLEAR_TRANSACTIONS", "Cleared stock transaction history")
        enqueueOp("clearTx", "{}")
        flushQueue()
    }

    suspend fun updateBulkType(ids: List<String>, type: String) = withContext(Dispatchers.IO) {
        val now = nowIso()
        val itemsToUpdate = mutableListOf<Item>()
        for (id in ids) {
            val item = database.itemDao().getItemByIdOnce(id)
            if (item != null) {
                val updated = item.copy(type = type, updatedAt = now)
                itemsToUpdate.add(updated)
            }
        }
        database.itemDao().insertAll(itemsToUpdate)
        if (itemsToUpdate.isNotEmpty()) {
            recordAudit("BULK_UPDATE_TYPE", "Updated category/type to '$type' for ${itemsToUpdate.size} items")
        }
        enqueueOp("upsert", itemListAdapter.toJson(itemsToUpdate))
        flushQueue()
    }

    suspend fun updateBulkUnit(ids: List<String>, unit: String) = withContext(Dispatchers.IO) {
        val now = nowIso()
        val itemsToUpdate = mutableListOf<Item>()
        for (id in ids) {
            val item = database.itemDao().getItemByIdOnce(id)
            if (item != null) {
                val updated = item.copy(unit = unit, updatedAt = now)
                itemsToUpdate.add(updated)
            }
        }
        database.itemDao().insertAll(itemsToUpdate)
        if (itemsToUpdate.isNotEmpty()) {
            recordAudit("BULK_UPDATE_UNIT", "Updated unit to '$unit' for ${itemsToUpdate.size} items")
        }
        enqueueOp("upsert", itemListAdapter.toJson(itemsToUpdate))
        flushQueue()
    }

    suspend fun updateBulkImage(ids: List<String>, imageUrl: String) = withContext(Dispatchers.IO) {
        val now = nowIso()
        val itemsToUpdate = mutableListOf<Item>()
        for (id in ids) {
            val item = database.itemDao().getItemByIdOnce(id)
            if (item != null) {
                val updated = item.copy(imageUrl = imageUrl, updatedAt = now)
                itemsToUpdate.add(updated)
            }
        }
        database.itemDao().insertAll(itemsToUpdate)
        if (itemsToUpdate.isNotEmpty()) {
            recordAudit("BULK_UPDATE_IMAGE", "Updated photo for ${itemsToUpdate.size} items")
        }
        enqueueOp("upsert", itemListAdapter.toJson(itemsToUpdate))
        flushQueue()
    }

    suspend fun confirmBill(
        supplier: String,
        billNo: String,
        billDate: String,
        rows: List<BillRowData>,
        paidInCash: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val included = rows.filter { it.include && it.name.trim().isNotEmpty() }
        if (included.isEmpty()) return@withContext

        val now = nowIso()
        val allExistingItems = database.itemDao().getAllItemsList()
        val maxO = database.itemDao().getMaxOrder() ?: -1
        var nextO = maxO + 1

        val updatedItems = mutableListOf<Item>()
        val newItems = mutableListOf<Item>()
        val newTransactions = mutableListOf<TransactionRecord>()
        val purchaseLines = mutableListOf<PurchaseLine>()
        var totalAmount = 0.0

        for (row in included) {
            val lineTotal = row.rate * row.qty
            totalAmount += lineTotal

            val matched = row.matchedItem ?: allExistingItems.firstOrNull { it.name.trim().equals(row.name.trim(), ignoreCase = true) }

            if (matched != null) {
                val newQty = if (row.updateStock) matched.qty + row.qty else matched.qty
                val newCost = if (row.updateCost && row.rate > 0) row.rate else matched.cost
                val newPrice = if (row.updateSellingPrice && row.sellingPrice > 0) row.sellingPrice else matched.price
                val updated = matched.copy(
                    cost = newCost,
                    price = newPrice,
                    type = if (row.type.isNotEmpty()) row.type else matched.type,
                    brand = if (row.brand.isNotEmpty()) row.brand else matched.brand,
                    size = if (row.size.isNotEmpty()) row.size else matched.size,
                    unit = if (row.unit.isNotEmpty()) row.unit else matched.unit,
                    qty = newQty,
                    updatedAt = now
                )
                updatedItems.add(updated)
                purchaseLines.add(
                    PurchaseLine(
                        itemId = matched.id,
                        name = matched.name,
                        qty = row.qty,
                        rate = row.rate,
                        billName = row.name,
                        created = false
                    )
                )

                if (row.updateStock && row.qty > 0) {
                    newTransactions.add(
                        TransactionRecord(
                            clientId = UUID.randomUUID().toString(),
                            itemId = matched.id,
                            itemName = matched.name,
                            action = "in",
                            qty = row.qty,
                            balance = newQty,
                            note = "Bill: ${billNo.ifEmpty { "Purchase" }} (${supplier.ifEmpty { "Supplier" }})",
                            unit = updated.unit,
                            createdAt = now
                        )
                    )
                }
            } else {
                val newId = System.currentTimeMillis().toString(36) + (1000..9999).random().toString(36)
                val newItem = Item(
                    id = newId,
                    o = nextO++,
                    name = row.name.trim(),
                    type = row.type,
                    brand = row.brand,
                    size = row.size,
                    unit = if (row.unit.isNotEmpty()) row.unit else "pcs",
                    cost = if (row.updateCost) row.rate else 0.0,
                    price = if (row.updateSellingPrice && row.sellingPrice > 0) row.sellingPrice else 0.0,
                    qty = if (row.updateStock) row.qty else 0.0,
                    low = 0.0,
                    updatedAt = now
                )
                newItems.add(newItem)
                purchaseLines.add(
                    PurchaseLine(
                        itemId = newId,
                        name = newItem.name,
                        qty = row.qty,
                        rate = row.rate,
                        billName = row.name,
                        created = true
                    )
                )

                if (row.updateStock && row.qty > 0) {
                    newTransactions.add(
                        TransactionRecord(
                            clientId = UUID.randomUUID().toString(),
                            itemId = newId,
                            itemName = newItem.name,
                            action = "in",
                            qty = row.qty,
                            balance = row.qty,
                            note = "Bill: ${billNo.ifEmpty { "Purchase" }} (${supplier.ifEmpty { "Supplier" }})",
                            unit = newItem.unit,
                            createdAt = now
                        )
                    )
                }
            }
        }

        if (updatedItems.isNotEmpty()) {
            database.itemDao().insertAll(updatedItems)
            enqueueOp("upsert", itemListAdapter.toJson(updatedItems))
        }
        if (newItems.isNotEmpty()) {
            database.itemDao().insertAll(newItems)
            enqueueOp("upsert", itemListAdapter.toJson(newItems))
        }
        if (updatedItems.isNotEmpty() || newItems.isNotEmpty()) {
            notifySearchWidgetChanged()
        }
        if (newTransactions.isNotEmpty()) {
            database.transactionDao().insertAll(newTransactions)
            enqueueOp("tx", txListAdapter.toJson(newTransactions))
        }

        // Automatically log purchase in Supplier Khata / Ledger
        if (supplier.isNotBlank() && totalAmount > 0.0) {
            try {
                val roundedTotal = KhataMath.roundPaise(totalAmount)
                val accounts = database.ledgerDao().getAllAccountsList()
                val existingAcc = accounts.firstOrNull {
                    it.type.equals("SUPPLIER", ignoreCase = true) &&
                        it.name.trim().equals(supplier.trim(), ignoreCase = true)
                }
                val accountId = existingAcc?.id ?: run {
                    val newId = UUID.randomUUID().toString()
                    val newAcc = LedgerAccount(
                        id = newId,
                        name = supplier.trim(),
                        type = "SUPPLIER",
                        netBalance = 0.0,
                        createdAt = now,
                        updatedAt = now
                    )
                    database.ledgerDao().insertAccount(newAcc)
                    enqueueOp("upsertLedgerAcc", ledgerAccountListAdapter.toJson(listOf(newAcc)))
                    newId
                }
                val normalizedBillDate = DateTimeHelper.normalizeDateToIso(
                    raw = billDate,
                    fallbackDate = DateTimeHelper.utcIsoToLocalDateKey(now)
                )
                val lineSummary = included.take(3).joinToString(", ") { "${it.name} (${it.qty.toInt()} ${it.unit})" } +
                    if (included.size > 3) " +${included.size - 3} more" else ""
                val purchaseDesc = "Purchase Bill #${billNo.ifBlank { "N/A" }}${if (lineSummary.isNotBlank()) " · $lineSummary" else ""}"
                val defaultCreditDays = existingAcc?.let { KhataMetaCodec.parseAccountMeta(it.notes).creditDays } ?: 0
                val autoDueDate = if (!paidInCash && defaultCreditDays > 0) {
                    computeDueDateIso(normalizedBillDate, defaultCreditDays)
                } else ""

                addLedgerEntry(
                    accountId = accountId,
                    type = "GOT", // GOT means goods received / payable increases for supplier
                    amount = roundedTotal,
                    date = normalizedBillDate,
                    description = purchaseDesc,
                    billRef = billNo,
                    paymentMode = if (paidInCash) "Cash Purchase" else "Credit Bill",
                    dueDate = autoDueDate
                )

                // If paid in cash on the spot, record the offsetting GAVE payment so Supplier Khata settles to 0
                if (paidInCash) {
                    addLedgerEntry(
                        accountId = accountId,
                        type = "GAVE",
                        amount = roundedTotal,
                        date = normalizedBillDate,
                        description = "Cash paid for Purchase Bill #${billNo.ifBlank { "N/A" }}",
                        billRef = billNo,
                        paymentMode = "Cash"
                    )
                }
            } catch (e: Exception) {
                Log.e(tag, "Failed to auto-log bill in supplier ledger", e)
            }
        }

        // If paid in cash, record as expense in daily_cashflow for bill date or current date
        if (paidInCash && totalAmount > 0.0) {
            try {
                val expenseId = UUID.randomUUID().toString()
                val parsedDate = DateTimeHelper.normalizeDateToIso(
                    raw = billDate,
                    fallbackDate = DateTimeHelper.utcIsoToLocalDateKey(now)
                )
                val cashflowRecord = DailyCashflowRecord(
                    id = expenseId,
                    type = "EXPENSE",
                    amount = totalAmount,
                    title = "Bill #${billNo.ifBlank { "N/A" }} (${supplier.ifBlank { "Supplier" }})",
                    category = "Stock Purchase",
                    paymentMode = "Cash",
                    date = parsedDate,
                    note = "Paid in cash for bill purchase",
                    createdAt = now
                )
                database.dailyCashflowDao().insert(cashflowRecord)
                notifyCashflowWidgetChanged()
                enqueueOp("upsertCashflow", cashflowListAdapter.toJson(listOf(cashflowRecord)))
            } catch (e: Exception) {
                Log.e(tag, "Failed to record cash expense for bill", e)
            }
        }

        val purchaseRecord = PurchaseRecord(
            supplier = supplier,
            billNo = billNo,
            billDate = billDate,
            total = totalAmount,
            lines = purchaseLines
        )
        enqueueOp("purchase", purchaseAdapter.toJson(purchaseRecord))
        recordAudit(
            "CONFIRM_BILL",
            "Confirmed purchase bill #${billNo.ifBlank { "N/A" }} (${supplier.ifBlank { "Supplier" }}): ${updatedItems.size} updated, ${newItems.size} added"
        )
        flushQueue()
    }

    suspend fun uploadAllToDatabase() = withContext(Dispatchers.IO) {
        if (!supabaseClient.isConfigured()) {
            _syncStatus.value = "Local only · Set Supabase Secrets"
            return@withContext
        }
        _syncStatus.value = "Uploading to DB..."
        database.syncQueueDao().deleteAll()

        val errors = mutableListOf<String>()

        val allCashflow = database.dailyCashflowDao().getAllCashflowList()
        if (allCashflow.isNotEmpty()) {
            try {
                supabaseClient.upsertCashflow(allCashflow)
            } catch (e: Exception) {
                Log.e(tag, "uploadAllToDatabase cashflow failed", e)
                errors.add("Cashflow: ${e.message}")
            }
        }

        val allItems = database.itemDao().getAllItemsList()
        if (allItems.isNotEmpty()) {
            try {
                supabaseClient.upsertItems(allItems)
            } catch (e: Exception) {
                Log.e(tag, "uploadAllToDatabase items failed", e)
                errors.add("Items: ${e.message}")
            }
        }

        val allQuotations = database.quotationDao().getAllQuotationsList()
        if (allQuotations.isNotEmpty()) {
            try {
                supabaseClient.upsertQuotations(allQuotations)
            } catch (e: Exception) {
                Log.e(tag, "uploadAllToDatabase quotations failed", e)
                errors.add("Quotations: ${e.message}")
            }
        }

        val allAccounts = database.ledgerDao().getAllAccountsList()
        if (allAccounts.isNotEmpty()) {
            try {
                supabaseClient.upsertLedgerAccounts(allAccounts)
            } catch (e: Exception) {
                Log.e(tag, "uploadAllToDatabase accounts failed", e)
                errors.add("Accounts: ${e.message}")
            }
        }

        val allEntries = database.ledgerDao().getAllEntriesList()
        if (allEntries.isNotEmpty()) {
            try {
                supabaseClient.upsertLedgerEntries(allEntries)
            } catch (e: Exception) {
                Log.e(tag, "uploadAllToDatabase entries failed", e)
                errors.add("Entries: ${e.message}")
            }
        }

        val allGstBills = database.gstBillDao().getAllGstBillsList()
        if (allGstBills.isNotEmpty()) {
            try {
                supabaseClient.upsertGstBills(allGstBills)
            } catch (e: Exception) {
                Log.e(tag, "uploadAllToDatabase gst_bills failed", e)
                errors.add("GST Bills: ${e.message}")
            }
        }

        val allTintLogs = database.colorTintDao().getAllTintLogsList()
        if (allTintLogs.isNotEmpty()) {
            try {
                supabaseClient.upsertColorTintLogs(allTintLogs)
            } catch (e: Exception) {
                Log.e(tag, "uploadAllToDatabase color_tint_logs failed", e)
                errors.add("Tint Logs: ${e.message}")
            }
        }

        if (errors.isEmpty()) {
            _syncStatus.value = "Synced ✓"
        } else {
            _syncStatus.value = "Sync error: ${errors.joinToString("; ")}"
        }
    }

    suspend fun importItems(items: List<Item>, replace: Boolean) = withContext(Dispatchers.IO) {
        if (replace) {
            database.itemDao().deleteAll()
            enqueueOp("deleteAll", "{}")
        }
        database.itemDao().insertAll(items)
        notifySearchWidgetChanged()
        enqueueOp("upsert", itemListAdapter.toJson(items))
        recordAudit(
            "IMPORT_ITEMS",
            "Imported ${items.size} items (${if (replace) "replaced existing" else "merged"})"
        )
        flushQueue()
    }

    private suspend fun enqueueOp(type: String, payloadJson: String) {
        database.syncQueueDao().insert(
            SyncQueueItem(type = type, payloadJson = payloadJson)
        )
    }

    suspend fun retrySync() {
        isFlushing = false
        initRealtime(force = true)
        flushQueue()
    }

    suspend fun flushQueue(): Unit = withContext(Dispatchers.IO) {
        if (isFlushing) return@withContext
        val queue = database.syncQueueDao().getAll()
        if (!supabaseClient.isConfigured()) {
            _syncStatus.value = if (queue.isEmpty()) {
                "Local only · Set Supabase Secrets"
            } else {
                "Local · ${queue.size} pending"
            }
            return@withContext
        }
        if (queue.isEmpty()) {
            _syncStatus.value = "Synced ✓"
            return@withContext
        }

        if (!isOnline()) {
            _syncStatus.value = "Offline · ${queue.size} pending"
            return@withContext
        }

        isFlushing = true
        _syncStatus.value = "Syncing ${queue.size} pending…"

        try {
            val opsToDelete = mutableListOf<Long>()
            var lastErrorMsg: String? = null

            for (op in queue) {
                try {
                    when (op.type) {
                        "upsert", "upsertItems" -> {
                            val items = itemListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.upsertItems(items)
                        }
                        "patch" -> {
                            val json = JSONObject(op.payloadJson)
                            val id = json.getString("id")
                            val patch = json.getJSONObject("patch").toString()
                            supabaseClient.patchItem(id, patch)
                        }
                        "delete" -> {
                            supabaseClient.deleteItems(listOf(op.payloadJson))
                        }
                        "deleteBatch" -> {
                            val ids = op.payloadJson.split(",").filter { it.isNotEmpty() }
                            supabaseClient.deleteItems(ids)
                        }
                        "deleteAll" -> {
                            supabaseClient.deleteAllItems()
                        }
                        "tx" -> {
                            val txs = txListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.insertTransactions(txs)
                        }
                        "clearTx" -> {
                            supabaseClient.clearTransactions()
                        }
                        "purchase" -> {
                            val pur = purchaseAdapter.fromJson(op.payloadJson)
                            if (pur != null) {
                                supabaseClient.insertPurchase(pur)
                            }
                        }
                        "upsertCashflow" -> {
                            val records = cashflowListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.upsertCashflow(records)
                        }
                        "deleteCashflow" -> {
                            supabaseClient.deleteCashflow(listOf(op.payloadJson))
                        }
                        "deleteAllCashflow" -> {
                            supabaseClient.deleteAllCashflow()
                        }
                        "upsertQuotations" -> {
                            val items = quotationListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.upsertQuotations(items)
                        }
                        "deleteQuotation" -> {
                            supabaseClient.deleteQuotations(listOf(op.payloadJson))
                        }
                        "deleteAllQuotations" -> {
                            supabaseClient.deleteAllQuotations()
                        }
                        "upsertLedgerAcc" -> {
                            val items = ledgerAccountListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.upsertLedgerAccounts(items)
                        }
                        "deleteLedgerAcc" -> {
                            supabaseClient.deleteLedgerAccounts(listOf(op.payloadJson))
                        }
                        "deleteAllLedgerAccounts" -> {
                            supabaseClient.deleteAllLedgerAccounts()
                        }
                        "upsertLedgerEntry" -> {
                            val items = ledgerEntryListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.upsertLedgerEntries(items)
                        }
                        "deleteLedgerEntry" -> {
                            supabaseClient.deleteLedgerEntries(listOf(op.payloadJson))
                        }
                        "deleteAllLedgerEntries" -> {
                            supabaseClient.deleteAllLedgerEntries()
                        }
                        "upsertGstBills" -> {
                            val bills = gstBillListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.upsertGstBills(bills)
                        }
                        "deleteGstBills" -> {
                            val ids = op.payloadJson.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                            supabaseClient.deleteGstBills(ids)
                        }
                        "deleteAllGstBills" -> {
                            supabaseClient.deleteAllGstBills()
                        }
                        "upsertColorTintLogs" -> {
                            val logs = colorTintLogListAdapter.fromJson(op.payloadJson) ?: emptyList()
                            supabaseClient.upsertColorTintLogs(logs)
                        }
                        "deleteColorTintLogs" -> {
                            val ids = op.payloadJson.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                            supabaseClient.deleteColorTintLogs(ids)
                        }
                        "deleteAllColorTintLogs" -> {
                            supabaseClient.deleteAllColorTintLogs()
                        }
                        "upsertStoreProfile" -> {
                            val json = JSONObject(op.payloadJson)
                            val profile = StoreProfileSyncCodec.parseFromObject(json)
                            if (profile != null) {
                                val remote = runCatching { supabaseClient.fetchStoreProfile() }.getOrNull()
                                val merged = StoreProfileSyncCodec.merge(remote, profile)
                                supabaseClient.saveStoreProfile(merged, authManager.currentUserEmail.value)
                                lastKnownRemoteProfile = merged
                            }
                        }
                        "audit" -> {
                            val auditRecord = auditLogAdapter.fromJson(op.payloadJson)
                            if (auditRecord != null) {
                                supabaseClient.insertAuditLog(auditRecord)
                            }
                        }
                    }
                    opsToDelete.add(op.id)
                } catch (e: Exception) {
                    Log.e(tag, "Error processing sync item #${op.id} (${op.type})", e)
                    lastErrorMsg = e.message
                    val isPermanentPayloadError =
                        e is org.json.JSONException ||
                            e is com.squareup.moshi.JsonDataException ||
                            e is com.squareup.moshi.JsonEncodingException ||
                            e is IllegalArgumentException
                    if (isPermanentPayloadError) {
                        opsToDelete.add(op.id)
                    } else {
                        // Transient network / server failure: preserve queued op and maintain causal order
                        break
                    }
                }
            }

            for (id in opsToDelete) {
                database.syncQueueDao().deleteById(id)
            }

            val remaining = database.syncQueueDao().getAll().size
            if (remaining == 0) {
                _syncStatus.value = "Synced ✓"
            } else {
                _syncStatus.value = "Pending $remaining · ${lastErrorMsg ?: "retry soon"}"
            }
        } catch (e: Exception) {
            Log.e(tag, "Queue flush failed", e)
            val remaining = database.syncQueueDao().getAll().size
            _syncStatus.value = "Pending $remaining · ${e.message ?: "retry soon"}"
        } finally {
            isFlushing = false
        }
    }

    suspend fun clearSyncQueue() = withContext(Dispatchers.IO) {
        database.syncQueueDao().deleteAll()
        _syncStatus.value = "Synced ✓"
    }

    // ==================== QUOTATIONS / ESTIMATES ====================
    val allQuotations: Flow<List<com.example.data.model.QuotationRecord>> = database.quotationDao().getAllQuotations()

    suspend fun saveQuotation(quotation: com.example.data.model.QuotationRecord) = withContext(Dispatchers.IO) {
        val existingQuoteNos = database.quotationDao().getAllQuotationsList().map { it.quotationNo }
        database.quotationDao().insert(quotation)
        appSettingsManager.advanceQuoteCounterIfUsed(quotation.quotationNo, existingQuoteNos)
        enqueueOp("upsertQuotations", quotationListAdapter.toJson(listOf(quotation)))
        try {
            supabaseClient.upsertQuotations(listOf(quotation))
        } catch (e: Exception) {
            Log.w(tag, "Immediate upsert to Supabase failed, queued for sync: ${e.message}")
        }
        flushQueue()
    }

    suspend fun deleteQuotation(id: String) = withContext(Dispatchers.IO) {
        database.quotationDao().deleteById(id)
        enqueueOp("deleteQuotation", id)
        try {
            supabaseClient.deleteQuotations(listOf(id))
        } catch (e: Exception) {
            Log.w(tag, "Immediate delete from Supabase failed, queued for sync: ${e.message}")
        }
        flushQueue()
    }

    /**
     * Converts an accepted Quotation into a confirmed Sale:
     * 1. Marks Quotation status as "Converted"
     * 2. Automatically deducts items from stock (Stock OUT)
     * 3. Creates transaction records and queues sync
     */
    suspend fun convertQuotationToSale(quotation: com.example.data.model.QuotationRecord): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val items = com.example.util.InvoicePrintManager.parseLineItems(quotation.itemsJson)
            val updatedQuot = quotation.copy(status = "Converted")
            database.quotationDao().insert(updatedQuot)
            enqueueOp("upsertQuotations", quotationListAdapter.toJson(listOf(updatedQuot)))
            try {
                supabaseClient.upsertQuotations(listOf(updatedQuot))
            } catch (e: Exception) {
                Log.w(tag, "Immediate sync of converted quotation failed: ${e.message}")
            }

            val now = nowIso()
            val txList = mutableListOf<TransactionRecord>()
            val itemsToUpdate = mutableListOf<Item>()

            for (lineItem in items) {
                if (lineItem.itemId != null) {
                    val existing = database.itemDao().getItemByIdOnce(lineItem.itemId)
                    if (existing != null) {
                        val newQty = existing.qty - lineItem.qty
                        val updatedItem = existing.copy(qty = newQty, updatedAt = now)
                        itemsToUpdate.add(updatedItem)

                        val tx = TransactionRecord(
                            clientId = UUID.randomUUID().toString(),
                            itemId = existing.id,
                            itemName = existing.name,
                            action = "out",
                            qty = lineItem.qty,
                            balance = newQty,
                            note = "Sale Est #${quotation.quotationNo} (${quotation.customerName})",
                            unit = existing.unit,
                            createdAt = now
                        )
                        txList.add(tx)
                    }
                }
            }

            if (itemsToUpdate.isNotEmpty()) {
                database.itemDao().insertAll(itemsToUpdate)
                notifySearchWidgetChanged()
                enqueueOp("upsert", itemListAdapter.toJson(itemsToUpdate))
            }
            if (txList.isNotEmpty()) {
                database.transactionDao().insertAll(txList)
                enqueueOp("tx", txListAdapter.toJson(txList))
            }
            recordAudit(
                "QUOTATION_SALE",
                "Converted Estimate #${quotation.quotationNo} to sale (${itemsToUpdate.size} stock items deducted)"
            )

            flushQueue()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed to convert quotation to sale", e)
            Result.failure(e)
        }
    }

    // ==================== GST BILLS & INVOICES ====================
    val allGstBills: Flow<List<com.example.data.model.GstBillRecord>> = database.gstBillDao().getAllGstBills()

    suspend fun saveGstBill(bill: com.example.data.model.GstBillRecord) = withContext(Dispatchers.IO) {
        database.gstBillDao().insert(bill)
        enqueueOp("upsertGstBills", gstBillListAdapter.toJson(listOf(bill)))
        flushQueue()
    }

    /**
     * Saves a POS/GST bill, deducts matched inventory stock once per line (even when the same item
     * appears in multiple rows), records a SALE entry in daily_cashflow, and marks any source
     * quotation as Converted.
     */
    suspend fun saveAndFinalizeGstBill(
        bill: com.example.data.model.GstBillRecord,
        lineItems: List<com.example.data.model.GstBillLineItem>,
        deductStock: Boolean = true,
        recordCashflowSale: Boolean = true,
        paymentMode: String = "Cash",
        prefilledQuotation: com.example.data.model.QuotationRecord? = null,
        creditAmountToKhata: Double = 0.0,
        customerKhataAccountId: String? = null,
        creditDueDate: String = ""
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val now = nowIso()
            val existingBillNos = database.gstBillDao().getAllGstBillsList().map { it.invoiceNo }
            database.gstBillDao().insert(bill)
            val seqAdvanced = appSettingsManager.advanceInvoiceCounterIfUsed(bill.invoiceNo, existingBillNos)
            enqueueOp("upsertGstBills", gstBillListAdapter.toJson(listOf(bill)))

            var deductedLineCount = 0
            if (deductStock && lineItems.isNotEmpty()) {
                val allItems = database.itemDao().getAllItemsList()
                val itemsById = allItems.associateBy { it.id }.toMutableMap()
                val itemsByName = allItems.associateBy { it.name.trim().lowercase(Locale.US) }

                val txList = mutableListOf<TransactionRecord>()
                val touchedItems = linkedMapOf<String, Item>()

                for (line in lineItems) {
                    if (line.qty <= 0.0) continue
                    val matched = itemsById[line.id]
                        ?: itemsByName[line.name.trim().lowercase(Locale.US)]
                    if (matched != null) {
                        val currentItem = touchedItems[matched.id] ?: matched
                        val newQty = currentItem.qty - line.qty
                        val updatedItem = currentItem.copy(qty = newQty, updatedAt = now)
                        touchedItems[matched.id] = updatedItem
                        itemsById[matched.id] = updatedItem

                        txList.add(
                            TransactionRecord(
                                clientId = UUID.randomUUID().toString(),
                                itemId = matched.id,
                                itemName = matched.name,
                                action = "out",
                                qty = line.qty,
                                balance = newQty,
                                note = "Sale Inv #${bill.invoiceNo} (${bill.customerName.ifBlank { "Walk-in" }})",
                                unit = matched.unit,
                                createdAt = now
                            )
                        )
                        deductedLineCount++
                    }
                }

                if (touchedItems.isNotEmpty()) {
                    val updatedList = touchedItems.values.toList()
                    database.itemDao().insertAll(updatedList)
                    notifySearchWidgetChanged()
                    enqueueOp("upsert", itemListAdapter.toJson(updatedList))
                }
                if (txList.isNotEmpty()) {
                    database.transactionDao().insertAll(txList)
                    enqueueOp("tx", txListAdapter.toJson(txList))
                }
            }

            val safeCreditAmount = KhataMath.roundPaise(
                creditAmountToKhata.coerceIn(0.0, bill.grandTotal.coerceAtLeast(0.0))
            )
            val paidPortion = KhataMath.roundPaise((bill.grandTotal - safeCreditAmount).coerceAtLeast(0.0))
            val saleDate = DateTimeHelper.normalizeDateToIso(
                raw = bill.invoiceDate,
                fallbackDate = DateTimeHelper.utcIsoToLocalDateKey(now)
            )

            if (recordCashflowSale && paidPortion > 0.0) {
                val cashflowMode = paymentMode
                    .replace("Split (", "")
                    .substringBefore("+")
                    .trim()
                    .ifBlank { "Cash" }
                val cashflowRecord = DailyCashflowRecord(
                    id = UUID.randomUUID().toString(),
                    type = "SALE",
                    amount = paidPortion,
                    title = "Bill #${bill.invoiceNo}",
                    category = "Sales",
                    paymentMode = cashflowMode,
                    date = saleDate,
                    note = "Customer: ${bill.customerName.ifBlank { "Walk-in" }}" +
                        if (safeCreditAmount > 0.0) " (Credit ₹${KhataMath.formatAmount(safeCreditAmount)} to Khata)" else "",
                    createdAt = now
                )
                database.dailyCashflowDao().insert(cashflowRecord)
                notifyCashflowWidgetChanged()
                enqueueOp("upsertCashflow", cashflowListAdapter.toJson(listOf(cashflowRecord)))
            }

            if (safeCreditAmount > 0.0) {
                val accounts = database.ledgerDao().getAllAccountsList()
                val cleanCustName = bill.customerName.trim().ifBlank { "Credit Customer" }
                val cleanPhone = bill.customerPhone.trim()
                val existingAcc = customerKhataAccountId?.takeIf { it.isNotBlank() }?.let { targetId ->
                    accounts.firstOrNull { it.id == targetId }
                } ?: accounts.firstOrNull { acc ->
                    !acc.type.equals("SUPPLIER", ignoreCase = true) && (
                        (cleanPhone.isNotBlank() && acc.phone.trim() == cleanPhone) ||
                            acc.name.trim().equals(cleanCustName, ignoreCase = true)
                        )
                }
                val accountId = existingAcc?.id ?: run {
                    val newId = UUID.randomUUID().toString()
                    val newMeta = KhataMetaCodec.encodeAccountMeta(
                        KhataAccountMeta(gstin = bill.customerGstin.trim())
                    )
                    val newAcc = LedgerAccount(
                        id = newId,
                        name = cleanCustName,
                        phone = cleanPhone,
                        address = bill.customerAddress.trim(),
                        type = "CUSTOMER",
                        netBalance = 0.0,
                        notes = newMeta,
                        createdAt = now,
                        updatedAt = now
                    )
                    database.ledgerDao().insertAccount(newAcc)
                    enqueueOp("upsertLedgerAcc", ledgerAccountListAdapter.toJson(listOf(newAcc)))
                    newId
                }
                val itemSummary = lineItems.take(3).joinToString(", ") { "${it.name} (${it.qty.toInt()} ${it.unit})" } +
                    if (lineItems.size > 3) " +${lineItems.size - 3} more" else ""
                val defaultDays = existingAcc?.let { KhataMetaCodec.parseAccountMeta(it.notes).creditDays } ?: 0
                val effectiveDueDate = creditDueDate.trim().ifBlank {
                    if (defaultDays > 0) computeDueDateIso(saleDate, defaultDays) else ""
                }
                addLedgerEntry(
                    accountId = accountId,
                    type = "GAVE",
                    amount = safeCreditAmount,
                    date = saleDate,
                    description = "Bill #${bill.invoiceNo}${if (itemSummary.isNotBlank()) " · $itemSummary" else ""}",
                    billRef = bill.invoiceNo,
                    paymentMode = if (paidPortion > 0.0) "Split Credit" else "Credit Bill",
                    dueDate = effectiveDueDate
                )
            }

            if (prefilledQuotation != null && prefilledQuotation.status != "Converted") {
                val tagNote = "Converted to Inv #${bill.invoiceNo}"
                val updatedNotes = if (prefilledQuotation.notes.isNotBlank()) {
                    if (prefilledQuotation.notes.contains(bill.invoiceNo)) prefilledQuotation.notes
                    else "${prefilledQuotation.notes} | $tagNote"
                } else {
                    tagNote
                }
                val updatedQuot = prefilledQuotation.copy(
                    status = "Converted",
                    notes = updatedNotes
                )
                database.quotationDao().insert(updatedQuot)
                enqueueOp("upsertQuotations", quotationListAdapter.toJson(listOf(updatedQuot)))
            }

            recordAudit(
                "GST_BILL_SALE",
                "Saved Invoice #${bill.invoiceNo} (₹${String.format(Locale.US, "%.2f", bill.grandTotal)}, $deductedLineCount stock lines deducted)"
            )
            if (seqAdvanced && supabaseClient.isConfigured()) {
                enqueueOp(
                    "upsertStoreProfile",
                    StoreProfileSyncCodec.toJsonObject(buildLocalStoreProfileSnapshot()).toString()
                )
            }
            flushQueue()
            Result.success(deductedLineCount)
        } catch (e: Exception) {
            Log.e(tag, "Failed to finalize GST bill #${bill.invoiceNo}", e)
            Result.failure(e)
        }
    }

    suspend fun deleteGstBill(id: String) = withContext(Dispatchers.IO) {
        database.gstBillDao().deleteById(id)
        enqueueOp("deleteGstBills", id)
        flushQueue()
    }

    suspend fun convertQuotationToGstBill(
        quotation: com.example.data.model.QuotationRecord,
        invoiceNo: String? = null,
        customerGstin: String = "",
        isInterState: Boolean = false,
        deductStock: Boolean = true
    ): Result<com.example.data.model.GstBillRecord> = withContext(Dispatchers.IO) {
        try {
            val now = nowIso()
            val existingBillNos = database.gstBillDao().getAllGstBillsList().map { it.invoiceNo }
            val invNumber = invoiceNo?.ifBlank { null }
                ?: appSettingsManager.consumeNextInvoiceNo(existingBillNos)
            val quoteItems = com.example.util.InvoicePrintManager.parseLineItems(quotation.itemsJson)

            // Map quotation line items into GST bill line items and proportionally distribute discount
            val identity = storeProfilePreferenceManager.currentStoreIdentity.value
            val storeGstMode = identity.gstModeEnum
            val configuredStoreGstin = if (storeGstMode == com.example.util.StoreGstMode.UNREGISTERED) "" else identity.storeGstin
            val effectiveInterState = if (storeGstMode == com.example.util.StoreGstMode.REGULAR) {
                com.example.util.GstinComplianceHelper.resolveInterState(
                    storeGstinOrState = configuredStoreGstin.ifBlank { identity.effectiveStateCode },
                    customerGstinOrState = customerGstin,
                    fallback = isInterState
                )
            } else {
                false
            }

            val rawGstLineItems = quoteItems.mapIndexed { idx, qItem ->
                val matched = if (qItem.itemId != null) database.itemDao().getItemByIdOnce(qItem.itemId) else null
                val effectiveRate = if (qItem.qty > 0) {
                    qItem.total / qItem.qty
                } else qItem.unitPrice
                val taxRate = if (storeGstMode == com.example.util.StoreGstMode.REGULAR) quotation.taxPercent else 0.0

                com.example.data.model.GstBillLineItem(
                    id = qItem.itemId ?: "row_$idx",
                    name = qItem.name,
                    hsn = matched?.code?.ifBlank { "8481" } ?: "8481",
                    qty = qItem.qty,
                    rate = effectiveRate,
                    taxRatePercent = taxRate,
                    taxableAmount = 0.0,
                    taxAmount = 0.0,
                    totalAmount = 0.0,
                    unit = qItem.unit.ifBlank { matched?.unit ?: "pcs" },
                    subtitle = qItem.type,
                    imageUrl = matched?.imageUrl
                )
            }

            val gstLineItems = com.example.util.InvoicePrintManager.distributeDiscountAcrossGstLines(
                lines = rawGstLineItems,
                discount = quotation.discount
            )

            val taxableTotal = gstLineItems.sumOf { it.taxableAmount }
            val totalTaxAmount = gstLineItems.sumOf { it.taxAmount }
            val grandTotal = taxableTotal + totalTaxAmount

            val gstBill = com.example.data.model.GstBillRecord(
                id = UUID.randomUUID().toString(),
                invoiceNo = invNumber,
                invoiceDate = DateTimeHelper.localDateKey(),
                customerName = quotation.customerName,
                customerPhone = quotation.customerPhone,
                customerGstin = customerGstin,
                customerAddress = quotation.customerAddress,
                storeGstin = configuredStoreGstin,
                isInterState = effectiveInterState,
                itemsJson = com.example.util.InvoicePrintManager.gstItemsToJson(gstLineItems),
                taxableTotal = taxableTotal,
                totalTaxAmount = totalTaxAmount,
                grandTotal = grandTotal,
                transporterId = "",
                vehicleNo = "",
                quotationId = quotation.id,
                quotationNo = quotation.quotationNo,
                pdfPath = null,
                status = "Generated",
                createdAt = now
            )

            // Save GST bill record to local database & queue for Supabase sync
            database.gstBillDao().insert(gstBill)
            enqueueOp("upsertGstBills", gstBillListAdapter.toJson(listOf(gstBill)))

            // Mark Quotation as converted
            val updatedNotes = if (quotation.notes.isNotBlank()) {
                "${quotation.notes} | Converted to GST Bill #$invNumber"
            } else {
                "Converted to GST Bill #$invNumber"
            }
            val updatedQuot = quotation.copy(status = "Converted", notes = updatedNotes)
            database.quotationDao().insert(updatedQuot)
            enqueueOp("upsertQuotations", quotationListAdapter.toJson(listOf(updatedQuot)))
            try {
                supabaseClient.upsertQuotations(listOf(updatedQuot))
            } catch (e: Exception) {
                Log.w(tag, "Immediate sync of converted quotation failed: ${e.message}")
            }

            // Deduct stock if requested
            if (deductStock) {
                val txList = mutableListOf<TransactionRecord>()
                val itemsToUpdate = mutableListOf<Item>()

                for (lineItem in quoteItems) {
                    if (lineItem.itemId != null) {
                        val existing = database.itemDao().getItemByIdOnce(lineItem.itemId)
                        if (existing != null) {
                            val newQty = existing.qty - lineItem.qty
                            val updatedItem = existing.copy(qty = newQty, updatedAt = now)
                            itemsToUpdate.add(updatedItem)

                            val tx = TransactionRecord(
                                clientId = UUID.randomUUID().toString(),
                                itemId = existing.id,
                                itemName = existing.name,
                                action = "out",
                                qty = lineItem.qty,
                                balance = newQty,
                                note = "GST Inv #$invNumber (Est #${quotation.quotationNo})",
                                unit = existing.unit,
                                createdAt = now
                            )
                            txList.add(tx)
                        }
                    }
                }

                if (itemsToUpdate.isNotEmpty()) {
                    database.itemDao().insertAll(itemsToUpdate)
                    notifySearchWidgetChanged()
                    enqueueOp("upsert", itemListAdapter.toJson(itemsToUpdate))
                }
                if (txList.isNotEmpty()) {
                    database.transactionDao().insertAll(txList)
                    enqueueOp("tx", txListAdapter.toJson(txList))
                }
            }
            recordAudit(
                "GST_BILL_SALE",
                "Generated GST Bill #$invNumber from Estimate #${quotation.quotationNo}${if (deductStock) " (stock deducted)" else ""}"
            )

            flushQueue()
            Result.success(gstBill)
        } catch (e: Exception) {
            Log.e(tag, "Failed to convert quotation to GST bill", e)
            Result.failure(e)
        }
    }

    // ==================== LEDGER / KHATA ====================
    val allLedgerAccounts: Flow<List<com.example.data.model.LedgerAccount>> = database.ledgerDao().getAllAccounts()
    val allLedgerEntries: Flow<List<com.example.data.model.LedgerEntry>> = database.ledgerDao().getAllEntriesFlow()
    val allBakiCaptures: Flow<List<BakiCapture>> = database.bakiCaptureDao().getAllCaptures()

    private val _bakiCapturesSyncing = MutableStateFlow(false)
    val bakiCapturesSyncing: StateFlow<Boolean> = _bakiCapturesSyncing.asStateFlow()

    private val _bakiCapturesError = MutableStateFlow<String?>(null)
    val bakiCapturesError: StateFlow<String?> = _bakiCapturesError.asStateFlow()

    suspend fun refreshBakiCaptures(limit: Int = 200): Result<Int> = withContext(Dispatchers.IO) {
        if (!supabaseClient.isConfigured()) {
            val msg = "Supabase not configured. Set SUPABASE_URL and SUPABASE_KEY in Secrets."
            _bakiCapturesError.value = msg
            return@withContext Result.failure(IllegalStateException(msg))
        }
        _bakiCapturesSyncing.value = true
        _bakiCapturesError.value = null
        try {
            val captures = supabaseClient.fetchBakiCaptures(limit = limit)
            val remoteIds = captures.map { it.id }.toSet()
            val localList = database.bakiCaptureDao().getAllCapturesList()
            for (local in localList) {
                if (local.id !in remoteIds) {
                    database.bakiCaptureDao().deleteById(local.id)
                }
            }
            if (captures.isNotEmpty()) {
                database.bakiCaptureDao().insertAll(captures)
            }
            _bakiCapturesError.value = null
            Result.success(captures.size)
        } catch (e: Exception) {
            Log.w(tag, "Failed to refresh baki captures", e)
            val msg = e.message ?: "Unable to fetch credit captures"
            _bakiCapturesError.value = msg
            Result.failure(e)
        } finally {
            _bakiCapturesSyncing.value = false
        }
    }

    suspend fun setBakiCaptureSettled(capture: BakiCapture, settled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val settledAt = if (settled) nowIso() else null
            supabaseClient.updateBakiCaptureSettled(capture.id, settled, settledAt)
            database.bakiCaptureDao().insert(capture.copy(isSettled = settled, settledAt = settledAt))
            _bakiCapturesError.value = null
            recordAudit(
                if (settled) "SETTLE_BAKI_CAPTURE" else "REOPEN_BAKI_CAPTURE",
                "${if (settled) "Marked settled" else "Marked pending"} baki capture #${capture.id} (${capture.customerName} ₹${capture.amountRupees})"
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed updating baki capture settled status", e)
            _bakiCapturesError.value = e.message ?: "Failed updating credit capture"
            Result.failure(e)
        }
    }

    suspend fun deleteBakiCapture(capture: BakiCapture): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            supabaseClient.deleteBakiCapture(capture.id)
            database.bakiCaptureDao().deleteById(capture.id)
            _bakiCapturesError.value = null
            recordAudit(
                "DELETE_BAKI_CAPTURE",
                "Deleted baki capture #${capture.id} (${capture.customerName} ₹${capture.amountRupees})"
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed deleting baki capture #${capture.id}", e)
            _bakiCapturesError.value = e.message ?: "Failed deleting credit capture"
            Result.failure(e)
        }
    }

    fun getEntriesForAccount(accountId: String): Flow<List<com.example.data.model.LedgerEntry>> {
        return database.ledgerDao().getEntriesForAccount(accountId)
    }

    suspend fun saveLedgerAccount(account: com.example.data.model.LedgerAccount) = withContext(Dispatchers.IO) {
        val now = nowIso()
        val existing = database.ledgerDao().getAccountById(account.id)
        if (existing == null) {
            val openingAmt = KhataMath.roundPaise(account.netBalance)
            val baseAccount = account.copy(
                netBalance = 0.0,
                creditLimit = KhataMath.roundPaise(account.creditLimit.coerceAtLeast(0.0)),
                createdAt = account.createdAt.ifBlank { now },
                updatedAt = now
            )
            database.ledgerDao().insertAccount(baseAccount)
            enqueueOp("upsertLedgerAcc", ledgerAccountListAdapter.toJson(listOf(baseAccount)))
            if (!KhataMath.isSettled(openingAmt)) {
                val isSupplier = baseAccount.type.equals("SUPPLIER", ignoreCase = true)
                val entryType = if (isSupplier) {
                    if (openingAmt > 0) "GOT" else "GAVE"
                } else {
                    if (openingAmt > 0) "GAVE" else "GOT"
                }
                val entryDate = DateTimeHelper.normalizeDateToIso(
                    baseAccount.createdAt,
                    DateTimeHelper.localDateKey()
                )
                addLedgerEntry(
                    accountId = baseAccount.id,
                    type = entryType,
                    amount = abs(openingAmt),
                    date = entryDate,
                    description = "Opening Balance",
                    billRef = "",
                    paymentMode = "Opening Balance",
                    isOpeningBalance = true
                )
            }
            recordAudit("CREATE_KHATA_ACCOUNT", "Created ${baseAccount.type} Khata account: ${baseAccount.name}")
        } else {
            val updated = account.copy(
                netBalance = existing.netBalance, // Keep computed ledger balance intact on profile edits
                creditLimit = KhataMath.roundPaise(account.creditLimit.coerceAtLeast(0.0)),
                createdAt = existing.createdAt,
                updatedAt = now
            )
            database.ledgerDao().insertAccount(updated)
            enqueueOp("upsertLedgerAcc", ledgerAccountListAdapter.toJson(listOf(updated)))
            if (!existing.type.equals(updated.type, ignoreCase = true)) {
                recalculateAccountBalanceInternal(updated.id)
            }
            recordAudit("EDIT_KHATA_ACCOUNT", "Updated Khata account: ${updated.name} (${updated.type})")
        }
        flushQueue()
    }

    suspend fun deleteLedgerAccount(id: String) = withContext(Dispatchers.IO) {
        val existing = database.ledgerDao().getAccountById(id)
        database.ledgerDao().deleteEntriesForAccount(id)
        database.ledgerDao().deleteAccountById(id)
        enqueueOp("deleteLedgerAcc", id)
        if (existing != null) {
            recordAudit("DELETE_KHATA_ACCOUNT", "Deleted Khata account: ${existing.name} (Bal: ₹${KhataMath.formatAmount(existing.netBalance)})")
        }
        flushQueue()
    }

    suspend fun addLedgerEntry(
        accountId: String,
        type: String, // "GAVE" (Debit) or "GOT" (Credit)
        amount: Double,
        date: String,
        description: String,
        billRef: String,
        paymentMode: String = "",
        paymentRef: String = "",
        dueDate: String = "",
        siteName: String = "",
        alsoRecordCashflow: Boolean = false,
        isOpeningBalance: Boolean = false,
        billPhotoUrl: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val roundedAmount = KhataMath.roundPaise(amount)
            if (roundedAmount <= 0.0) {
                return@withContext Result.failure(IllegalArgumentException("Amount must be greater than zero"))
            }
            val account = database.ledgerDao().getAccountById(accountId)
                ?: return@withContext Result.failure(Exception("Account not found"))

            val now = nowIso()
            val normalizedDate = DateTimeHelper.normalizeDateToIso(date, DateTimeHelper.localDateKey())
            val actorEmail = authManager.currentUserEmail.value.orEmpty().trim().ifBlank { "Staff" }
            val existingMeta = KhataMetaCodec.parseEntryMeta(description)
            val resolvedMode = paymentMode.trim().ifBlank { existingMeta.paymentMode }
            val resolvedRef = paymentRef.trim().ifBlank { existingMeta.paymentRef }
            val resolvedDue = dueDate.trim().ifBlank { existingMeta.dueDate }
            val resolvedSite = siteName.trim().ifBlank { existingMeta.siteName }
            val resolvedBy = existingMeta.recordedBy.ifBlank { actorEmail }
            val resolvedBillPhoto = billPhotoUrl.trim().ifBlank { existingMeta.billPhotoUrl }

            var linkedCashflowId = existingMeta.syncedCashflowId
            if (alsoRecordCashflow && linkedCashflowId.isBlank()) {
                val cfId = UUID.randomUUID().toString()
                val isSupplier = account.type.equals("SUPPLIER", ignoreCase = true)
                val cfType = if (type.equals("GOT", ignoreCase = true)) "SALE" else "EXPENSE"
                val cfCategory = if (isSupplier) "Supplier Payment" else "Khata Collection"
                val cfTitle = "${account.name}: ${existingMeta.cleanDescription.ifBlank { if (cfType == "SALE") "Khata Received" else "Khata Paid" }}"
                val cfMode = resolvedMode.ifBlank { "Cash" }
                val cfRecord = DailyCashflowRecord(
                    id = cfId,
                    type = cfType,
                    amount = roundedAmount,
                    title = cfTitle,
                    category = cfCategory,
                    paymentMode = cfMode,
                    date = normalizedDate,
                    note = "Synced from Khata${if (billRef.isNotBlank()) " (Bill #$billRef)" else ""}",
                    createdAt = now
                )
                database.dailyCashflowDao().insert(cfRecord)
                notifyCashflowWidgetChanged()
                enqueueOp("upsertCashflow", cashflowListAdapter.toJson(listOf(cfRecord)))
                linkedCashflowId = cfId
            }

            val encodedDescription = KhataMetaCodec.encodeEntryMeta(
                KhataEntryMeta(
                    cleanDescription = existingMeta.cleanDescription,
                    paymentMode = resolvedMode,
                    paymentRef = resolvedRef,
                    dueDate = resolvedDue,
                    siteName = resolvedSite,
                    recordedBy = resolvedBy,
                    isOpeningBalance = isOpeningBalance || existingMeta.isOpeningBalance,
                    syncedCashflowId = linkedCashflowId,
                    billPhotoUrl = resolvedBillPhoto
                )
            )

            val entry = com.example.data.model.LedgerEntry(
                id = UUID.randomUUID().toString(),
                accountId = accountId,
                type = type.uppercase(Locale.US),
                amount = roundedAmount,
                balanceAfter = 0.0, // Computed accurately chronologically below
                date = normalizedDate,
                description = encodedDescription,
                billRef = billRef.trim(),
                createdAt = now
            )

            database.ledgerDao().insertEntry(entry)
            enqueueOp("upsertLedgerEntry", ledgerEntryListAdapter.toJson(listOf(entry)))
            recalculateAccountBalanceInternal(accountId)

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed to add ledger entry", e)
            Result.failure(e)
        }
    }

    suspend fun updateLedgerEntry(
        updatedEntry: com.example.data.model.LedgerEntry
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val roundedAmount = KhataMath.roundPaise(updatedEntry.amount)
            if (roundedAmount <= 0.0) {
                return@withContext Result.failure(IllegalArgumentException("Amount must be greater than zero"))
            }
            val meta = KhataMetaCodec.parseEntryMeta(updatedEntry.description)
            val actor = authManager.currentUserEmail.value.orEmpty().trim().ifBlank { "Staff" }
            val updatedDesc = KhataMetaCodec.encodeEntryMeta(
                meta.copy(recordedBy = meta.recordedBy.ifBlank { actor })
            )
            val normalized = updatedEntry.copy(
                type = updatedEntry.type.uppercase(Locale.US),
                amount = roundedAmount,
                date = DateTimeHelper.normalizeDateToIso(updatedEntry.date, DateTimeHelper.localDateKey()),
                description = updatedDesc,
                billRef = updatedEntry.billRef.trim()
            )
            database.ledgerDao().insertEntry(normalized)
            enqueueOp("upsertLedgerEntry", ledgerEntryListAdapter.toJson(listOf(normalized)))
            recordAudit(
                "EDIT_KHATA_ENTRY",
                "Edited entry ${normalized.id.take(8)} on account ${normalized.accountId.take(8)}: ${normalized.type} ₹${KhataMath.formatAmount(roundedAmount)}"
            )
            recalculateAccountBalanceInternal(normalized.accountId)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed to update ledger entry", e)
            Result.failure(e)
        }
    }

    suspend fun deleteLedgerEntry(entryId: String, accountId: String) = withContext(Dispatchers.IO) {
        val targetEntry = database.ledgerDao().getEntriesForAccountOnce(accountId).firstOrNull { it.id == entryId }
        val linkedCfId = targetEntry?.let { KhataMetaCodec.parseEntryMeta(it.description).syncedCashflowId }.orEmpty()
        if (linkedCfId.isNotBlank()) {
            database.dailyCashflowDao().deleteById(linkedCfId)
            notifyCashflowWidgetChanged()
            enqueueOp("deleteCashflow", linkedCfId)
        }
        database.ledgerDao().deleteEntryById(entryId)
        enqueueOp("deleteLedgerEntry", entryId)
        recordAudit("DELETE_KHATA_ENTRY", "Deleted entry ${entryId.take(8)} from account ${accountId.take(8)}")
        recalculateAccountBalanceInternal(accountId)
    }

    private fun computeDueDateIso(baseIsoDate: String, daysToAdd: Int): String {
        if (daysToAdd <= 0) return ""
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val base = sdf.parse(DateTimeHelper.normalizeDateToIso(baseIsoDate, DateTimeHelper.localDateKey()))
                ?: return ""
            val cal = java.util.Calendar.getInstance()
            cal.time = base
            cal.add(java.util.Calendar.DAY_OF_YEAR, daysToAdd)
            sdf.format(cal.time)
        } catch (_: Exception) {
            ""
        }
    }

    val allDailyCashflow: Flow<List<com.example.data.model.DailyCashflowRecord>> = database.dailyCashflowDao().getAllCashflow()

    fun getCashflowForMonth(monthPrefix: String): Flow<List<com.example.data.model.DailyCashflowRecord>> {
        return database.dailyCashflowDao().getCashflowForMonth(monthPrefix)
    }

    suspend fun addDailyCashflow(record: com.example.data.model.DailyCashflowRecord): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            database.dailyCashflowDao().insert(record)
            notifyCashflowWidgetChanged()
            enqueueOp("upsertCashflow", cashflowListAdapter.toJson(listOf(record)))
            try {
                supabaseClient.upsertCashflow(listOf(record))
            } catch (e: Exception) {
                Log.w(tag, "Direct upsert cashflow failed, queued for background sync", e)
            }
            flushQueue()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed to insert cashflow record", e)
            Result.failure(e)
        }
    }

    suspend fun updateDailyCashflow(record: com.example.data.model.DailyCashflowRecord): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            database.dailyCashflowDao().update(record)
            notifyCashflowWidgetChanged()
            enqueueOp("upsertCashflow", cashflowListAdapter.toJson(listOf(record)))
            try {
                supabaseClient.upsertCashflow(listOf(record))
            } catch (e: Exception) {
                Log.w(tag, "Direct update cashflow failed, queued for background sync", e)
            }
            flushQueue()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed to update cashflow record", e)
            Result.failure(e)
        }
    }

    suspend fun deleteDailyCashflow(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            database.dailyCashflowDao().deleteById(id)
            notifyCashflowWidgetChanged()
            enqueueOp("deleteCashflow", id)
            try {
                supabaseClient.deleteCashflow(listOf(id))
            } catch (e: Exception) {
                Log.w(tag, "Direct delete cashflow failed, queued for background sync", e)
            }
            flushQueue()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "Failed to delete cashflow record", e)
            Result.failure(e)
        }
    }

    suspend fun recategorizeExpenseCategory(
        fromCategory: String,
        toCategory: String,
        monthPrefix: String? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val cleanFrom = fromCategory.trim()
            val cleanTo = toCategory.trim()
            if (cleanFrom.isBlank() || cleanTo.isBlank() || cleanFrom.equals(cleanTo, ignoreCase = true)) {
                return@withContext Result.success(0)
            }
            val matches = database.dailyCashflowDao().getAllCashflowList().filter { rec ->
                rec.type.equals("EXPENSE", ignoreCase = true) &&
                    rec.category.trim().equals(cleanFrom, ignoreCase = true) &&
                    (monthPrefix.isNullOrBlank() || rec.date.startsWith(monthPrefix))
            }
            if (matches.isEmpty()) {
                return@withContext Result.success(0)
            }
            val updated = matches.map { rec ->
                val updatedTitle = if (rec.title.isBlank() || rec.title.trim().equals(cleanFrom, ignoreCase = true)) {
                    cleanTo
                } else {
                    rec.title
                }
                rec.copy(category = cleanTo, title = updatedTitle)
            }
            database.dailyCashflowDao().insertAll(updated)
            notifyCashflowWidgetChanged()
            enqueueOp("upsertCashflow", cashflowListAdapter.toJson(updated))
            try {
                supabaseClient.upsertCashflow(updated)
            } catch (e: Exception) {
                Log.w(tag, "Direct recategorize cashflow failed, queued for background sync", e)
            }
            flushQueue()
            Result.success(updated.size)
        } catch (e: Exception) {
            Log.e(tag, "Failed to recategorize expense records", e)
            Result.failure(e)
        }
    }

    private suspend fun recalculateAccountBalanceInternal(accountId: String) {
        val account = database.ledgerDao().getAccountById(accountId) ?: return
        val entries = database.ledgerDao().getEntriesForAccountOnce(accountId)
            .sortedWith(
                compareBy<com.example.data.model.LedgerEntry>(
                    { DateTimeHelper.normalizeDateToIso(it.date, it.date) },
                    { if (KhataMetaCodec.parseEntryMeta(it.description).isOpeningBalance) 0 else 1 },
                    { it.createdAt },
                    { if (KhataBalanceHelper.isCreditEntryType(account.type, it.type)) 0 else 1 },
                    { it.id }
                )
            )

        var runningBalance = 0.0
        val updatedEntries = mutableListOf<com.example.data.model.LedgerEntry>()
        val isSupplier = account.type.equals("SUPPLIER", ignoreCase = true)

        for (entry in entries) {
            val cleanAmt = KhataMath.roundPaise(entry.amount)
            val netDelta = if (isSupplier) {
                if (entry.type.equals("GOT", ignoreCase = true)) cleanAmt else -cleanAmt
            } else {
                if (entry.type.equals("GAVE", ignoreCase = true)) cleanAmt else -cleanAmt
            }
            runningBalance = KhataMath.roundPaise(runningBalance + netDelta)
            val normalizedBalanceAfter = if (KhataMath.isSettled(runningBalance)) 0.0 else runningBalance
            if (abs(entry.balanceAfter - normalizedBalanceAfter) > 0.004 || abs(entry.amount - cleanAmt) > 0.004) {
                updatedEntries.add(entry.copy(amount = cleanAmt, balanceAfter = normalizedBalanceAfter))
            }
        }

        for (u in updatedEntries) {
            database.ledgerDao().insertEntry(u)
            enqueueOp("upsertLedgerEntry", ledgerEntryListAdapter.toJson(listOf(u)))
        }

        val finalNet = if (KhataMath.isSettled(runningBalance)) 0.0 else runningBalance
        val updatedAccount = account.copy(netBalance = finalNet, updatedAt = nowIso())
        database.ledgerDao().insertAccount(updatedAccount)
        enqueueOp("upsertLedgerAcc", ledgerAccountListAdapter.toJson(listOf(updatedAccount)))
        flushQueue()
    }

    private fun buildLocalStoreProfileSnapshot(
        overrideBannerUrl: String? = null,
        includeBannerOverride: Boolean = false,
        overrideLogoUrl: String? = null,
        includeLogoOverride: Boolean = false,
        clearedSignature: Boolean = false,
        clearedQrCode: Boolean = false
    ): RemoteStoreProfile {
        val identity = storeProfilePreferenceManager.currentStoreIdentity.value
        val bank = bankingPreferenceManager.currentBankingInfo.value
        val banner = if (includeBannerOverride) (overrideBannerUrl ?: "") else logoPreferenceManager.getBannerUrl()
        val logo = if (includeLogoOverride) (overrideLogoUrl ?: "") else logoPreferenceManager.getCustomLogoUrl()
        val sigUrl = if (clearedSignature) "" else bank.signatureUrl
        val qrUrl = if (clearedQrCode) "" else bank.qrCodeUrl
        return RemoteStoreProfile(
            bannerUrl = banner,
            logoUrl = logo,
            storeName = identity.storeName.takeIf { it.isNotBlank() } ?: lastKnownRemoteProfile?.storeName,
            location = identity.location,
            roleTitle = identity.roleTitle,
            supervisorName = identity.supervisorName,
            bankName = bank.bankName,
            accountHolder = bank.accountHolder,
            accountNumber = bank.accountNumber,
            ifscCode = bank.ifscCode,
            branchName = bank.branchName,
            upiId = bank.upiId,
            signatureUrl = sigUrl,
            qrCodeUrl = qrUrl,
            festivalConfigJson = festivalPreferenceManager.getRawJsonOrNull(),
            updatedAt = System.currentTimeMillis(),
            invoicePrefix = appSettingsManager.invoicePrefix.value,
            invoiceNextNum = appSettingsManager.nextInvoiceNum.value,
            invoicePadDigits = appSettingsManager.invoicePadDigits.value,
            invoiceIncludeFy = appSettingsManager.invoiceIncludeFy.value,
            invoiceSeqUpdatedAt = appSettingsManager.getInvoiceSeqUpdatedAt().takeIf { it > 0L }
                ?: lastKnownRemoteProfile?.invoiceSeqUpdatedAt,
            quotePrefix = appSettingsManager.quotePrefix.value,
            quoteNextNum = appSettingsManager.nextQuoteNum.value,
            quotePadDigits = appSettingsManager.quotePadDigits.value,
            storeGstMode = identity.storeGstMode,
            storeGstin = identity.storeGstin,
            storeStateCode = identity.effectiveStateCode
        )
    }

    private fun sanitizeHttpsImageUrl(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else null
    }

    private suspend fun syncUnsyncedLocalProfileMediaIfNeeded(remoteProfile: RemoteStoreProfile?) {
        if (!supabaseClient.isConfigured() || !authManager.isAdmin.value) return
        val bank = bankingPreferenceManager.currentBankingInfo.value
        var uploadedSigUrl: String? = null
        var uploadedQrUrl: String? = null

        if (remoteProfile?.signatureUrl.isNullOrBlank() && bank.signatureUrl.isNullOrBlank() && !bank.signaturePath.isNullOrBlank()) {
            val sigBytes = bankingPreferenceManager.readSignatureBytes()
            if (sigBytes != null && sigBytes.isNotEmpty()) {
                val res = supabaseClient.uploadImageToCloudinary(sigBytes, "gst_signature.png")
                val url = res.getOrNull()
                if (!url.isNullOrBlank()) {
                    bankingPreferenceManager.setSignatureCloudUrl(url)
                    uploadedSigUrl = url
                }
            }
        }
        if (remoteProfile?.qrCodeUrl.isNullOrBlank() && bank.qrCodeUrl.isNullOrBlank() && !bank.qrCodePath.isNullOrBlank()) {
            val qrBytes = bankingPreferenceManager.readQrCodeBytes()
            if (qrBytes != null && qrBytes.isNotEmpty()) {
                val res = supabaseClient.uploadImageToCloudinary(qrBytes, "gst_upi_qr.png")
                val url = res.getOrNull()
                if (!url.isNullOrBlank()) {
                    bankingPreferenceManager.setQrCodeCloudUrl(url)
                    uploadedQrUrl = url
                }
            }
        }

        val hasLocalBank = bank.bankName.isNotBlank() || bank.accountNumber.isNotBlank() || bank.upiId.isNotBlank()
        val remoteMissingBank = remoteProfile == null || (
            remoteProfile.bankName.isNullOrBlank() &&
                remoteProfile.accountNumber.isNullOrBlank() &&
                remoteProfile.upiId.isNullOrBlank()
            )
        val identity = storeProfilePreferenceManager.currentStoreIdentity.value
        val remoteMissingIdentity = remoteProfile == null || (
            remoteProfile.storeName.isNullOrBlank() &&
                remoteProfile.location.isNullOrBlank() &&
                remoteProfile.roleTitle.isNullOrBlank()
            )
        val hasLocalCustomIdentity = identity.storeName.isNotBlank() ||
            identity.roleTitle != StoreProfilePreferenceManager.DEFAULT_ROLE_TITLE ||
            identity.location != StoreProfilePreferenceManager.DEFAULT_LOCATION ||
            identity.supervisorName != StoreProfilePreferenceManager.DEFAULT_SUPERVISOR_NAME

        val remoteMissingSeq = remoteProfile == null || remoteProfile.invoicePrefix.isNullOrBlank()
        val hasLocalCustomSeq = appSettingsManager.getInvoiceSeqUpdatedAt() > 0L ||
            appSettingsManager.invoicePrefix.value != AppSettingsManager.DEFAULT_INVOICE_PREFIX ||
            appSettingsManager.nextInvoiceNum.value != AppSettingsManager.DEFAULT_NEXT_INVOICE_NUM ||
            appSettingsManager.invoicePadDigits.value != AppSettingsManager.DEFAULT_PAD_DIGITS ||
            appSettingsManager.invoiceIncludeFy.value

        val remoteMissingGst = remoteProfile == null || remoteProfile.storeGstMode.isNullOrBlank()
        val hasLocalGst = identity.storeGstin.isNotBlank() ||
            identity.storeStateCode.isNotBlank() ||
            identity.storeGstMode != com.example.util.StoreGstMode.REGULAR.code

        if (uploadedSigUrl != null || uploadedQrUrl != null || (hasLocalBank && remoteMissingBank) || (hasLocalCustomIdentity && remoteMissingIdentity) || (hasLocalCustomSeq && remoteMissingSeq) || (hasLocalGst && remoteMissingGst)) {
            val snapshot = buildLocalStoreProfileSnapshot()
            val merged = StoreProfileSyncCodec.merge(remoteProfile, snapshot)
            if (supabaseClient.saveStoreProfile(merged, authManager.currentUserEmail.value)) {
                lastKnownRemoteProfile = merged
            }
        }
    }

    private suspend fun reconcileSequenceCountersFromDb() {
        val billNos = database.gstBillDao().getAllGstBillsList().map { it.invoiceNo }
        val quoteNos = database.quotationDao().getAllQuotationsList().map { it.quotationNo }
        appSettingsManager.reconcileWithExistingDocuments(billNos, quoteNos)
    }

    private suspend fun applyRemoteStoreProfile(remote: RemoteStoreProfile) {
        val safeBannerUrl = sanitizeHttpsImageUrl(remote.bannerUrl)
        val safeLogoUrl = sanitizeHttpsImageUrl(remote.logoUrl)
        val safeSigUrl = sanitizeHttpsImageUrl(remote.signatureUrl)
        val safeQrUrl = sanitizeHttpsImageUrl(remote.qrCodeUrl)
        val safeFestivalJson = remote.festivalConfigJson?.let { raw ->
            FestivalStudioCodec.fromJsonString(raw)?.let { parsed ->
                FestivalStudioCodec.toJsonString(parsed)
            }
        }
        val sanitizedRemote = remote.copy(
            bannerUrl = safeBannerUrl,
            logoUrl = safeLogoUrl,
            signatureUrl = safeSigUrl,
            qrCodeUrl = safeQrUrl,
            festivalConfigJson = safeFestivalJson
        )
        lastKnownRemoteProfile = StoreProfileSyncCodec.merge(lastKnownRemoteProfile, sanitizedRemote)
        logoPreferenceManager.applyRemoteUrls(safeBannerUrl, safeLogoUrl)
        storeProfilePreferenceManager.applyRemoteStoreIdentity(
            storeName = remote.storeName,
            supervisorName = remote.supervisorName,
            roleTitle = remote.roleTitle,
            location = remote.location,
            storeGstMode = remote.storeGstMode,
            storeGstin = remote.storeGstin,
            storeStateCode = remote.storeStateCode
        )
        bankingPreferenceManager.applyRemoteBankDetails(
            bankName = remote.bankName,
            accountHolder = remote.accountHolder,
            accountNumber = remote.accountNumber,
            ifscCode = remote.ifscCode,
            branchName = remote.branchName,
            upiId = remote.upiId
        )
        festivalPreferenceManager.applyRemoteJson(safeFestivalJson)
        appSettingsManager.applyRemoteSequenceProfile(remote)
        authManager.refreshCurrentUserRole()

        val currentBank = bankingPreferenceManager.currentBankingInfo.value
        if (safeSigUrl != null) {
            if (safeSigUrl.isBlank()) {
                if (currentBank.signaturePath != null || !currentBank.signatureUrl.isNullOrBlank()) {
                    bankingPreferenceManager.clearSignature(markClearedForSync = false)
                }
            } else {
                val localSigFileMissing = currentBank.signaturePath.isNullOrBlank() || !File(currentBank.signaturePath).exists()
                if (safeSigUrl != currentBank.signatureUrl || localSigFileMissing) {
                    val bytes = supabaseClient.downloadImageBytes(safeSigUrl)
                    if (bytes != null && bytes.isNotEmpty()) {
                        bankingPreferenceManager.saveSignatureFromBytes(bytes, safeSigUrl)
                    } else {
                        bankingPreferenceManager.setSignatureCloudUrl(safeSigUrl)
                    }
                }
            }
        }

        if (safeQrUrl != null) {
            if (safeQrUrl.isBlank()) {
                if (currentBank.qrCodePath != null || !currentBank.qrCodeUrl.isNullOrBlank()) {
                    bankingPreferenceManager.clearQrCode(markClearedForSync = false)
                }
            } else {
                val localQrFileMissing = currentBank.qrCodePath.isNullOrBlank() || !File(currentBank.qrCodePath).exists()
                if (safeQrUrl != currentBank.qrCodeUrl || localQrFileMissing) {
                    val bytes = supabaseClient.downloadImageBytes(safeQrUrl)
                    if (bytes != null && bytes.isNotEmpty()) {
                        bankingPreferenceManager.saveQrCodeFromBytes(bytes, safeQrUrl)
                    } else {
                        bankingPreferenceManager.setQrCodeCloudUrl(safeQrUrl)
                    }
                }
            }
        }
    }

    private suspend fun pushStoreProfileMerged(localSnapshot: RemoteStoreProfile) {
        if (!supabaseClient.isConfigured()) return
        val existingRemote = if (isOnline()) {
            runCatching { supabaseClient.fetchStoreProfile() }.getOrNull() ?: lastKnownRemoteProfile
        } else {
            lastKnownRemoteProfile
        }
        val merged = StoreProfileSyncCodec.merge(existingRemote, localSnapshot)
        lastKnownRemoteProfile = merged
        if (isOnline()) {
            val saved = supabaseClient.saveStoreProfile(merged, authManager.currentUserEmail.value)
            if (saved) {
                _syncStatus.value = "Synced ✓"
                return
            }
        }
        enqueueOp("upsertStoreProfile", StoreProfileSyncCodec.toJsonObject(merged).toString())
        flushQueue()
    }

    suspend fun fetchStoreProfile(): Pair<String?, String?> {
        if (!supabaseClient.isConfigured()) return (null to null)
        val profile = supabaseClient.fetchStoreProfile()
        if (profile != null) {
            applyRemoteStoreProfile(profile)
        }
        return (profile?.bannerUrl to profile?.logoUrl)
    }

    suspend fun saveStoreProfile(bannerUrl: String?, logoUrl: String?) = withContext(Dispatchers.IO) {
        val snapshot = buildLocalStoreProfileSnapshot(
            overrideBannerUrl = bannerUrl,
            includeBannerOverride = true,
            overrideLogoUrl = logoUrl,
            includeLogoOverride = true
        )
        pushStoreProfileMerged(snapshot)
    }

    suspend fun saveAndSyncStoreIdentity(
        storeName: String,
        supervisorName: String,
        roleTitle: String,
        location: String
    ) = withContext(Dispatchers.IO) {
        storeProfilePreferenceManager.saveStoreIdentity(storeName, supervisorName, roleTitle, location)
        val snapshot = buildLocalStoreProfileSnapshot().copy(
            storeName = storeName.trim(),
            supervisorName = supervisorName.trim().ifBlank { StoreProfilePreferenceManager.DEFAULT_SUPERVISOR_NAME },
            roleTitle = roleTitle.trim().ifBlank { StoreProfilePreferenceManager.DEFAULT_ROLE_TITLE },
            location = location.trim().ifBlank { StoreProfilePreferenceManager.DEFAULT_LOCATION },
            updatedAt = System.currentTimeMillis()
        )
        pushStoreProfileMerged(snapshot)
    }

    suspend fun saveAndSyncStoreGstConfig(
        gstMode: String,
        storeGstin: String,
        storeStateCode: String
    ) = withContext(Dispatchers.IO) {
        storeProfilePreferenceManager.saveStoreGstConfig(
            gstMode = gstMode,
            storeGstin = storeGstin,
            storeStateCode = storeStateCode
        )
        val updated = storeProfilePreferenceManager.currentStoreIdentity.value
        recordAudit(
            "UPDATE_STORE_GST",
            "Updated GST mode to ${updated.gstModeEnum.label} (${updated.storeGstin.ifBlank { "No GSTIN" }}, State ${updated.effectiveStateCode.ifBlank { "-" }})"
        )
        val snapshot = buildLocalStoreProfileSnapshot().copy(
            storeGstMode = updated.storeGstMode,
            storeGstin = updated.storeGstin,
            storeStateCode = updated.effectiveStateCode,
            updatedAt = System.currentTimeMillis()
        )
        pushStoreProfileMerged(snapshot)
    }

    suspend fun saveAndSyncInvoiceSequence(
        prefix: String,
        nextNum: Int,
        padDigits: Int,
        includeFy: Boolean,
        quotePrefix: String,
        nextQuoteNum: Int,
        quotePadDigits: Int
    ) = withContext(Dispatchers.IO) {
        val nowTs = System.currentTimeMillis()
        appSettingsManager.setInvoiceSequence(
            prefix = prefix,
            nextNum = nextNum,
            padDigits = padDigits,
            includeFy = includeFy,
            updatedAt = nowTs
        )
        appSettingsManager.setQuoteSequence(
            prefix = quotePrefix,
            nextNum = nextQuoteNum,
            padDigits = quotePadDigits,
            updatedAt = nowTs
        )
        val nextInvPreview = appSettingsManager.previewNextInvoiceNo()
        val nextQuotePreview = appSettingsManager.previewNextQuoteNo()
        recordAudit(
            "UPDATE_INVOICE_SEQ",
            "Updated invoice sequence to $nextInvPreview (quote next: $nextQuotePreview)"
        )
        val snapshot = buildLocalStoreProfileSnapshot()
        pushStoreProfileMerged(snapshot)
    }

    suspend fun saveAndSyncBankDetails(
        bankName: String,
        accountHolder: String,
        accountNumber: String,
        ifscCode: String,
        branchName: String,
        upiId: String
    ) = withContext(Dispatchers.IO) {
        bankingPreferenceManager.saveBankDetails(
            bankName, accountHolder, accountNumber, ifscCode, branchName, upiId
        )
        val snapshot = buildLocalStoreProfileSnapshot()
        pushStoreProfileMerged(snapshot)
    }

    suspend fun saveAndSyncSignature(uri: android.net.Uri): Result<String> = withContext(Dispatchers.IO) {
        val res = bankingPreferenceManager.saveSignatureFromUri(uri)
        if (res.isSuccess) {
            val bytes = bankingPreferenceManager.readSignatureBytes()
            if (bytes != null && bytes.isNotEmpty() && supabaseClient.isConfigured()) {
                val uploadRes = supabaseClient.uploadImageToCloudinary(bytes, "gst_signature.png")
                val url = uploadRes.getOrNull()
                if (!url.isNullOrBlank()) {
                    bankingPreferenceManager.setSignatureCloudUrl(url)
                }
            }
            pushStoreProfileMerged(buildLocalStoreProfileSnapshot())
        }
        res
    }

    suspend fun saveAndSyncQrCode(uri: android.net.Uri): Result<String> = withContext(Dispatchers.IO) {
        val res = bankingPreferenceManager.saveQrCodeFromUri(uri)
        if (res.isSuccess) {
            val bytes = bankingPreferenceManager.readQrCodeBytes()
            if (bytes != null && bytes.isNotEmpty() && supabaseClient.isConfigured()) {
                val uploadRes = supabaseClient.uploadImageToCloudinary(bytes, "gst_upi_qr.png")
                val url = uploadRes.getOrNull()
                if (!url.isNullOrBlank()) {
                    bankingPreferenceManager.setQrCodeCloudUrl(url)
                }
            }
            pushStoreProfileMerged(buildLocalStoreProfileSnapshot())
        }
        res
    }

    suspend fun clearAndSyncSignature() = withContext(Dispatchers.IO) {
        bankingPreferenceManager.clearSignature(markClearedForSync = true)
        pushStoreProfileMerged(buildLocalStoreProfileSnapshot(clearedSignature = true))
    }

    suspend fun clearAndSyncQrCode() = withContext(Dispatchers.IO) {
        bankingPreferenceManager.clearQrCode(markClearedForSync = true)
        pushStoreProfileMerged(buildLocalStoreProfileSnapshot(clearedQrCode = true))
    }

    suspend fun saveAndSyncFestivalStudio(
        config: FestivalStudioConfig,
        localBannerUris: Map<Int, android.net.Uri> = emptyMap()
    ): Boolean = withContext(Dispatchers.IO) {
        val sourceList = config.effectiveCustomFestivals().toMutableList()
        var uploadFailed = false

        localBannerUris.forEach { (idx, localUri) ->
            if (idx !in sourceList.indices) return@forEach
            val bytes = try {
                context.contentResolver.openInputStream(localUri)?.use { it.readBytes() }
            } catch (e: Exception) {
                Log.w(tag, "Failed reading banner URI $localUri", e)
                null
            }
            if (bytes != null && bytes.isNotEmpty()) {
                if (supabaseClient.isConfigured() && isOnline()) {
                    val uploaded = supabaseClient.uploadImageToCloudinary(
                        bytes,
                        "festival_banner_${System.currentTimeMillis()}_$idx.jpg"
                    ).getOrNull()
                    if (!uploaded.isNullOrBlank()) {
                        sourceList[idx] = sourceList[idx].copy(bannerImageUrl = uploaded)
                    } else {
                        uploadFailed = true
                    }
                } else {
                    uploadFailed = true
                }
            }
        }

        val finalCustomList = sourceList.toList()
        val stampedConfig = config.copy(
            customFestival = finalCustomList.firstOrNull() ?: com.example.data.model.FestivalConfig(),
            customFestivals = finalCustomList,
            updatedAt = System.currentTimeMillis()
        )
        val rawJson = festivalPreferenceManager.saveConfig(stampedConfig)
        val snapshot = buildLocalStoreProfileSnapshot().copy(
            festivalConfigJson = rawJson,
            updatedAt = stampedConfig.updatedAt
        )
        pushStoreProfileMerged(snapshot)
        !uploadFailed
    }

    suspend fun getProcessedTintRecordIds(): Set<String> = withContext(Dispatchers.IO) {
        val fromDb = database.colorTintDao().getAllProcessedRecordIds().toSet()
        val prefs = context.getSharedPreferences("tint_machine_prefs", Context.MODE_PRIVATE)
        val fromPrefs = prefs.getStringSet("processed_tint_ids", emptySet()) ?: emptySet()
        fromDb + fromPrefs
    }

    suspend fun processColorMachineImport(
        rows: List<com.example.util.ParsedTintRow>,
        manualItemMappings: Map<String, String> = emptyMap(),
        autoCreateMissing: Boolean = false
    ): Result<ColorMachineImportResult> = withContext(Dispatchers.IO) {
        try {
            val processedIds = getProcessedTintRecordIds().toMutableSet()
            val allCurrentItems = database.itemDao().getAllItemsList().associateBy { it.id }.toMutableMap()
            val deductions = mutableListOf<ColorMachineDeductionItem>()
            val unmapped = mutableListOf<com.example.util.ParsedTintRow>()
            val newTintLogs = mutableListOf<ColorTintLog>()
            val newTransactions = mutableListOf<TransactionRecord>()
            val updatedItemsMap = mutableMapOf<String, Item>()
            val autoCreatedIds = mutableSetOf<String>()

            var totalLiters = 0.0
            var totalCans = 0
            var newCount = 0
            var skippedCount = 0

            val now = nowIso()

            for (row in rows) {
                if (processedIds.contains(row.tintRecordId)) {
                    skippedCount++
                    continue
                }

                var targetItem: Item? = null
                val manualId = manualItemMappings[row.tintRecordId]
                if (!manualId.isNullOrBlank()) {
                    targetItem = updatedItemsMap[manualId] ?: allCurrentItems[manualId]
                }
                if (targetItem == null) {
                    val candidate = row.matchedItem ?: com.example.util.ColorMachineParser.findBestMatchingItem(
                        productName = row.productName,
                        baseCode = row.baseCode,
                        canFactor = row.canFactor,
                        items = allCurrentItems.values.toList()
                    )
                    if (candidate != null) {
                        targetItem = updatedItemsMap[candidate.id] ?: allCurrentItems[candidate.id]
                    }
                }

                if (targetItem == null && autoCreateMissing) {
                    val cleanFactor = row.canFactor.ifBlank { "1 LIT" }
                    val newItemId = "paint_" + System.currentTimeMillis().toString(36) + (100..999).random()
                    val newItem = Item(
                        id = newItemId,
                        name = "${row.productName} (${row.baseCode}) $cleanFactor",
                        code = row.baseCode,
                        type = "Paint",
                        brand = "Asian Paints",
                        size = cleanFactor,
                        unit = "can",
                        qty = 0.0,
                        updatedAt = now
                    )
                    allCurrentItems[newItemId] = newItem
                    updatedItemsMap[newItemId] = newItem
                    autoCreatedIds.add(newItemId)
                    targetItem = newItem
                }

                if (targetItem == null) {
                    unmapped.add(row)
                    continue
                }

                val prevQty = targetItem.qty
                val deductQty = row.deductQty
                val newQty = (prevQty - deductQty).coerceAtLeast(0.0)
                val updatedItem = targetItem.copy(
                    qty = newQty,
                    updatedAt = now
                )

                allCurrentItems[updatedItem.id] = updatedItem
                updatedItemsMap[updatedItem.id] = updatedItem

                val txNote = "Color Tint: Base ${row.baseCode} • ${row.canFactor} Pack (${row.totalLiters} Ltr dispensed)"

                val tx = TransactionRecord(
                    clientId = UUID.randomUUID().toString(),
                    itemId = updatedItem.id,
                    itemName = updatedItem.name,
                    action = "out",
                    qty = deductQty,
                    balance = newQty,
                    note = txNote,
                    unit = updatedItem.unit,
                    createdAt = row.tintTimestampIso
                )
                newTransactions.add(tx)

                val tintLog = ColorTintLog(
                    tintRecordId = row.tintRecordId,
                    productName = row.productName,
                    shadeName = row.shadeName,
                    shadeCode = row.shadeCode,
                    baseCode = row.baseCode,
                    canFactor = row.canFactor,
                    liters = row.totalLiters,
                    noOfCans = row.noOfCans,
                    tintDate = row.tintDateRaw,
                    tintTime = row.tintTimeRaw,
                    tintTimestamp = row.tintTimestampIso,
                    matchedItemId = updatedItem.id,
                    matchedItemName = updatedItem.name,
                    qtyDeducted = deductQty,
                    processedAt = now,
                    colorantUsed = row.colorantUsed,
                    colorantQuantity = row.colorantQuantity
                )
                newTintLogs.add(tintLog)

                processedIds.add(row.tintRecordId)
                totalLiters += row.totalLiters
                totalCans += row.noOfCans
                newCount++

                deductions.add(
                    ColorMachineDeductionItem(
                        row = row,
                        item = updatedItem,
                        previousQty = prevQty,
                        newQty = newQty,
                        deductQty = deductQty,
                        unit = updatedItem.unit
                    )
                )
            }

            if (updatedItemsMap.isNotEmpty()) {
                database.itemDao().insertAll(updatedItemsMap.values.toList())
                val autoCreatedList = updatedItemsMap.values.filter { autoCreatedIds.contains(it.id) }
                if (autoCreatedList.isNotEmpty()) {
                    enqueueOp("upsert", itemListAdapter.toJson(autoCreatedList))
                }
                for (item in updatedItemsMap.values) {
                    if (!autoCreatedIds.contains(item.id)) {
                        val patchObj = JSONObject().apply {
                            put("qty", item.qty)
                            put("updated_at", now)
                        }
                        enqueueOp("patch", JSONObject().apply {
                            put("id", item.id)
                            put("patch", patchObj)
                        }.toString())
                    }
                }
            }

            if (newTransactions.isNotEmpty()) {
                database.transactionDao().insertAll(newTransactions)
                enqueueOp("tx", txListAdapter.toJson(newTransactions))
            }

            if (newTintLogs.isNotEmpty()) {
                database.colorTintDao().insertAll(newTintLogs)
                enqueueOp("upsertColorTintLogs", colorTintLogListAdapter.toJson(newTintLogs))
            }

            val prefs = context.getSharedPreferences("tint_machine_prefs", Context.MODE_PRIVATE)
            prefs.edit().putStringSet("processed_tint_ids", processedIds).apply()

            if (newCount > 0) {
                recordAudit(
                    "COLOR_TINT_DEDUCT",
                    "Deducted stock for $newCount tinting logs ($totalCans cans / $totalLiters L)"
                )
            }

            flushQueue()

            Result.success(
                ColorMachineImportResult(
                    totalRows = rows.size,
                    newProcessedCount = newCount,
                    skippedAlreadyProcessedCount = skippedCount,
                    totalLitersDeducted = totalLiters,
                    totalCansDeducted = totalCans,
                    deductions = deductions,
                    unmappedRows = unmapped
                )
            )
        } catch (e: Exception) {
            Log.e(tag, "Error processing color machine import", e)
            Result.failure(e)
        }
    }

    suspend fun processBillScanImport(
        supplierName: String,
        billNumber: String,
        items: List<com.example.util.ParsedBillItem>
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val now = nowIso()
            val allCurrentItems = database.itemDao().getAllItemsList().associateBy { it.id }.toMutableMap()
            val newTransactions = mutableListOf<TransactionRecord>()
            val updatedItems = mutableListOf<Item>()

            for (row in items) {
                val matched = row.matchedItem ?: continue
                val target = allCurrentItems[matched.id] ?: continue

                val newCost = if (row.rate > 0) row.rate else target.cost
                val newQty = if (row.quantity > 0) target.qty + row.quantity else target.qty

                val updatedItem = target.copy(
                    cost = newCost,
                    price = if (row.rate > 0) java.lang.Math.max(target.price, newCost * 1.2) else target.price,
                    qty = newQty,
                    updatedAt = now
                )

                allCurrentItems[updatedItem.id] = updatedItem
                updatedItems.add(updatedItem)

                if (row.quantity > 0.0) {
                    val tx = TransactionRecord(
                        clientId = UUID.randomUUID().toString(),
                        itemId = updatedItem.id,
                        itemName = updatedItem.name,
                        action = "in",
                        qty = row.quantity,
                        balance = newQty,
                        note = "Bill Scan: Supplier $supplierName (Bill #${billNumber.ifBlank { "N/A" }}) - Rate: ₹${row.rate}",
                        unit = updatedItem.unit,
                        createdAt = now
                    )
                    newTransactions.add(tx)
                }
            }

            if (updatedItems.isNotEmpty()) {
                database.itemDao().insertAll(updatedItems)
                notifySearchWidgetChanged()
                enqueueOp("upsert", itemListAdapter.toJson(updatedItems))
            }

            if (newTransactions.isNotEmpty()) {
                database.transactionDao().insertAll(newTransactions)
                enqueueOp("tx", txListAdapter.toJson(newTransactions))
            }
            if (updatedItems.isNotEmpty()) {
                recordAudit(
                    "BILL_SCAN_IMPORT",
                    "Bill scan #${billNumber.ifBlank { "N/A" }} ($supplierName): updated ${updatedItems.size} items"
                )
            }

            flushQueue()
            true
        } catch (e: Exception) {
            Log.e(tag, "Error processing bill scan import", e)
            false
        }
    }
}

data class ColorMachineDeductionItem(
    val row: com.example.util.ParsedTintRow,
    val item: Item,
    val previousQty: Double,
    val newQty: Double,
    val deductQty: Double,
    val unit: String
)

data class ColorMachineImportResult(
    val totalRows: Int,
    val newProcessedCount: Int,
    val skippedAlreadyProcessedCount: Int,
    val totalLitersDeducted: Double,
    val totalCansDeducted: Int,
    val deductions: List<ColorMachineDeductionItem>,
    val unmappedRows: List<com.example.util.ParsedTintRow>
)
