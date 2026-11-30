package com.example.bookingregister.finance.dev

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** In-memory fixtures only; never open the actual Finance DEV database files. */
@RunWith(AndroidJUnit4::class)
class FinanceDatabaseCompatibilityTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun database() = SQLiteDatabase.create(null).apply { setForeignKeyConstraintsEnabled(true) }
    private fun count(db: SQLiteDatabase, query: String): Int =
        db.rawQuery(query, null).use { it.moveToFirst(); it.getInt(0) }
    private fun integrity(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA integrity_check", null).use { assertTrue(it.moveToFirst()); assertEquals("ok", it.getString(0)) }
        db.rawQuery("PRAGMA foreign_key_check", null).use { assertFalse(it.moveToFirst()) }
    }

    @Test fun fixedV1UpgradePreservesRulesBillsAndPayments() {
        database().use { db ->
            createFixedV1(db)
            db.execSQL("INSERT INTO fixed_rules VALUES ('r','HC01','Housekeeping','t','Laundry','v','Vendor','Housekeeping',1,'2026-01',NULL,1,0)")
            db.execSQL("INSERT INTO fixed_revisions VALUES ('rev','r','2026-01',10000,'Initial',0)")
            db.execSQL("INSERT INTO fixed_bills VALUES ('b','r','2026-01','2026-01-01',10000,0)")
            db.execSQL("INSERT INTO fixed_payments VALUES ('p','b','2026-01-01',2500,'Cash','',0)")
            FinanceFixedExpenseStore(context).use { it.onUpgrade(db,1,2) }
            assertEquals(1, count(db,"SELECT COUNT(*) FROM fixed_rules WHERE id='r' AND property_id IS NULL"))
            assertEquals(10000, count(db,"SELECT amount_paise FROM fixed_bills WHERE id='b'"))
            assertEquals(2500, count(db,"SELECT amount_paise FROM fixed_payments WHERE id='p'"))
            assertFalse(FinanceDatabaseCompatibility.protectedFixedRule(db,"r"))
            assertFalse(FinanceDatabaseCompatibility.protectedFixedBill(db,"b"))
            db.execSQL("UPDATE fixed_rules SET property_id='hotel' WHERE id='r'")
            assertTrue(FinanceDatabaseCompatibility.protectedFixedRule(db,"r"))
            assertTrue(FinanceDatabaseCompatibility.protectedFixedBill(db,"b"))
            integrity(db)
        }
    }

    @Test fun activityV1AndV2UpgradePreserveLedgerAndSupportNewSourceSchema() {
        for (old in 1..2) {
            database().use { db ->
                createActivityV2(db,old)
                insertLegacyLedger(db)
                if (old == 2) db.execSQL("INSERT INTO finance_payment_reversals VALUES ('p','mistake','2026-01-02',0)")
                FinanceActivityStore(context).use { it.onUpgrade(db,old,3) }
                assertEquals(10000,count(db,"SELECT amount_paise FROM finance_bills WHERE id='b' AND property_id IS NULL"))
                assertEquals(3000,count(db,"SELECT amount_paise FROM finance_payments WHERE id='p' AND property_id IS NULL"))
                assertEquals(3000,count(db,"SELECT amount_paise FROM finance_allocations WHERE id='allocation'"))
                assertEquals(if (old==2) 1 else 0,count(db,"SELECT COUNT(*) FROM finance_payment_reversals"))
                assertFalse(FinanceDatabaseCompatibility.protectedBill(db,"b"))
                assertFalse(FinanceDatabaseCompatibility.protectedPayment(db,"p"))
                insertNewSource(db)
                assertTrue(FinanceDatabaseCompatibility.protectedBill(db,"b"))
                assertTrue(FinanceDatabaseCompatibility.protectedPayment(db,"p"))
                assertTrue(FinanceDatabaseCompatibility.protectedPayee(db,"v"))
                db.execSQL("UPDATE finance_source_entries SET voided=1 WHERE id='source'")
                assertTrue(FinanceDatabaseCompatibility.protectedBill(db,"b"))
                assertEquals(1,count(db,"SELECT COUNT(*) FROM finance_source_items WHERE entry_id='source'"))
                integrity(db)
            }
        }
    }

    @Test fun freshSchemasMatchVersionsAndPropertyLinkedRecordsAreProtected() {
        database().use { db ->
            FinanceActivityStore(context).use { it.onCreate(db) }
            insertLegacyLedger(db)
            assertFalse(FinanceDatabaseCompatibility.protectedPayee(db,"v"))
            db.execSQL("UPDATE finance_payments SET property_id='hotel' WHERE id='p'")
            assertTrue(FinanceDatabaseCompatibility.protectedPayment(db,"p"))
            assertTrue(FinanceDatabaseCompatibility.protectedBill(db,"b"))
            assertTrue(FinanceDatabaseCompatibility.protectedPayee(db,"v"))
            integrity(db)
        }
        database().use { db ->
            FinanceFixedExpenseStore(context).use { it.onCreate(db) }
            assertEquals(0,count(db,"SELECT COUNT(*) FROM fixed_rules WHERE property_id IS NOT NULL"))
            integrity(db)
        }
        assertEquals(2,FinanceDatabaseCompatibility.FIXED_VERSION)
        assertEquals(3,FinanceDatabaseCompatibility.ACTIVITY_VERSION)
    }

    private fun insertLegacyLedger(db: SQLiteDatabase) {
        db.execSQL("INSERT INTO finance_bills (id,source,title,vendor_id,vendor,department,bill_date,due_date,period,amount_paise,updated_at) VALUES ('b','MANUAL','Laundry','v','Vendor','Housekeeping','2026-01-01','2026-01-01','2026-01',10000,0)")
        db.execSQL("INSERT INTO finance_payments (id,vendor_id,vendor,payment_date,amount_paise,method,reference,kind,created_at) VALUES ('p','v','Vendor','2026-01-01',3000,'Cash','','PAYMENT',0)")
        db.execSQL("INSERT INTO finance_allocations VALUES ('allocation','p','b',3000,'2026-01-01',0)")
    }

    private fun insertNewSource(db: SQLiteDatabase) {
        db.execSQL("INSERT INTO finance_properties VALUES ('hotel','Hotel')")
        db.execSQL("INSERT INTO finance_market_lists VALUES ('market','hotel','List','2026-01-01',NULL)")
        db.execSQL("INSERT INTO finance_market_items VALUES ('market','soap','Soap','piece',2)")
        db.execSQL("""INSERT INTO finance_source_entries
            (id,bill_id,invoice_id,property_id,tenant_id,hotel_id,command_id,fingerprint,origin,
            supplier_id,supplier_name,invoice_kind,gross_paise,purchase_on,description,capital_review,created_at,market_list_id)
            VALUES ('source','b','invoice','hotel','tenant','hotel','command','fingerprint','PURCHASE',
            'v','Vendor','PURCHASE',10000,'2026-01-01','Soap',0,0,'market')""")
        db.execSQL("INSERT INTO finance_source_items VALUES ('source','soap','Soap','piece',2,10000)")
    }

    private fun createFixedV1(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE fixed_rules (
            id TEXT PRIMARY KEY, category_code TEXT NOT NULL, category TEXT NOT NULL,
            type_code TEXT NOT NULL, type TEXT NOT NULL, vendor_id TEXT NOT NULL, vendor TEXT NOT NULL,
            department TEXT NOT NULL, due_day INTEGER NOT NULL, start_month TEXT NOT NULL,
            end_month TEXT, active INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE fixed_revisions (
            id TEXT PRIMARY KEY, rule_id TEXT NOT NULL REFERENCES fixed_rules(id),
            effective_month TEXT NOT NULL, amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            reason TEXT NOT NULL, created_at INTEGER NOT NULL,
            UNIQUE(rule_id, effective_month)
        )""")
        db.execSQL("""CREATE TABLE fixed_bills (
            id TEXT PRIMARY KEY, rule_id TEXT NOT NULL REFERENCES fixed_rules(id),
            month TEXT NOT NULL, due_date TEXT NOT NULL, amount_paise INTEGER NOT NULL,
            created_at INTEGER NOT NULL, UNIQUE(rule_id,month)
        )""")
        db.execSQL("""CREATE TABLE fixed_payments (
            id TEXT PRIMARY KEY, bill_id TEXT NOT NULL REFERENCES fixed_bills(id),
            paid_on TEXT NOT NULL, amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            method TEXT NOT NULL, reference TEXT NOT NULL, created_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE fixed_events (
            id TEXT PRIMARY KEY, reference_id TEXT NOT NULL, action TEXT NOT NULL,
            detail TEXT NOT NULL, created_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE INDEX fixed_bill_month_idx ON fixed_bills(month, due_date)""")
        db.execSQL("""CREATE INDEX fixed_payment_bill_idx ON fixed_payments(bill_id)""")
    }

    private fun createActivityV2(db: SQLiteDatabase, version: Int) {
        db.execSQL("""CREATE TABLE finance_bills(
            id TEXT PRIMARY KEY, source TEXT NOT NULL, title TEXT NOT NULL,
            vendor_id TEXT NOT NULL, vendor TEXT NOT NULL, department TEXT NOT NULL,
            bill_date TEXT NOT NULL, due_date TEXT NOT NULL, period TEXT NOT NULL,
            amount_paise INTEGER NOT NULL CHECK(amount_paise>0),
            opening_paid INTEGER NOT NULL DEFAULT 0 CHECK(opening_paid>=0),
            stock_pending INTEGER NOT NULL DEFAULT 0,
            active INTEGER NOT NULL DEFAULT 1,
            updated_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE finance_payments(
            id TEXT PRIMARY KEY, source_id TEXT UNIQUE, vendor_id TEXT NOT NULL,
            vendor TEXT NOT NULL, payment_date TEXT NOT NULL,
            amount_paise INTEGER NOT NULL CHECK(amount_paise>0),
            method TEXT NOT NULL, reference TEXT NOT NULL, kind TEXT NOT NULL,
            created_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE finance_allocations(
            id TEXT PRIMARY KEY, payment_id TEXT NOT NULL REFERENCES finance_payments(id),
            bill_id TEXT NOT NULL REFERENCES finance_bills(id),
            amount_paise INTEGER NOT NULL CHECK(amount_paise>0), applied_on TEXT NOT NULL,
            created_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE finance_revenue(
            source_id TEXT PRIMARY KEY, property_id TEXT NOT NULL, revenue_date TEXT NOT NULL,
            department TEXT NOT NULL, amount_paise INTEGER NOT NULL,
            reference TEXT NOT NULL, received_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE finance_activity_audit(
            id TEXT PRIMARY KEY, record_id TEXT NOT NULL, action TEXT NOT NULL,
            detail TEXT NOT NULL, created_at INTEGER NOT NULL
        )""")
        if (version == 2) db.execSQL("""CREATE TABLE finance_payment_reversals(
            payment_id TEXT PRIMARY KEY REFERENCES finance_payments(id),
            reason TEXT NOT NULL, reversed_on TEXT NOT NULL, created_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE INDEX finance_bills_vendor_idx ON finance_bills(vendor_id,due_date)""")
        db.execSQL("""CREATE INDEX finance_allocations_bill_idx ON finance_allocations(bill_id)""")
        db.execSQL("""CREATE INDEX finance_payments_vendor_idx ON finance_payments(vendor_id,payment_date)""")
    }
}
