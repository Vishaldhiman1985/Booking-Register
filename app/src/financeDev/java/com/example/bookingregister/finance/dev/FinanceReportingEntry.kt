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
                val rows=db.rawQuery("SELECT id,source,department,bill_date,period,amount_paise FROM finance_bills WHERE active=1 ORDER BY bill_date,id",null).use{c->
                    buildList {
                        while(c.moveToNext()){
                            val id=c.getString(0)
                            val src=c.getString(1)
                            val code=if(src=="MANUAL")manual[id]?.expenseTypeCode else null
                            val match=code?.let{catalog.findType(it)}
                            add(RecordedBill(id,LocalDate.parse(c.getString(3)),YearMonth.parse(c.getString(4)),c.getLong(5),src,c.getString(2),match?.second?.code,match?.second?.name,match?.first?.name))
                        }
                    }
                }
                RecordedLedger(rows,LocalDate.now()) to "Sales, room occupancy and stock used are not connected yet. These are bills, not profit or efficiency figures."
            }
        }catch(_:Exception){
            null to "Finance reporting records could not be read or verified. Existing records have not been changed."
        }
    }
}
