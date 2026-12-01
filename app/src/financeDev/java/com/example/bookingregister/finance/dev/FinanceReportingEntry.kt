package com.example.bookingregister.finance.dev

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.widget.LinearLayout
import com.bookingregister.reporting.RecordedBill
import com.bookingregister.reporting.RecordedLedger
import com.bookingregister.reporting.ReportingScreen
import com.example.bookingregister.finance.integration.FinancePreviewAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/** Read-only Finance reports; the staging owner session can additionally read PMS facts. */
internal object FinanceReportingEntry {
    fun show(activity: AppCompatActivity, drafts:List<FinanceDemoDraftBill>) {
        val draftSnapshot=drafts.toList()
        activity.lifecycleScope.launch {
            val loaded=withContext(Dispatchers.IO) { snapshot(activity,draftSnapshot) }
            if(activity.isFinishing||activity.isDestroyed||!allowed(activity))return@launch
            ReportingScreen(activity,loaded).show()
        }
    }
    fun render(activity:AppCompatActivity, host:LinearLayout, drafts:List<FinanceDemoDraftBill>, onReady:(ReportingScreen)->Unit) {
        host.removeAllViews()
        host.addView(FinanceUi.card(activity).apply {
            addView(FinanceUi.label(activity,"Loading reports…",14f,true))
        })
        val draftSnapshot=drafts.toList()
        activity.lifecycleScope.launch {
            val loaded=withContext(Dispatchers.IO) { snapshot(activity,draftSnapshot) }
            if(activity.isFinishing||activity.isDestroyed||!host.isAttachedToWindow||!allowed(activity))return@launch
            ReportingScreen(activity,loaded).also { it.renderInto(host); onReady(it) }
        }
    }
    private fun allowed(activity:AppCompatActivity) =
        activity.packageName == FinanceDevSafetyGate.EXPECTED_PACKAGE_NAME || FinancePreviewAccess.canUse(activity)

    private suspend fun snapshot(activity:AppCompatActivity,drafts:List<FinanceDemoDraftBill>):ReportingScreen.Snapshot {
        val hotel=FinancePreviewAccess.verifiedHotelId(activity)
        val pms=if(hotel==null)null else try {
            BookingRegisterReportSource.load(activity,hotel)
        } catch(cancelled:CancellationException) { throw cancelled }
          catch(_:Exception) { null }
        val loaded = if (hotel == null) read(activity,drafts) else try {
            val properties=(FinanceStorage.known(activity,hotel) +
                FinanceEntryPropertyDirectory.load(activity,hotel)).distinctByLastId()
            val rows=properties.flatMap { property ->
                val context=FinanceStorage.forProperty(activity,property)
                if (!FinanceStorage.databasePath(context,"finance_dev_activity_v17.db").isFile) emptyList()
                else {
                    val result=read(context,emptyList(),property)
                    requireNotNull(result.first) { result.second }.projectionRows()
                }
            }
            RecordedLedger(rows,LocalDate.now(),properties.associate { it.id to it.name }) to
                "Recorded bills, not verified consumption."
        } catch(cancelled:CancellationException) { throw cancelled }
          catch(_:Exception) { null to "Finance reporting records could not be read or verified." }
        return ReportingScreen.Snapshot(emptyList(),emptyList(),loaded.first?.propertyNames.orEmpty()+pms?.propertyNames.orEmpty(),
            sourceVerified=false,unavailableReason=if(pms==null || loaded.first==null)loaded.second else
                "Booking Register revenue connected · Recorded bills, not verified consumption.",
            recorded=loaded.first,pms=pms,initialProperty=FinanceStorage.property(activity)?.id)
    }
    private fun List<FinanceEntryProperty>.distinctByLastId() = associateBy { it.id }.values.toList()

    private data class SavedClassification(val categoryCode:String?,val category:String?,val typeCode:String?,val type:String?)

    private fun manualClassifications(context:Context, scope:FinanceEntryProperty):Map<String,SavedClassification> {
        val file=FinanceStorage.databasePath(context,FinanceDemoDraftDatabase.DATABASE_NAME)
        if(!file.isFile)return emptyMap()
        return SQLiteDatabase.openDatabase(file.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("""SELECT draftId,expenseCategoryCode,category,expenseTypeCode,expenseTypeLabel,hotelId,propertyId
                FROM finance_demo_draft_bills""",null).use { c ->
                buildMap {
                    while(c.moveToNext()) {
                        require(c.getString(5)==scope.hotelId && c.getString(6)==scope.id) {
                            "Draft property does not match its workspace"
                        }
                        put("manual:"+c.getString(0),SavedClassification(c.getString(1),c.getString(2),c.getString(3),c.getString(4)))
                    }
                }
            }
        }
    }

