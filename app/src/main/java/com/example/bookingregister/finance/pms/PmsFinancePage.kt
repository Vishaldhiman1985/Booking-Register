package com.example.bookingregister.finance.pms

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.bookingregister.reporting.RecordedLedger
import com.bookingregister.reporting.FinanceReportSelection
import com.bookingregister.reporting.ReportingScreen
import com.bookingregister.reporting.PmsReportSource
import com.bookingregister.reporting.PmsPeriodFacts
import com.example.bookingregister.finance.dev.PmsSnapshot
import com.example.bookingregister.data.AppDatabase
import com.example.bookingregister.data.entities.FoodBillStatus
import com.example.bookingregister.account.domain.BackendAccessManager
import com.example.bookingregister.reporting.property.PropertyReportingDataSource
import com.example.bookingregister.ui.navigation.PmsHostedPage
import com.example.bookingregister.ui.navigation.PmsFinanceMenuAction
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

/** Native page mounted inside the existing Booking Register footer host.
 * Nothing is loaded until the user opens Finance, and closing the tab removes its listeners. */
internal class PmsFinancePage(
    private val host: AppCompatActivity,
    private val hotelId: String,
    private val hotelName: () -> String,
    private val selectedKey: String?,
    private val initialSection: String,
    private val onSection: (String) -> Unit
) : LinearLayout(host), PmsHostedPage {
    private val teal = Color.parseColor("#278C83")
    private val ink = Color.parseColor("#202B39")
    private val muted = Color.parseColor("#596574")
    private val auth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()
    private val uid = auth.currentUser?.uid
    private val body = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
    }
    private var loadJob: Job? = null
    private var consolidatedReport: ReportingScreen? = null
    private val reportSelection = FinanceReportSelection()
    private val reportBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (consolidatedReport?.navigateBack() == true) return
            isEnabled = false
            host.onBackPressedDispatcher.onBackPressed()
        }
    }
    private var activeProperty: PmsFinanceProperty? = null
    private var choices: List<PmsFinanceProperty> = emptyList()
    private var reportingSource: PmsSnapshot? = null
    private var generation = 0
    private var accessUntil = 0L
    private var section = initialSection
    private var pendingFinanceAction: PmsFinanceMenuAction? = null
    private val authListener = FirebaseAuth.AuthStateListener {
        if (it.currentUser?.uid != uid) {
            pendingFinanceAction = null
            stopContent()
            showStatus("Please sign in again.", false)
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.WHITE)
        addView(body, LinearLayout.LayoutParams(-1, -1))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        host.onBackPressedDispatcher.addCallback(host, reportBack)
        auth.addAuthStateListener(authListener)
        load()
    }

    override fun onDetachedFromWindow() {
        pendingFinanceAction = null
        stopContent()
        reportBack.remove()
        auth.removeAuthStateListener(authListener)
        super.onDetachedFromWindow()
    }

    private fun stopContent() {
        generation++
        loadJob?.cancel()
        reportBack.isEnabled = false
        consolidatedReport = null
        body.removeAllViews()
        choices = emptyList()
        reportingSource = null
        activeProperty = null
        accessUntil = 0L
    }

    private fun sessionValid() = uid != null && auth.currentUser?.uid == uid &&
        accessUntil > System.currentTimeMillis()

    private fun showStatus(message: String, retry: Boolean) {
        body.removeAllViews()
        body.setPadding(dp(16), dp(14), dp(16), dp(14))
        body.addView(label(message, 15f, muted))
        if (retry) body.addView(button("Retry").apply { setOnClickListener { load() } })
    }

    private suspend fun serverPropertyKeys(): Set<String> =
        firestore.collection("hotels").document(hotelId).collection("managedProperties")
            .get(Source.SERVER).await().documents.filter { it.getBoolean("isDeleted") != true }
            .map { it.id }.toSet()

    private fun load() {
        stopContent()
        val version = generation
        showStatus("Loading Finance…", false)
        if (host.packageName != "com.bookingregister.app.staging" ||
            firestore.app.options.projectId != "booking-register-staging") {
            showStatus("Finance development is staging only.", false)
            return
        }
        if (uid == null || uid != auth.currentUser?.uid) {
            showStatus("Please sign in again.", false)
            return
        }
        loadJob = host.lifecycleScope.launch {
            try {
                val access = BackendAccessManager().getMyAccess()
                if (!PmsFinanceScope.canAccess(access, hotelId)) {
                    showStatus("Finance is available to owners and managers.", false)
                    return@launch
                }
                accessUntil = access.accessUntilMillis
                val serverKeys = serverPropertyKeys()
                val db=AppDatabase.getInstance(host.applicationContext)
                val (snapshot,reportSource)=db.withTransaction {
                    val data=PropertyReportingDataSource(host.applicationContext,hotelId).loadRawData()
                    val bills=db.foodBillDao().getBills(hotelId).filter{!it.isDeleted&&it.status==FoodBillStatus.ISSUED}
                    val items=bills.associate{it.remoteId to db.foodBillItemDao().getItemsForBill(hotelId,it.remoteId)}
                    data to PmsSnapshot(hotelId,data,bills,items)
                }
                if (generation != version || !sessionValid()) return@launch
                val properties = PmsFinanceScope.properties(hotelId, hotelName(), snapshot)
                if (serverKeys != properties.mapNotNull { it.remoteId }.toSet() || properties.isEmpty()) {
                    showStatus("Properties are syncing. Try again shortly.", true)
                    return@launch
                }
                reportingSource = reportSource
                choices = properties
                render()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation == version) showStatus("Finance could not connect. Try again.", true)
            }
        }
    }

    override fun openSection(section: String) {
        pendingFinanceAction = null
        val workspace = body.getChildAt(0) as? PmsFinanceWorkspace
        if (workspace != null) {
            workspace.openHostedSection(section)
        } else {
            this.section = section
            onSection(section)
            load()
        }
    }

    override fun openFinanceAction(action: PmsFinanceMenuAction) {
        val workspace = body.getChildAt(0) as? PmsFinanceWorkspace
        if (workspace != null) {
            workspace.openFinanceAction(action)
        } else {
            // The host may have opened Finance from Booking while authorization is still loading.
            // Only run the action after the selected property and access checks have succeeded.
            pendingFinanceAction = action
            if (loadJob?.isActive != true) load()
        }
    }

    override fun beforeLeave(action: () -> Unit) {
        val workspace = body.getChildAt(0) as? PmsFinanceWorkspace
        if (workspace != null) workspace.beforeHostLeave(action) else action()
    }

    private fun render() {
        if (selectedKey == null) {
            if (section == "Business health") {
                showAllPropertyReports()
            } else {
                // All Properties is a viewing scope, never an implicit write destination.
                showStatus("Select a property using the top ribbon to view and manage its accounts.", false)
            }
            return
        }
        val property = choices.firstOrNull { it.key == selectedKey }
        if (property == null) {
            showStatus("This property is unavailable. Select an available property from the top ribbon.", true)
            return
        }
        showProperty(property)
    }

    private fun showAllPropertyReports() {
        val version = generation
        val source = checkNotNull(reportingSource)
        // Reuse the existing consolidation scope: named active properties only;
        // the legacy/unassigned ledger is separately selectable.
        val named = choices.filter { it.remoteId != null }
        val targets = named.ifEmpty { choices }
        val user = uid ?: return
        val names = targets.associate { it.key to it.label }
        showStatus("Loading all active property accounts…", false)
        loadJob = host.lifecycleScope.launch {
            try {
                val serverKeys = named.mapNotNull { it.remoteId }.toSet()
                check(serverPropertyKeys() == serverKeys)
                val ledgers = targets.associate { target ->
                    val store = PmsFinanceStore(hotelId, target.key, user)
                    val data=store.reportSnapshot()
                    val people=PmsPeopleSnapshot.decode(store.people("LIST", null))
                    check(people.reconciles()) { "Property accounts need reconciliation" }
                    target.key to (data to people)
                }
                check(serverPropertyKeys() == serverKeys)
                if (generation != version || !sessionValid()) return@launch
                val scoped = object : PmsReportSource {
                    override val propertyNames = names
                    override val firstDate = targets.mapNotNull { source.firstDateFor(it.key) }.minOrNull()
                    override fun period(start: LocalDate, endInclusive: LocalDate, propertyId: String?): PmsPeriodFacts {
                        if (generation != version || !sessionValid()) return PmsPeriodFacts()
                        if (propertyId != null) return if (propertyId in names)
                            source.period(start, endInclusive, propertyId) else PmsPeriodFacts()
                        return combinePropertyFacts(names.keys.map { source.period(start, endInclusive, it) })
                    }
                }
                val today = LocalDate.now()
                val catalog = PmsFinanceCatalog(host.applicationContext)
                val rows = ledgers.flatMap { (key, pair) -> recordedFinanceReportRows(catalog, key, pair.first, pair.second, today) }
                val ledger = RecordedLedger(rows, today, names)
                body.removeAllViews()
                body.setPadding(dp(14), dp(8), dp(14), dp(8))
                if (named.isNotEmpty() && targets.size != choices.size)
                    body.addView(label("Active properties only. Select Legacy / Unassigned separately for those records.", 12f, muted))
                body.addView(button("Refresh consolidated report").apply { setOnClickListener { load() } })
                val reportBody = LinearLayout(host).apply { orientation = VERTICAL }
                body.addView(reportBody, LinearLayout.LayoutParams(-1, 0, 1f))
                consolidatedReport = ReportingScreen(host, ReportingScreen.Snapshot(
                    emptyList(), emptyList(), names, recorded = ledger, pms = scoped, fixedPropertyScope = true
                )).useSelection(reportSelection).also { it.renderInto(reportBody) }
                reportBack.isEnabled = true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation == version) showStatus("Consolidated accounts unavailable. Refresh and retry.", true)
            }
        }
    }

    private fun showProperty(property: PmsFinanceProperty) {
        activeProperty = property
        body.removeAllViews()
        body.setPadding(0, 0, 0, 0)
        val writable = property.remoteId != null || choices.none { it.remoteId != null }
        val user = uid ?: return
        val workspace = PmsFinanceWorkspace(
            host = host,
            propertyLabel = property.label,
            store = PmsFinanceStore(hotelId, property.key, user),
            writable = writable,
            initialSection = section,
            onSection = { section = it; onSection(it) },
            verifyWrite = {
                check(sessionValid() && activeProperty == property)
                check(serverPropertyKeys() == choices.mapNotNull { it.remoteId }.toSet()) {
                    "Properties changed. Refresh Finance."
                }
            },
            sessionValid = { sessionValid() && activeProperty == property },
            retry = { load() },
            reportSource = object:PmsReportSource {
                override val propertyNames = mapOf(property.key to property.label)
                override val firstDate = reportingSource?.firstDateFor(property.key)
                override fun period(start:LocalDate,endInclusive:LocalDate,propertyId:String?):PmsPeriodFacts =
                    if(propertyId!=null&&propertyId!=property.key)PmsPeriodFacts()
                    else if(sessionValid()&&activeProperty==property)reportingSource?.period(start,endInclusive,property.key)?:PmsPeriodFacts()
                    else PmsPeriodFacts()
            }
        )
        body.addView(workspace, LinearLayout.LayoutParams(-1,-1))
        pendingFinanceAction?.let { action ->
            pendingFinanceAction = null
            workspace.openFinanceAction(action)
        }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(host).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }
    private fun button(value: String) = MaterialButton(host).apply {
        text = value
        isAllCaps = false
        cornerRadius = dp(10)
        backgroundTintList = ColorStateList.valueOf(teal)
        setTextColor(Color.WHITE)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
