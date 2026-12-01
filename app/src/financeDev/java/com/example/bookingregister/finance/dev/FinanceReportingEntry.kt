package com.example.bookingregister.finance.dev

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import android.database.sqlite.SQLiteDatabase
import android.widget.LinearLayout
import com.bookingregister.reporting.RecordedBill
import com.bookingregister.reporting.RecordedLedger
import com.bookingregister.reporting.ReportingScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/** Offline Finance DEV only. No ledger synchronization, migrations, posting or PMS access. */
internal object FinanceReportingEntry {
    fun show(activity: AppCompatActivity, drafts:List<FinanceDemoDraftBill>) {
        val draftSnapshot=drafts.toList()
        activity.lifecycleScope.launch {
            val loaded=withContext(Dispatchers.IO) { read(activity,draftSnapshot) }
            if(activity.isFinishing||activity.isDestroyed)return@launch
            ReportingScreen(activity,ReportingScreen.Snapshot(
                days=emptyList(),expenses=emptyList(),propertyNames=emptyMap(),
                sourceVerified=false,unavailableReason=loaded.second,recorded=loaded.first
            )).show()
        }
    }
    fun render(activity:AppCompatActivity, host:LinearLayout, drafts:List<FinanceDemoDraftBill>, onReady:(ReportingScreen)->Unit) {
        host.removeAllViews()
        host.addView(FinanceUi.card(activity).apply {
            addView(FinanceUi.label(activity,"Loading reports…",14f,true))
        })
        val draftSnapshot=drafts.toList()
        activity.lifecycleScope.launch {
            val loaded=withContext(Dispatchers.IO) { read(activity,draftSnapshot) }
            if(activity.isFinishing||activity.isDestroyed||!host.isAttachedToWindow)return@launch
            ReportingScreen(activity,ReportingScreen.Snapshot(
                days=emptyList(),expenses=emptyList(),propertyNames=emptyMap(),
                sourceVerified=false,unavailableReason=loaded.second,recorded=loaded.first
            )).also { it.renderInto(host); onReady(it) }
        }
    }
    private fun read(activity:AppCompatActivity,drafts:List<FinanceDemoDraftBill>):Pair<RecordedLedger?,String> {
        val file=activity.getDatabasePath("finance_dev_activity_v17.db")
        if(!file.isFile)return null to "No Finance DEV payable register has been created yet."
        return try {
            // Existing DEV draft list; match stable IDs and the immutable catalog, never a bill title.
            val manual=drafts.filter{it.propertyId==FinanceDemoDraftPolicy.PROPERTY}.associateBy{"manual:"+it.draftId}
            val catalog=FinanceExpenseCatalogLoader.load(activity)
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
                            val code=if(!c.isNull(7))c.getString(7) else if(src=="MANUAL")manual[id]?.expenseTypeCode else null
                            val match=code?.let{catalog.findType(it)}
                            add(RecordedBill(id,LocalDate.parse(c.getString(3)),YearMonth.parse(c.getString(4)),c.getLong(5),src,c.getString(2),match?.second?.code,match?.second?.name,match?.first?.name,if(c.isNull(6))null else c.getString(6)))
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