    /** Fixed bills preserve the original rule identity even after a contract is revised.
     * Read that rule, not its title or today's contract. Never issue bills while reporting.
     */
    private fun fixedClassifications(activity:Context):Map<String,SavedClassification> {
        val file=FinanceStorage.databasePath(activity,"finance_dev_fixed_expenses_v16.db")
        if(!file.isFile)return emptyMap()
        return SQLiteDatabase.openDatabase(file.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use{db->
            db.rawQuery("""SELECT b.id,r.category_code,r.category,r.type_code,r.type
                FROM fixed_bills b JOIN fixed_rules r ON r.id=b.rule_id""",null).use{c->
                buildMap { while(c.moveToNext())put(c.getString(0),SavedClassification(
                    c.getString(1),c.getString(2),c.getString(3),c.getString(4))) }
            }
        }
    }

    private fun read(activity:Context,drafts:List<FinanceDemoDraftBill>,scope:FinanceEntryProperty?=null):Pair<RecordedLedger?,String> {
        val file=FinanceStorage.databasePath(activity,"finance_dev_activity_v17.db")
        if(!file.isFile)return null to "No Finance DEV payable register has been created yet."
        return try {
            // Existing DEV draft list; match stable IDs and the immutable catalog, never a bill title.
            val manual=if(scope==null) drafts.associate { row -> "manual:"+row.draftId to
                SavedClassification(row.expenseCategoryCode,row.category,row.expenseTypeCode,row.expenseTypeLabel) }
            else manualClassifications(activity,scope)
            val attributed=if(scope==null)FinanceExpensePropertyIndex.build(drafts,HotelPurchaseOrderStore(activity).all()) else emptyMap()
            val catalog=FinanceExpenseCatalogLoader.load(activity)
            val categoriesByCode=catalog.categories.associateBy{it.code}
            val fixed=fixedClassifications(activity)
            SQLiteDatabase.openDatabase(file.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use{db->
                // Version 3 has explicit property attribution. Older/unassigned bills remain
                // visible in All Properties only; never infer a property from a vendor or title.
                val hasProperty=db.rawQuery("PRAGMA table_info(finance_bills)",null).use{c->
                    var found=false
                    while(c.moveToNext())if(c.getString(1)=="property_id")found=true
                    found
                }
                val hasProperties=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='finance_properties'",null).use{it.moveToFirst()}
                val hasSources=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='finance_source_entries'",null).use{it.moveToFirst()}
                val properties=if(hasProperties)db.rawQuery("SELECT id,name FROM finance_properties ORDER BY name",null).use{c->
                    buildMap<String,String>{while(c.moveToNext())put(c.getString(0),c.getString(1))}
                }else emptyMap()
                val propertyColumn=if(hasProperty)"b.property_id" else "NULL"
                val typeColumn=if(hasSources)"(SELECT s.type_code FROM finance_source_entries s WHERE s.bill_id=b.id AND s.voided=0)" else "NULL"
                val rows=db.rawQuery("SELECT b.id,b.source,b.department,b.bill_date,b.period,b.amount_paise,$propertyColumn,$typeColumn FROM finance_bills b WHERE b.active=1 ORDER BY b.bill_date,b.id",null).use{c->
                    buildList {
                        while(c.moveToNext()){
                            val id=c.getString(0)
                            val src=c.getString(1)
                            val saved=when(src){
                                "MANUAL"->manual[id]
                                "FIXED"->fixed[id]
                                "PAYROLL"->SavedClassification("HC01",null,
                                    if(id.startsWith("payroll-company-exit:"))"HE0107" else "HE0101",null)
                                else->null
                            }
                            // An explicitly linked source type is authoritative. Recovery from the
                            // original bill/rule is by stable identity, never by vendor or PO title.
                            val linkedCode=if(c.isNull(7))null else c.getString(7).takeIf{it.isNotBlank()}
                            val code=linkedCode?:saved?.typeCode
                            val match=code?.let{catalog.findType(it)}
                            val useSaved=linkedCode==null||linkedCode==saved?.typeCode
                            val category=match?.first?.name?:if(useSaved)
                                saved?.categoryCode?.let{categoriesByCode[it]?.name}?:saved?.category?.takeIf{it.isNotBlank()}
                                else null
                            val type=match?.second?.name?:if(useSaved)saved?.type?.takeIf{it.isNotBlank()} else null
                            val storedProperty=if(c.isNull(6))attributed[id] else c.getString(6)
                            if(scope!=null) require(storedProperty==null || storedProperty==scope.id) {
                                "Bill property does not match its workspace"
                            }
                            val reportId=if(scope==null) id else FinanceWorkspaceNames.key(scope.hotelId,scope.id)+":"+id
                            add(RecordedBill(reportId,LocalDate.parse(c.getString(3)),YearMonth.parse(c.getString(4)),c.getLong(5),
                                src,c.getString(2),match?.second?.code?:code,type,category,scope?.id ?: storedProperty))
                        }
                    }
                }
                RecordedLedger(rows,LocalDate.now(),properties) to "Sales, room occupancy and stock used are not connected yet. These are bills, not profit or efficiency figures."
            }
        }catch(_:Exception){
            null to "Finance reporting records could not be read or verified. Existing records have not been changed."
        }
    }
}

