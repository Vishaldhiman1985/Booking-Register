package com.example.bookingregister.ui.navigation

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import com.example.bookingregister.R
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.navigation.NavigationBarView

/**
 * First native PMS navigation checkpoint. Existing booking content stays mounted
 * and its original repository, observers, listeners and calculations remain untouched.
 * No Finance engine, database, permission, or cloud changes in this phase.
 */
internal class PmsFooterNavigation(
    private val activity: AppCompatActivity,
    private val root: LinearLayout,
    private val content: FrameLayout,
    private val openRevenue: () -> Unit,
    private val openOccupancy: () -> Unit,
    private val openBalance: () -> Unit,
    private val openMore: () -> Unit
) {
    companion object {
        private const val STAGING_PACKAGE = "com.bookingregister.app.staging"
        internal fun isEnabled(packageName: String) = packageName == STAGING_PACKAGE

        fun installIfEnabled(
            activity: AppCompatActivity,
            openRevenue: () -> Unit,
            openOccupancy: () -> Unit,
            openBalance: () -> Unit,
            openMore: () -> Unit
        ) {
            if (!isEnabled(activity.packageName)) return
            PmsFooterNavigation(
                activity,
                activity.findViewById(R.id.pmsNavigationRoot),
                activity.findViewById(R.id.pmsContentFrame),
                openRevenue, openOccupancy, openBalance, openMore
            ).install()
        }
    }

    private val ink = Color.parseColor("#202B39")
    private val muted = Color.parseColor("#596574")
    private val surface = Color.parseColor("#F7F8FA")
    private var installed = false
    private val bookingChildren = content.children.toList()
    private val originalAccessibility = bookingChildren.associateWith { it.importantForAccessibility }
    private val overlay = FrameLayout(activity).apply {
        setBackgroundColor(surface)
        visibility = View.GONE
        isClickable = true
        // Draw above the existing content/loading overlay without removing or resizing it.
        elevation = dp(2).toFloat()
    }
    internal val footer = BottomNavigationView(activity).apply {
        val tint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.parseColor("#BA3841"), muted)
        )
        setBackgroundColor(Color.WHITE)
        itemIconTintList = tint
        itemTextColor = tint
        itemActiveIndicatorColor = ColorStateList.valueOf(Color.parseColor("#FDE7E8"))
        labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
        isItemHorizontalTranslationEnabled = false
        elevation = dp(4).toFloat()
        inflateMenu(R.menu.pms_footer)
    }
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            footer.selectedItemId = R.id.pms_nav_bookings
        }
    }

    fun install() {
        check(!installed)
        installed = true
        content.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(footer, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        activity.onBackPressedDispatcher.addCallback(activity, back)
        footer.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.pms_nav_bookings -> { showBookings(); true }
                R.id.pms_nav_finance -> { showPage(financePage()); true }
                R.id.pms_nav_reports -> { showPage(reportsPage()); true }
                // More launches the existing menu. Do not replace or change the current tab.
                R.id.pms_nav_more -> { openMore(); false }
                else -> false
            }
        }
        showBookings()
    }

    private fun showBookings() {
        overlay.visibility = View.GONE
        overlay.removeAllViews()
        bookingChildren.forEach { it.importantForAccessibility = originalAccessibility.getValue(it) }
        back.isEnabled = false
    }

    private fun showPage(page: View) {
        bookingChildren.forEach { it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        overlay.removeAllViews()
        overlay.addView(page, FrameLayout.LayoutParams(-1, -1))
        overlay.visibility = View.VISIBLE
        back.isEnabled = true
    }

    private fun financePage(): View {
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        page.addView(TextView(activity).apply {
            text = "Finance"
            textSize = 25f
            setTextColor(ink)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        page.addView(TextView(activity).apply {
            text = "Coming in the next development phase"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(0, dp(10), 0, 0)
        })
        return page
    }

    private fun reportsPage(): View = ScrollView(activity).apply {
        isFillViewport = true
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            addView(TextView(activity).apply {
                text = "Reports"
                textSize = 25f
                setTextColor(ink)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, dp(18))
            })
            addView(reportButton("Revenue", "#ECF7F0", "#1F2A22", openRevenue))
            addView(reportButton("Occupancy", "#FFF6DF", "#2E2A17", openOccupancy))
            addView(reportButton("Balance", "#FFF0EF", "#371F1F", openBalance))
        }, FrameLayout.LayoutParams(-1, -2))
    }

    private fun reportButton(title: String, fill: String, foreground: String, action: () -> Unit) =
        MaterialButton(activity).apply {
            text = title
            textSize = 16f
            isAllCaps = false
            minHeight = dp(64)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(20), 0, dp(20), 0)
            setTextColor(Color.parseColor(foreground))
            backgroundTintList = ColorStateList.valueOf(Color.parseColor(fill))
            cornerRadius = dp(12)
            strokeColor = ColorStateList.valueOf(Color.parseColor("#E3E6EA"))
            strokeWidth = dp(1)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            setOnClickListener { action() }
        }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + 0.5f).toInt()
}
