package com.example.bookingregister.ui.navigation

import android.content.res.ColorStateList
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import com.example.bookingregister.R
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.navigation.NavigationBarView

internal data class PmsPropertyChoice(val key: String, val label: String)

/** Common accounting actions available from the permanent application Menu. */
internal enum class PmsFinanceMenuAction(val title: String, val description: String, val entrySection: String = "Expenses") {
    ACCOUNTING_RULES("Accounting Standards & Tax Rules", "CA proposals and accounting policy notes"),
    MASTERS_SETTINGS("Masters and settings", "Catalog, vendors, staff and recurring expenses"),
    AUDIT_REVIEW("Accounting review / CA records", "Recorded-source audit and evidence", "Business health"),
    SAMPLE_REPORTS("Sample reports (demo)", "Explore reports with sample data"),
    FIXED_COSTS("Fixed costs", "Recurring contracts and monthly obligations"),
    TAX_EVIDENCE("Tax evidence register", "Tax documents and settlement evidence"),
    REFRESH_ACCOUNTS("Refresh accounts", "Reload the selected property's accounts"),
    DEPARTMENT_PROFITABILITY("Departmental profitability review", "Review departmental cost allocations", "Business health")
}

/** Page contract: navigate within the same mounted workspace and finish pending drafts before leaving. */
internal interface PmsHostedPage {
    fun openSection(section: String)
    fun openFinanceAction(action: PmsFinanceMenuAction)
    fun beforeLeave(action: () -> Unit)
}

