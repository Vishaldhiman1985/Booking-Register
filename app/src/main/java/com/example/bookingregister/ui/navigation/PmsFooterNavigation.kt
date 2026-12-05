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
import androidx.core.view.WindowCompat
import com.example.bookingregister.R
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.navigation.NavigationBarView

/**
 * Native PMS navigation. Existing booking content stays mounted
 * and its original repository, observers, listeners and calculations remain untouched.
 */
internal class PmsFooterNavigation(
    private val activity: AppCompatActivity,
    private val root: LinearLayout,
    private val content: FrameLayout,
    private val openRevenue: () -> Unit,
    private val openOccupancy: () -> Unit,
    private val openBalance: () -> Unit,
    private val openMore: () -> Unit,
    private val openFinance: () -> View,
    private val openBusinessHealth: () -> View
) {
    companion object {
        private const val STAGING_PACKAGE = "com.bookingregister.app.staging"
        internal fun isEnabled(packageName: String) = packageName == STAGING_PACKAGE

        fun installIfEnabled(
            activity: AppCompatActivity,
            openRevenue: () -> Unit,
            openOccupancy: () -> Unit,
            openBalance: () -> Unit,
            openMore: () -> Unit,
            openFinance: () -> View,
            openBusinessHealth: () -> View
        ) {
            if (!isEnabled(activity.packageName)) return
            PmsFooterNavigation(
                activity,
                activity.findViewById(R.id.pmsNavigationRoot),
                activity.findViewById(R.id.pmsContentFrame),
                openRevenue, openOccupancy, openBalance, openMore, openFinance, openBusinessHealth
            ).install()
        }
    }

    private val ink = Color.parseColor("#202B39")
    private val muted = Color.parseColor("#596574")
    private val surface = Color.parseColor("#F7F8FA")
    private var installed = false
    private val bookingChildren = content.children.toList()
    private val bookingHeader = root.children.takeWhile { it !== content }.toList()
    private var bookingHeaderVisibility: List<Int>? = null
    private var bookingBarAppearance: Pair<Boolean, Boolean>? = null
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
                R.id.pms_nav_finance -> { showPage(openFinance()); true }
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
        footer.visibility = View.VISIBLE
        showFinanceChrome(false)
        overlay.removeAllViews()
        bookingChildren.forEach { it.importantForAccessibility = originalAccessibility.getValue(it) }
        back.isEnabled = false
    }

    private fun showPage(page: View) {
        bookingChildren.forEach { it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        overlay.removeAllViews()
        overlay.addView(page, FrameLayout.LayoutParams(-1, -1))
        overlay.visibility = View.VISIBLE
        val finance=page is com.example.bookingregister.finance.pms.PmsFinancePage
        footer.visibility = if(finance) View.GONE else View.VISIBLE
        showFinanceChrome(finance)
        back.isEnabled = true
    }

    private fun showFinanceChrome(finance: Boolean) {
        val insets = WindowCompat.getInsetsController(activity.window, root)
        if (finance) {
            if (bookingHeaderVisibility == null) bookingHeaderVisibility = bookingHeader.map { it.visibility }
            bookingHeader.forEach { it.visibility = View.GONE }
            if (bookingBarAppearance == null) {
                bookingBarAppearance = insets.isAppearanceLightStatusBars to insets.isAppearanceLightNavigationBars
            }
            insets.isAppearanceLightStatusBars = true
            insets.isAppearanceLightNavigationBars = true
        } else {
            bookingHeaderVisibility?.forEachIndexed { index, visibility -> bookingHeader[index].visibility = visibility }
            bookingHeaderVisibility = null
            bookingBarAppearance?.let { (status, navigation) ->
                insets.isAppearanceLightStatusBars = status
                insets.isAppearanceLightNavigationBars = navigation
            }
            bookingBarAppearance = null
        }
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
            addView(reportButton("Business health", "#ECF7F0", "#1F2A22") { showPage(openBusinessHealth()) })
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
