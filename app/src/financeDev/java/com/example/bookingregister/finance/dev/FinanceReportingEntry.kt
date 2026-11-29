package com.example.bookingregister.finance.dev

import androidx.appcompat.app.AppCompatActivity
import android.database.sqlite.SQLiteDatabase
import com.bookingregister.reporting.ReportingScreen

/**
 * Finance DEV only. Reporting never calls the payable engine's synchronize(),
 * issueThrough(), importRevenue(), or other mutation methods. Opening an existing
 * database with OPEN_READONLY cannot create it or apply SQLiteOpenHelper migrations.
 */
internal object FinanceReportingEntry {
    fun show(activity: AppCompatActivity) {
        val message = readinessMessage(activity)
        ReportingScreen(
            activity,
            ReportingScreen.Snapshot(
                days = emptyList(),
                expenses = emptyList(),
                propertyNames = emptyMap(),
                sourceVerified = false,
                unavailableReason = message
            )
        ).show()
    }

    private fun readinessMessage(activity: AppCompatActivity): String {
        val file = activity.getDatabasePath("finance_dev_activity_v17.db")
        if (!file.isFile) return "Finance records are not yet available. No financial figures can be shown."
        return try {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                // Counts only; no PII, no assumptions about property or source completeness.
                fun count(query: String): Long = db.rawQuery(query, null).use { cursor ->
                    check(cursor.moveToFirst())
                    cursor.getLong(0)
                }
                val bills = count("SELECT COUNT(*) FROM finance_bills WHERE active=1")
                val revenue = count("SELECT COUNT(*) FROM finance_revenue")
                when {
                    bills == 0L -> "No recorded Finance bills available. Reports require verified expense and sales data."
                    revenue == 0L -> "No imported sales records available. Reports cannot calculate profit or sales efficiency."
                    else -> "Finance bills and imported sales are available, but property attribution, expense completeness and occupied room nights are not verified. Profit and efficiency cannot yet be reported reliably."
                }
            }
        } catch (_: Exception) {
            "Finance reporting data could not be read or verified. Existing records have not been changed."
        }
    }
}
