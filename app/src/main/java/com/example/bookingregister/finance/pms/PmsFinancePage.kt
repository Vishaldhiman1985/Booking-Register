package com.example.bookingregister.finance.pms

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.bookingregister.reporting.PmsReportSource
import com.bookingregister.reporting.PmsPeriodFacts
import com.example.bookingregister.finance.dev.PmsSnapshot
import com.example.bookingregister.finance.dev.FinanceUi
import com.example.bookingregister.data.AppDatabase
import com.example.bookingregister.data.entities.FoodBillStatus
import com.example.bookingregister.account.domain.BackendAccessManager
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportingDataSource
import com.example.bookingregister.revenue.domain.RevenuePeriod
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import com.example.bookingregister.common.domain.DateRange

/** Native page mounted inside the existing Booking Register footer host.
 * Nothing is loaded until the user opens Finance, and closing the tab removes its listeners. */
internal class PmsFinancePage(
    private val host: AppCompatActivity,
    private val hotelId: String,
    private val hotelName: () -> String,
    private val selectedKey: () -> String?,
    private val rememberKey: (String) -> Unit,
    private val initialSection:String="Expenses"
) : LinearLayout(host) {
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
    private var activeProperty: PmsFinanceProperty? = null
    private var choices: List<PmsFinanceProperty> = emptyList()
    private var raw: PropertyReportRawData? = null
    private var reportingSource: PmsSnapshot? = null
    private var generation = 0
    private var accessUntil = 0L
    private var section = initialSection
    private val authListener = FirebaseAuth.AuthStateListener {
        if (it.currentUser?.uid != uid) {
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
        auth.addAuthStateListener(authListener)
        load()
    }

    override fun onDetachedFromWindow() {
        stopContent()
        auth.removeAuthStateListener(authListener)
        super.onDetachedFromWindow()
    }

    private fun stopContent() {
        generation++
        loadJob?.cancel()
        body.removeAllViews()
        raw = null
        reportingSource = null
        activeProperty = null
        accessUntil = 0L
    }

    private fun sessionValid() = uid != null && auth.currentUser?.uid == uid &&
        accessUntil > System.currentTimeMillis()

    private fun showStatus(message: String, retry: Boolean) {
        body.removeAllViews()
        body.addView(label("Finance", 25f, ink, true))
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
                raw = snapshot
                reportingSource = reportSource
                choices = properties
                render()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation == version) showStatus("Finance could not connect. Try again.", true)
            }
        }
    }

    private fun render() {
        body.removeAllViews()
        val heading = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(3), dp(12), dp(3))
            addView(FinanceUi.action(host, "‹ Booking") { host.onBackPressedDispatcher.onBackPressed() }.apply {
                textSize = 12f
            })
        }
        val selection = Spinner(host).apply {
            adapter = ArrayAdapter(host, android.R.layout.simple_spinner_dropdown_item, choices.map { it.label })
            setSelection(choices.indexOfFirst { it.key == selectedKey() }.takeIf { it >= 0 } ?: 0)
            minimumHeight = dp(44)
            contentDescription = "Select finance property"
        }
        heading.addView(selection, LinearLayout.LayoutParams(0,-2,1f))
        heading.addView(FinanceUi.action(host, "↻", click = ::load).apply {
            contentDescription = "Refresh Finance"
            minimumWidth = dp(48)
        })
        body.addView(heading)
        val detail = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        body.addView(detail, LinearLayout.LayoutParams(-1,0,1f))
        selection.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val property = choices.getOrNull(position) ?: return
                if (activeProperty == property) return
                if (!sessionValid()) { load(); return }
                rememberKey(property.key)
                showProperty(detail, property, heading)
            }
        }
        val initial = choices[selection.selectedItemPosition.coerceIn(0, choices.lastIndex)]
        if (activeProperty != initial) {
            rememberKey(initial.key)
            showProperty(detail, initial, heading)
        }
    }

    private fun showProperty(detail: LinearLayout, property: PmsFinanceProperty, heading: View) {
        activeProperty = property
        heading.visibility = View.VISIBLE
        detail.removeAllViews()
        val writable = property.remoteId != null || choices.none { it.remoteId != null }
        val user = uid ?: return
        detail.addView(PmsFinanceWorkspace(
            host = host,
            propertyLabel = property.label,
            store = PmsFinanceStore(hotelId, property.key, user),
            writable = writable,
            initialSection = section,
            onSection = { section = it },
            onDetail = { heading.visibility = if (it) View.GONE else View.VISIBLE },
            verifyWrite = {
                check(sessionValid() && activeProperty == property)
                check(serverPropertyKeys() == choices.mapNotNull { it.remoteId }.toSet()) {
                    "Properties changed. Refresh Finance."
                }
            },
            sessionValid = { sessionValid() && activeProperty == property },
            retry = { load() },
            consolidated = if(choices.count{it.remoteId!=null}>1) suspend {
                check(sessionValid()&&activeProperty==property)
                val named=choices.filter{it.remoteId!=null}
                check(serverPropertyKeys()==named.mapNotNull{it.remoteId}.toSet()){"Properties changed. Refresh Finance."}
                val source=checkNotNull(reportingSource)
                val ledgers=named.associate{target->
                    val other=PmsFinanceStore(hotelId,target.key,user)
                    target.key to (other.reportSnapshot() to PmsPeopleSnapshot.decode(other.people("LIST",null)))
                }
                check(sessionValid()&&activeProperty==property)
                check(serverPropertyKeys()==named.mapNotNull{it.remoteId}.toSet()){"Properties changed. Refresh Finance."}
                val names=named.associate{it.key to it.label}
                val scoped=object:PmsReportSource{
                    override val propertyNames=names
                    override val firstDate=named.mapNotNull{source.firstDateFor(it.key)}.minOrNull()
                    override fun period(start:LocalDate,endInclusive:LocalDate,propertyId:String?):PmsPeriodFacts{
                        if(!sessionValid()||activeProperty!=property)return PmsPeriodFacts()
                        if(propertyId!=null)return if(propertyId in names)source.period(start,endInclusive,propertyId) else PmsPeriodFacts()
                        return combinePropertyFacts(names.keys.map{source.period(start,endInclusive,it)})
                    }
                }
                scoped to ledgers
            } else null,
            reportSource = object:PmsReportSource {
                override val propertyNames = mapOf(property.key to property.label)
                override val firstDate = reportingSource?.firstDateFor(property.key)
                override fun period(start:LocalDate,endInclusive:LocalDate,propertyId:String?):PmsPeriodFacts =
                    if(propertyId!=null&&propertyId!=property.key)PmsPeriodFacts()
                    else if(sessionValid()&&activeProperty==property)reportingSource?.period(start,endInclusive,property.key)?:PmsPeriodFacts()
                    else PmsPeriodFacts()
            }
        ), LinearLayout.LayoutParams(-1,-1))
    }

    private fun card() = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#E3E6EA"))
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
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
