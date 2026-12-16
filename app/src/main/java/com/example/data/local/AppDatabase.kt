package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.BakiCapture
import com.example.data.model.ColorTintLog
import com.example.data.model.DailyCashflowRecord
import com.example.data.model.Item
import com.example.data.model.LedgerAccount
import com.example.data.model.LedgerEntry
import com.example.data.model.QuotationRecord
import com.example.data.model.GstBillRecord
import com.example.data.model.SyncQueueItem
import com.example.data.model.TransactionRecord

@Database(
    entities = [
        Item::class,
        TransactionRecord::class,
        SyncQueueItem::class,
        QuotationRecord::class,
        LedgerAccount::class,
        LedgerEntry::class,
        DailyCashflowRecord::class,
        ColorTintLog::class,
        GstBillRecord::class,
        AuditLogEntity::class,
        BakiCapture::class
    ],
    version = 10,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun itemDao(): ItemDao
    abstract fun transactionDao(): TransactionDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun quotationDao(): QuotationDao
    abstract fun ledgerDao(): LedgerDao
    abstract fun dailyCashflowDao(): DailyCashflowDao
    abstract fun colorTintDao(): ColorTintDao
    abstract fun gstBillDao(): GstBillDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun bakiCaptureDao(): BakiCaptureDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS quotations (
                        id TEXT PRIMARY KEY NOT NULL,
                        quotation_no TEXT NOT NULL,
                        customer_name TEXT NOT NULL,
                        customer_phone TEXT NOT NULL,
                        customer_address TEXT NOT NULL,
                        date TEXT NOT NULL,
                        valid_until TEXT NOT NULL,
                        items_json TEXT NOT NULL,
                        subtotal REAL NOT NULL,
                        discount REAL NOT NULL,
                        tax_percent REAL NOT NULL,
                        tax_amount REAL NOT NULL,
                        grand_total REAL NOT NULL,
                        status TEXT NOT NULL,
                        notes TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ledger_accounts (
                        id TEXT PRIMARY KEY NOT NULL,
                        name TEXT NOT NULL,
                        phone TEXT NOT NULL,
                        address TEXT NOT NULL,
                        type TEXT NOT NULL,
                        net_balance REAL NOT NULL,
                        credit_limit REAL NOT NULL,
                        notes TEXT NOT NULL,
                        created_at TEXT NOT NULL,
                        updated_at TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ledger_entries (
                        id TEXT PRIMARY KEY NOT NULL,
                        account_id TEXT NOT NULL,
                        type TEXT NOT NULL,
                        amount REAL NOT NULL,
                        balance_after REAL NOT NULL,
                        date TEXT NOT NULL,
                        description TEXT NOT NULL,
                        bill_ref TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS daily_cashflow (
                        id TEXT PRIMARY KEY NOT NULL,
                        type TEXT NOT NULL,
                        amount REAL NOT NULL,
                        title TEXT NOT NULL,
                        category TEXT NOT NULL,
                        payment_mode TEXT NOT NULL,
                        date TEXT NOT NULL,
                        note TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                try {
                    db.execSQL("ALTER TABLE items ADD COLUMN image_url TEXT")
                } catch (e: Exception) {
                    android.util.Log.d("AppDatabase", "Migration 3->4 skipped image_url: ${e.message}")
                }
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS color_tint_logs (
                        tint_record_id TEXT PRIMARY KEY NOT NULL,
                        product_name TEXT NOT NULL,
                        shade_name TEXT NOT NULL,
                        shade_code TEXT NOT NULL,
                        base_code TEXT NOT NULL,
                        can_factor TEXT NOT NULL,
                        liters REAL NOT NULL,
                        no_of_cans INTEGER NOT NULL,
                        tint_date TEXT NOT NULL,
                        tint_time TEXT NOT NULL,
                        tint_timestamp TEXT NOT NULL,
                        matched_item_id TEXT,
                        matched_item_name TEXT,
                        qty_deducted REAL NOT NULL,
                        processed_at TEXT NOT NULL,
                        colorant_used TEXT NOT NULL,
                        colorant_quantity TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS gst_bills (
                        id TEXT PRIMARY KEY NOT NULL,
                        invoice_no TEXT NOT NULL,
                        invoice_date TEXT NOT NULL,
                        customer_name TEXT NOT NULL,
                        customer_phone TEXT NOT NULL,
                        customer_gstin TEXT NOT NULL,
                        customer_address TEXT NOT NULL,
                        store_gstin TEXT NOT NULL,
                        is_inter_state INTEGER NOT NULL,
                        items_json TEXT NOT NULL,
                        taxable_total REAL NOT NULL,
                        total_tax_amount REAL NOT NULL,
                        grand_total REAL NOT NULL,
                        transporter_id TEXT NOT NULL,
                        vehicle_no TEXT NOT NULL,
                        quotation_id TEXT,
                        quotation_no TEXT,
                        pdf_path TEXT,
                        status TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS supplier_purchases (
                        id TEXT PRIMARY KEY NOT NULL,
                        item_id TEXT NOT NULL,
                        item_name TEXT NOT NULL,
                        supplier_name TEXT NOT NULL,
                        supplier_phone TEXT NOT NULL,
                        invoice_no TEXT NOT NULL,
                        purchase_date TEXT NOT NULL,
                        qty REAL NOT NULL,
                        unit TEXT NOT NULL,
                        rate REAL NOT NULL,
                        mrp REAL,
                        discount_pct REAL NOT NULL,
                        tax_pct REAL NOT NULL,
                        total_amount REAL NOT NULL,
                        payment_status TEXT NOT NULL,
                        notes TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                fun addColumnIfMissing(sql: String) {
                    try {
                        db.execSQL(sql)
                    } catch (e: Exception) {
                        android.util.Log.d("AppDatabase", "Migration 6->7 skipped '$sql': ${e.message}")
                    }
                }
                addColumnIfMissing("ALTER TABLE items ADD COLUMN nfc_tag_id TEXT")
                addColumnIfMissing("ALTER TABLE items ADD COLUMN shelf_location TEXT")
                addColumnIfMissing("ALTER TABLE items ADD COLUMN secondary_unit TEXT")
                addColumnIfMissing("ALTER TABLE items ADD COLUMN conversion_factor REAL NOT NULL DEFAULT 1.0")
                addColumnIfMissing("ALTER TABLE items ADD COLUMN secondary_price REAL NOT NULL DEFAULT 0.0")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Version 8 removed the temporary supplier_purchases table entity in favor of unified purchases sync.
                db.execSQL("DROP TABLE IF EXISTS supplier_purchases")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS audit_logs (
                        id TEXT PRIMARY KEY NOT NULL,
                        userEmail TEXT NOT NULL,
                        action TEXT NOT NULL,
                        details TEXT NOT NULL,
                        createdAt TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS baki_captures (
                        id INTEGER PRIMARY KEY NOT NULL,
                        local_entry_id INTEGER,
                        image_url TEXT NOT NULL,
                        cloudinary_public_id TEXT,
                        customer_name TEXT NOT NULL,
                        amount_rupees INTEGER NOT NULL,
                        note TEXT NOT NULL,
                        is_settled INTEGER NOT NULL,
                        created_at TEXT NOT NULL,
                        settled_at TEXT
                    )
                    """.trimIndent()
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "stock_manager.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10
                    )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