/** One staging-only application shell. The original booking chart remains mounted. */
internal class PmsFooterNavigation(
    private val activity: AppCompatActivity,
    private val root: LinearLayout,
    private val content: FrameLayout,
    private val ribbon: LinearLayout,
    private val menuButton: MaterialButton,
    private val openRevenue: () -> Unit,
    private val openOccupancy: () -> Unit,
    private val openBalance: () -> Unit,
    private val onPropertyChanged: (String?) -> Unit,
    private val openFinance: (String, String?, (String) -> Unit) -> View
) {
    companion object {
        private const val STAGING_PACKAGE = "com.bookingregister.app.staging"
        internal fun isEnabled(packageName: String) = packageName == STAGING_PACKAGE

        fun installIfEnabled(
            activity: AppCompatActivity,
            openRevenue: () -> Unit,
            openOccupancy: () -> Unit,
            openBalance: () -> Unit,
            onPropertyChanged: (String?) -> Unit,
            openFinance: (String, String?, (String) -> Unit) -> View
        ): PmsFooterNavigation? {
            if (!isEnabled(activity.packageName)) return null
            val menu = activity.findViewById<MaterialButton>(R.id.btnMenu)
            return PmsFooterNavigation(
                activity,
                activity.findViewById(R.id.pmsNavigationRoot),
                activity.findViewById(R.id.pmsContentFrame),
                menu.parent as LinearLayout,
                menu,
                openRevenue, openOccupancy, openBalance, onPropertyChanged, openFinance
            ).also { it.install() }
        }
    }

    private val muted = Color.parseColor("#596574")
    private val surface = Color.parseColor("#F7F8FA")
    private var installed = false
    private var choices: List<PmsPropertyChoice> = emptyList()
    internal var selectedPropertyKey: String? = null
        private set
    private var currentSection: String? = null
    private val bookingChildren = content.children.toList()
    private val originalAccessibility = bookingChildren.associateWith { it.importantForAccessibility }
    private val overlay = FrameLayout(activity).apply {
        setBackgroundColor(surface)
        visibility = View.GONE
        isClickable = true
        elevation = dp(2).toFloat()
    }
    internal val propertySelector = MaterialButton(activity).apply {
        isAllCaps = false
        textSize = 12f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        minWidth = dp(0)
        minimumWidth = 0
        maxWidth = dp(155)
        setPadding(dp(10), 0, dp(10), 0)
        cornerRadius = dp(6)
        backgroundTintList = ColorStateList.valueOf(Color.WHITE)
        setTextColor(Color.parseColor("#BA3841"))
        setOnClickListener { showPropertyPicker() }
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
        override fun handleOnBackPressed() = requestTab(R.id.pms_nav_bookings)
    }

    fun install() {
        check(!installed)
        installed = true
        // Keep the existing Menu action, but make room for the shared property picker.
        menuButton.text = ""
        menuButton.contentDescription = "Menu"
        menuButton.setIconResource(R.drawable.ic_pms_more_24)
        menuButton.iconTint = ColorStateList.valueOf(Color.parseColor("#BA3841"))
        menuButton.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        menuButton.iconPadding = 0
        menuButton.setPadding(0, 0, 0, 0)
        menuButton.minWidth = 0
        menuButton.minimumWidth = 0
        // Keep the original Menu action on the left of the permanent ribbon.
        ribbon.removeView(menuButton)
        ribbon.addView(menuButton, 0, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
            marginStart = dp(8)
            marginEnd = dp(2)
        })
        ribbon.addView(propertySelector, LinearLayout.LayoutParams(-2, dp(40)).apply { marginEnd = dp(8) })
        refreshPropertyLabel()
        content.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(footer, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        activity.onBackPressedDispatcher.addCallback(activity, back)
        footer.setOnItemSelectedListener { item ->
            requestTab(item.itemId)
            // Navigation may wait for a pending stock draft. Check only the committed destination.
            false
        }
        showBookings()
    }

    fun updateProperties(properties: List<PmsPropertyChoice>) {
        choices = properties.distinctBy { it.key }
        refreshPropertyLabel()
    }

    private fun refreshPropertyLabel() {
        val label = if (selectedPropertyKey == null) "All Properties"
            else choices.firstOrNull { it.key == selectedPropertyKey }?.label ?: "Property unavailable"
        propertySelector.text = "$label ▾"
        propertySelector.contentDescription = "Select property: $label"
    }

    internal fun showPropertyPicker() {
        val options = listOf("All Properties") + choices.map { it.label }
        val propertyKeys = listOf<String?>(null) + choices.map { it.key }
        AlertDialog.Builder(activity).setTitle("Select property")
            .setSingleChoiceItems(options.toTypedArray(), propertyKeys.indexOf(selectedPropertyKey)) { dialog, index ->
                dialog.dismiss()
                selectProperty(propertyKeys[index])
            }
            .setNegativeButton("Cancel", null).show()
    }

    internal fun selectProperty(key: String?) {
        if (key == selectedPropertyKey || (key != null && choices.none { it.key == key })) return
        leaveCurrent {
            applyProperty(key)
            currentSection?.let { mountFinance(it) }
        }
    }

    private fun applyProperty(key: String?) {
        selectedPropertyKey = key
        refreshPropertyLabel()
        onPropertyChanged(key)
    }

    private fun hostedPage() = overlay.getChildAt(0) as? PmsHostedPage

    private fun leaveCurrent(action: () -> Unit) {
        val page = hostedPage()
        if (page != null) page.beforeLeave(action) else action()
    }

    private fun markTab(id: Int) {
        footer.menu.findItem(id)?.isChecked = true
    }

    private fun tabFor(section: String) = when (section) {
        "Purchase" -> R.id.pms_nav_purchase
        "Manpower" -> R.id.pms_nav_manpower
        "Business health" -> R.id.pms_nav_reports
        else -> R.id.pms_nav_expenses // Vendors and other financial details belong to Expense.
    }

    private fun requestTab(id: Int) {
        when (id) {
            R.id.pms_nav_bookings -> leaveCurrent(::showBookings)
            R.id.pms_nav_expenses -> requestFinance("Expenses")
            R.id.pms_nav_purchase -> requestFinance("Purchase")
            R.id.pms_nav_manpower -> requestFinance("Manpower")
            R.id.pms_nav_reports -> leaveCurrent {
                currentSection = null
                showPage(reportsPage())
                markTab(id)
            }
        }
    }

    /** Vendors is opened from the persistent application Menu, never a second activity. */
    fun openVendors() = requestFinance("Vendors")

    /** Global actions never guess a property or discard a pending stock draft. */
    fun openFinanceAction(action: PmsFinanceMenuAction) {
        leaveCurrent {
            when {
                selectedPropertyKey != null -> dispatchFinanceAction(action)
                choices.size == 1 -> {
                    applyProperty(choices.single().key)
                    dispatchFinanceAction(action, remount = true)
                }
                choices.isEmpty() -> Toast.makeText(activity, "No properties available yet. Try again after sync.", Toast.LENGTH_SHORT).show()
                else -> {
                    val available = choices.toList()
                    AlertDialog.Builder(activity).setTitle("Select property for ${action.title}")
                        .setItems(available.map { it.label }.toTypedArray()) { _, index ->
                            val key = available[index].key
                            if (choices.none { it.key == key }) return@setItems
                            leaveCurrent {
                                applyProperty(key)
                                dispatchFinanceAction(action, remount = true)
                            }
                        }
                        .setNegativeButton("Cancel", null).show()
                }
            }
        }
    }

    private fun dispatchFinanceAction(action: PmsFinanceMenuAction, remount: Boolean = false) {
        if (remount || hostedPage() == null) mountFinance(action.entrySection)
        hostedPage()?.openFinanceAction(action)
    }

    private fun requestFinance(section: String) {
        val page = hostedPage()
        // Reuse the authorized workspace across operational tabs. With a single
        // available property we can select it visibly rather than show a redundant prompt.
        if (selectedPropertyKey == null && choices.size == 1 && section != "Business health") {
            leaveCurrent {
                applyProperty(choices.single().key)
                mountFinance(section)
            }
        } else if (page != null) {
            page.openSection(section)
        } else {
            mountFinance(section)
        }
    }

    private fun mountFinance(section: String) {
        currentSection = section
        markTab(tabFor(section))
        showPage(openFinance(section, selectedPropertyKey) { next ->
            currentSection = next
            markTab(tabFor(next))
        })
    }

    private fun showBookings() {
        currentSection = null
        overlay.visibility = View.GONE
        overlay.removeAllViews()
        bookingChildren.forEach { it.importantForAccessibility = originalAccessibility.getValue(it) }
        markTab(R.id.pms_nav_bookings)
        back.isEnabled = false
    }

    private fun showPage(page: View) {
        bookingChildren.forEach { it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        overlay.removeAllViews()
        overlay.addView(page, FrameLayout.LayoutParams(-1, -1))
        overlay.visibility = View.VISIBLE
        // The application ribbon and five shared tabs remain visible for every workspace.
        back.isEnabled = true
    }

    private fun reportsPage(): View = ScrollView(activity).apply {
        isFillViewport = true
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(24))
            addView(reportButton("Business health", "#ECF7F0", "#1F2A22") { requestFinance("Business health") })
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
