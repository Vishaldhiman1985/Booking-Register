package com.example.bookingregister.finance.dev

import android.database.sqlite.SQLiteDatabase

/**
 * Additive compatibility with the Finance DEV databases already deployed on devices.
 * Never drop tables, rewrite old rows, reset user_version or implement a downgrade.
 * Property-aware/source-linked records remain readable but cannot be changed by
 * legacy property-agnostic payment and recurring-expense workflows.
 */
internal object FinanceDatabaseCompatibility {
    const val FIXED_VERSION = 2
    const val ACTIVITY_VERSION = 3
    const val READ_ONLY_REASON =
        "This record belongs to a property-linked or newer invoice workflow. Use the matching Finance version to change it. Your records are safe."

    fun addFixedV2(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE fixed_rules ADD COLUMN property_id TEXT")
    }

    fun addActivityV3(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE finance_bills ADD COLUMN property_id TEXT")
        db.execSQL("ALTER TABLE finance_payments ADD COLUMN property_id TEXT")
        db.execSQL("""CREATE TABLE finance_properties (
            id TEXT PRIMARY KEY, name TEXT NOT NULL COLLATE NOCASE UNIQUE
        )""")
        db.execSQL("""CREATE TABLE finance_market_lists (
            id TEXT PRIMARY KEY, property_id TEXT NOT NULL REFERENCES finance_properties(id),
            name TEXT NOT NULL, created_on TEXT NOT NULL, closed_on TEXT
        )""")
        db.execSQL("""CREATE TABLE finance_market_items (
            list_id TEXT NOT NULL REFERENCES finance_market_lists(id), item_id TEXT NOT NULL,
            item_name TEXT NOT NULL, unit TEXT NOT NULL, quantity REAL NOT NULL CHECK(quantity>0),
            PRIMARY KEY(list_id,item_id)
        )""")
        db.execSQL("""CREATE TABLE finance_source_entries (
            id TEXT PRIMARY KEY, bill_id TEXT NOT NULL REFERENCES finance_bills(id),
            invoice_id TEXT NOT NULL UNIQUE, property_id TEXT NOT NULL REFERENCES finance_properties(id),
            tenant_id TEXT NOT NULL, hotel_id TEXT NOT NULL, command_id TEXT NOT NULL, fingerprint TEXT NOT NULL,
            origin TEXT NOT NULL, supplier_id TEXT NOT NULL, supplier_name TEXT NOT NULL, supplier_detail TEXT,
            invoice_number TEXT, normalized_number TEXT, invoice_date TEXT, document_year INTEGER,
            invoice_kind TEXT NOT NULL, gross_paise INTEGER NOT NULL CHECK(gross_paise>0),
            gst_registered INTEGER, gstin TEXT, taxable_paise INTEGER, cgst_paise INTEGER,
            sgst_paise INTEGER, igst_paise INTEGER, cess_paise INTEGER,
            purchase_on TEXT NOT NULL, received_on TEXT, market_list_id TEXT REFERENCES finance_market_lists(id),
            type_code TEXT, description TEXT NOT NULL, service_month TEXT, additional_bill_reason TEXT,
            capital_review INTEGER NOT NULL, voided INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL,
            UNIQUE(tenant_id,hotel_id,property_id,command_id)
        )""")
        db.execSQL("""CREATE TABLE finance_source_items (
            entry_id TEXT NOT NULL REFERENCES finance_source_entries(id), item_id TEXT NOT NULL,
            item_name TEXT NOT NULL, unit TEXT NOT NULL, quantity REAL NOT NULL CHECK(quantity>0),
            gross_paise INTEGER, PRIMARY KEY(entry_id,item_id)
        )""")
        db.execSQL("""CREATE UNIQUE INDEX finance_source_active_bill_idx ON finance_source_entries(bill_id)
            WHERE voided=0""")
        db.execSQL("""CREATE UNIQUE INDEX finance_source_invoice_identity_idx
            ON finance_source_entries(tenant_id,supplier_id,document_year,normalized_number) WHERE voided=0""")
        db.execSQL("CREATE INDEX finance_source_market_idx ON finance_source_entries(market_list_id)")
        db.execSQL("CREATE INDEX finance_source_receipt_idx ON finance_source_entries(property_id,received_on)")
    }

    // All source records, including voided ones, retain their original bill identity.
    // Property-linked allocations must also be preserved even if an old bill has no property.
    private const val PROTECTED_BILL = """(b.property_id IS NOT NULL OR EXISTS(
        SELECT 1 FROM finance_source_entries s WHERE s.bill_id=b.id) OR EXISTS(
        SELECT 1 FROM finance_allocations a JOIN finance_payments linked ON linked.id=a.payment_id
        WHERE a.bill_id=b.id AND linked.property_id IS NOT NULL))"""
    private const val PROTECTED_PAYMENT = """(p.property_id IS NOT NULL OR EXISTS(
        SELECT 1 FROM finance_allocations a JOIN finance_bills b ON b.id=a.bill_id
        WHERE a.payment_id=p.id AND ${PROTECTED_BILL}))"""

    private fun exists(db: SQLiteDatabase, sql: String, id: String): Boolean =
        db.rawQuery(sql, arrayOf(id)).use { it.moveToFirst() }

    fun protectedBill(db: SQLiteDatabase, id: String): Boolean =
        exists(db, "SELECT 1 FROM finance_bills b WHERE b.id=? AND $PROTECTED_BILL", id)

    fun protectedPayment(db: SQLiteDatabase, id: String): Boolean =
        exists(db, "SELECT 1 FROM finance_payments p WHERE p.id=? AND $PROTECTED_PAYMENT", id)

    fun protectedPayee(db: SQLiteDatabase, id: String): Boolean =
        exists(db, "SELECT 1 FROM finance_bills b WHERE b.vendor_id=? AND $PROTECTED_BILL", id) ||
        exists(db, "SELECT 1 FROM finance_payments p WHERE p.vendor_id=? AND $PROTECTED_PAYMENT", id)

    fun protectedFixedRule(db: SQLiteDatabase, id: String): Boolean =
        exists(db, "SELECT 1 FROM fixed_rules WHERE id=? AND property_id IS NOT NULL", id)

    fun protectedFixedBill(db: SQLiteDatabase, id: String): Boolean =
        exists(db, """SELECT 1 FROM fixed_bills b JOIN fixed_rules r ON r.id=b.rule_id
            WHERE b.id=? AND r.property_id IS NOT NULL""", id)
}
