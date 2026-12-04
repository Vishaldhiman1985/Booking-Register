package com.example.bookingregister.finance.pms

import android.app.Dialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceUi

/** Original Finance Settings menu, with routes supplied by the native Finance workspace. */
internal class PmsFinanceSettings(private val activity: AppCompatActivity) {
    data class Option(val title: String, val description: String, val open: () -> Unit)

    fun show(masterData: List<Option>, configuration: List<Option>): Dialog {
        val dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
        val root = column().apply { setBackgroundColor(Color.rgb(247, 249, 252)) }
        val heading = row().apply {
            setPadding(dp(15), dp(17), dp(15), dp(13))
            setBackgroundColor(Color.WHITE)
            addView(FinanceUi.label(activity, "‹", 28f, true, FinanceUi.green).apply {
                gravity = Gravity.CENTER
                contentDescription = "Back"
                isFocusable = true
                setOnClickListener { dialog.dismiss() }
            }, LinearLayout.LayoutParams(dp(47), dp(44)))
            addView(column().apply {
                addView(FinanceUi.label(activity, "Finance Settings", 21f, true))
                addView(FinanceUi.label(activity, "Masters & configuration", 12f, color = FinanceUi.muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(heading)
        val body = column().apply { setPadding(dp(15), dp(18), dp(15), dp(30)) }
        fun addSection(title: String, options: List<Option>) {
            body.addView(FinanceUi.label(activity, title, 12f, true, FinanceUi.muted))
            for (option in options) {
                body.addView(optionView(option) { dialog.dismiss(); option.open() },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }
        }
        addSection("MASTER DATA", masterData)
        body.addView(View(activity), LinearLayout.LayoutParams(1, dp(20)))
        addSection("CONFIGURATION", configuration)
        body.addView(FinanceUi.label(activity, "All other screens select existing masters. Bills, payments and vendor ledgers retain their current records and IDs.",
            12f, color = FinanceUi.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(17) })
        root.addView(ScrollView(activity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(root)
        dialog.show()
        dialog.window?.setLayout(-1, -1)
        return dialog
    }

    private fun optionView(option: Option, open: () -> Unit) = row().apply {
        setPadding(dp(15), dp(14), dp(15), dp(14))
        background = FinanceUi.shape(activity, stroke = 0xFFE2E8EF.toInt(), radius = 14)
        addView(column().apply {
            addView(FinanceUi.label(activity, option.title, 16f, true))
            addView(FinanceUi.label(activity, option.description, 12f, color = FinanceUi.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(FinanceUi.label(activity, "›", 28f, color = FinanceUi.green))
        isFocusable = true
        contentDescription = "Open ${option.title}"
        setOnClickListener { open() }
    }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun dp(value: Int) = (activity.resources.displayMetrics.density * value + .5f).toInt()
}
