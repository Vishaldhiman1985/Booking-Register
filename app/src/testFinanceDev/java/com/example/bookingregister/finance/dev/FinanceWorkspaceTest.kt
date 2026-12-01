package com.example.bookingregister.finance.dev

import com.bookingregister.reporting.RecordedBill
import com.bookingregister.reporting.RecordedLedger
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FinanceWorkspaceTest {
    private val a = FinanceEntryProperty("hotel-id","property-a","Hotel Pushpa")
    private val b = FinanceEntryProperty("hotel-id","property-b","Hotel Dimpy")

    @Test fun allOperationalStoresAreIndependentAndLegacyFilesStayUntouched() {
        val names = listOf(
            "finance_dev_synthetic_drafts_v1.db",
            "finance_dev_activity_v17.db",
            "finance_dev_payroll_v18.db",
            "finance_dev_fixed_expenses_v16.db",
            "finance_dev_lease_tax_v19.db",
            "finance_dev_v21_tax_evidence.db",
            "finance_dev_purchase_vendors_v1",
            "finance_dev_vendor_expense_categories_v1",
            "finance_dev_purchase_orders_v1",
            "finance_dev_po_workflow_v1",
            "finance_dev_po_invoice_evidence_v1",
            "finance_dev_purchase_simple_closure_v1",
            "finance_dev_monthly_stock_v1",
            "finance_dev_expense_stock_links_v15",
            "finance_dev_stock_department_owners_v1",
            "finance_dev_expense_visibility_v1",
            "finance_dev_salary_auto_v18"
        )
        for (name in names) {
            val first = FinanceWorkspaceNames.name(a,name)
            assertNotEquals(first, FinanceWorkspaceNames.name(b,name))
            assertNotEquals(first, FinanceWorkspaceNames.name(a.copy(hotelId="other-hotel"),name))
            assertNotEquals(first, name)
            assertEquals(name, FinanceWorkspaceNames.name(null,name))
            assertEquals(first, FinanceWorkspaceNames.name(a.copy(name="Renamed"),name))
        }
    }

    @Test fun onlyCatalogDefinitionsAreSharedBetweenProperties() {
        for (name in listOf("finance_dev_custom_purchase_items_v1",
            "finance_dev_purchase_categories_v1","finance_dev_global_catalog_settings_v1",
            "finance_dev_catalog_audit_v1","finance_dev_purchase_unit_preferences_v1")) {
            assertTrue(FinanceWorkspaceNames.isCatalog(name))
            assertEquals(name,FinanceWorkspaceNames.name(a,name))
            assertEquals(name,FinanceWorkspaceNames.name(b,name))
        }
        assertFalse(FinanceWorkspaceNames.isCatalog("finance_dev_monthly_stock_v1"))
        assertFalse(FinanceWorkspaceNames.isCatalog("finance_dev_purchase_vendors_v1"))
    }

    @Test fun propertyIdsCannotCollideByConcatenationOrCreatePaths() {
        val one = FinanceWorkspaceNames.key("ab","c")
        val two = FinanceWorkspaceNames.key("a","bc")
        assertNotEquals(one,two)
        assertTrue(Regex("[0-9a-f]{64}").matches(FinanceWorkspaceNames.key("hotel/../","../../property")))
    }

    @Test fun consolidatedBillsIncludeEachWorkspaceExactlyOnceEvenWithIdenticalSourceIds() {
        val day=LocalDate.of(2026,12,1)
        val month=YearMonth.from(day)
        fun bill(p:FinanceEntryProperty, amount:Long) =
            RecordedBill(FinanceWorkspaceNames.key(p.hotelId,p.id)+":same-source",
                day,month,amount,"FIXED","Kitchen",propertyId=p.id)
        val ledger=RecordedLedger(listOf(bill(a,12000),bill(b,35000)),day,mapOf(a.id to a.name,b.id to b.name))
        fun total(id:String?)=ledger.dashboardRows(day,day,false,id).sumOf { it.paise }
        assertEquals(12000L,total(a.id))
        assertEquals(35000L,total(b.id))
        assertEquals(47000L,total(null))
    }
}
