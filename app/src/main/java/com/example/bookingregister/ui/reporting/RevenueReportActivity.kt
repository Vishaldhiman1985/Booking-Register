package com.example.bookingregister.ui.reporting

import android.app.DatePickerDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import androidx.core.view.doOnPreDraw
import com.example.bookingregister.ui.shell.PmsPerformanceMarker
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.common.domain.BusinessDates
import com.example.bookingregister.common.domain.DateRange
import com.example.bookingregister.data.entities.BookingEntity
import com.example.bookingregister.data.entities.RoomEntity
import com.example.bookingregister.data.repository.BookingRepository
import com.example.bookingregister.data.repository.OtaSettlementSelection
import com.example.bookingregister.data.repository.SaveResult
import com.example.bookingregister.data.sync.isStaleRevisionFailure
import com.example.bookingregister.room.domain.RoomLifecyclePolicy
import com.example.bookingregister.reporting.property.OtaReceivableGroup
import com.example.bookingregister.reporting.property.OtaSettlementSnapshotPolicy
import com.example.bookingregister.reporting.property.PropertyOccupancyBucket
import com.example.bookingregister.reporting.property.PropertyOccupancyPeriodRequest
import com.example.bookingregister.reporting.property.PropertyOccupancyReportEngine
import com.example.bookingregister.reporting.property.PropertyBalanceReportEngine
import com.example.bookingregister.reporting.property.PropertyReportBuilder
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportScope
import com.example.bookingregister.reporting.property.PropertyReportingDataSource
import com.example.bookingregister.reporting.property.PropertyRevenueReportEngine
import com.example.bookingregister.revenue.domain.RevenueCalculator
import com.example.bookingregister.revenue.domain.RevenueLedgerBuilder
import com.example.bookingregister.booking.domain.BookingStatus
import com.example.bookingregister.revenue.domain.RevenueLedgerEntry
import com.example.bookingregister.revenue.domain.RevenueLedgerEntryType
import com.example.bookingregister.revenue.domain.RevenuePeriod
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

class RevenueReportActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_REPORT_KIND = "report_kind"
        const val EXTRA_INITIAL_PROPERTY_ID = "initial_property_id"
        const val EXTRA_HOTEL_REMOTE_ID = "hotel_remote_id"
        const val KIND_REVENUE = "revenue"
        const val KIND_OCCUPANCY = "occupancy"
        const val KIND_BALANCE = "balance"

        private const val ALL_PROPERTIES_KEY = "__all_properties__"
        private const val LEGACY_PROPERTY_KEY = "__legacy_property__"
    }

    private lateinit var content: LinearLayout
    private lateinit var performanceMarker: PmsPerformanceMarker
    private var firstSnapshotRecorded = false
    private lateinit var propertySpinner: Spinner

    private var hotelRemoteId: String = ""
    private var reportingRawData: PropertyReportRawData? = null
    private var reportingLoadJob: Job? = null
    private var propertyChoices: List<PropertyChoice> = emptyList()
    private var selectedPropertyKey: String = ALL_PROPERTIES_KEY
    private lateinit var settlementRepository: BookingRepository
    private var otaSettlementInProgress: Boolean = false
    private var otaBalanceCheckInProgress: Boolean = false
    private val serverVerifiedOtaBookingIds = linkedSetOf<String>()

    private val propertyReportBuilder = PropertyReportBuilder()
    private val propertyRevenueEngine = PropertyRevenueReportEngine()
    private val propertyBalanceEngine = PropertyBalanceReportEngine()
    private val propertyOccupancyEngine = PropertyOccupancyReportEngine()

    private val rooms = mutableListOf<RoomEntity>()
    private val bookings = mutableListOf<BookingEntity>()
    private val ledgerBuilder = RevenueLedgerBuilder()
    private val revenueCalculator = RevenueCalculator()

    private var annualRange: DateRange = RevenuePeriod.financialYearFor()
    private var monthRange: DateRange = currentMonthRange()
    private var weekRange: DateRange = RevenuePeriod.weekContaining(System.currentTimeMillis())
    private var customRange: DateRange? = null
    private var reportKind: ReportKind = ReportKind.REVENUE

    override fun onCreate(savedInstanceState: Bundle?) {
        val createStarted = SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.WHITE, Color.WHITE)
        )
        reportKind = when (intent.getStringExtra(EXTRA_REPORT_KIND)) {
            KIND_OCCUPANCY -> ReportKind.OCCUPANCY
            KIND_BALANCE -> ReportKind.BALANCE
            else -> ReportKind.REVENUE
        }
        val requestedHotelRemoteId = intent.getStringExtra(EXTRA_HOTEL_REMOTE_ID)
        if (requestedHotelRemoteId.isNullOrBlank()) {
            finish()
            return
        }

        performanceMarker = PmsPerformanceMarker(packageName, "report_" + reportKind.name.lowercase(Locale.ROOT), createStarted)
        hotelRemoteId = requestedHotelRemoteId
        // Existing property choices validate this initial UI filter.
        selectedPropertyKey = intent.getStringExtra(EXTRA_INITIAL_PROPERTY_ID) ?: ALL_PROPERTIES_KEY
        settlementRepository = BookingRepository(
            context = applicationContext,
            scope = lifecycleScope,
            hotelRemoteId = hotelRemoteId
        )
        setContentView(buildRoot())
        performanceMarker.mark("create_complete")
        window.decorView.doOnPreDraw { performanceMarker.mark("first_pre_draw") }

        loadReportingSnapshot()
    }

    private fun buildRoot(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        root.addView(toolbar())

        if (reportKind == ReportKind.REVENUE) {
            root.addView(revenuePropertySelector())
        }

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(22))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        return root
    }

    private fun toolbar(): View {
        val topInset = statusBarHeight()
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), topInset, dp(10), 0)
            setBackgroundColor(Color.parseColor("#FF5A5F"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(58) + topInset)

            addView(TextView(this@RevenueReportActivity).apply {
                text = "\u2190"
                textSize = 26f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.MATCH_PARENT))

            addView(TextView(this@RevenueReportActivity).apply {
                text = when (reportKind) {
                    ReportKind.OCCUPANCY -> "Occupancy"
                    ReportKind.BALANCE -> "Balance"
                    ReportKind.REVENUE -> "Reports"
                }
                textSize = 22f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))

            addView(MaterialButton(this@RevenueReportActivity).apply {
                text = "Custom"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.TRANSPARENT)
                visibility = if (reportKind == ReportKind.REVENUE) View.VISIBLE else View.GONE
                setOnClickListener { chooseCustomRange() }
            }, LinearLayout.LayoutParams(dp(92), dp(42)))
        }
    }

    private fun revenuePropertySelector(): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
            setBackgroundColor(Color.WHITE)

            addView(TextView(this@RevenueReportActivity).apply {
                text = "Property"
                textSize = 12f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.rgb(80, 80, 80))
            })

            propertySpinner = Spinner(this@RevenueReportActivity)
            propertySpinner.adapter = ArrayAdapter(
                this@RevenueReportActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Loading properties...")
            )

            addView(
                propertySpinner,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(48)
                )
            )

            propertySpinner.onItemSelectedListener =
                object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: View?,
                        position: Int,
                        id: Long
                    ) {
                        val choice =
                            propertyChoices.getOrNull(position) ?: return

                        if (selectedPropertyKey != choice.key) {
                            selectedPropertyKey = choice.key
                            applyPropertyScope()
                            render()
                        }
                    }

                    override fun onNothingSelected(
                        parent: AdapterView<*>?
                    ) = Unit
                }
        }
    }

    private fun loadReportingSnapshot() {
        reportingLoadJob?.cancel()

        reportingLoadJob = lifecycleScope.launch {
            try {
                val raw = PropertyReportingDataSource(
                    context = applicationContext,
                    hotelRemoteId = hotelRemoteId
                ).loadRawData()

                reportingRawData = raw
                rebuildPropertyChoices(raw)
                applyPropertyScope()
                render()
                if (!firstSnapshotRecorded) {
                    firstSnapshotRecorded = true
                    performanceMarker.mark("snapshot_render_complete")
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (!::content.isInitialized) return@launch

                content.removeAllViews()

                content.addView(
                    TextView(this@RevenueReportActivity).apply {
                        text =
                            "Report could not be loaded: " +
                                (error.message
                                    ?: error.javaClass.simpleName)
                        textSize = 15f
                        setTextColor(Color.rgb(150, 45, 45))
                        setPadding(0, dp(16), 0, dp(16))
                    }
                )
            }
        }
    }

    private fun rebuildPropertyChoices(
        raw: PropertyReportRawData
    ) {
        val previousKey = selectedPropertyKey

        val choices = mutableListOf(
            PropertyChoice(
                key = ALL_PROPERTIES_KEY,
                label = "All Properties - Consolidated",
                propertyRemoteId = null,
                includeAllProperties = true
            )
        )

        raw.properties
            .filter { !it.isDeleted }
            .sortedWith(
                compareBy<com.example.bookingregister.data.entities.ManagedPropertyEntity> {
                    it.sortOrder
                }.thenBy {
                    it.propertyName.lowercase(Locale.getDefault())
                }
            )
            .forEach { property ->
                choices += PropertyChoice(
                    key = property.remoteId,
                    label = property.propertyName,
                    propertyRemoteId = property.remoteId,
                    includeAllProperties = false
                )
            }

        val hasLegacyRecords =
            raw.rooms.any {
                !it.isDeleted &&
                    it.propertyRemoteId.isNullOrBlank()
            } ||
                raw.bookings.any {
                    !it.isDeleted &&
                        it.propertyRemoteId.isNullOrBlank()
                } ||
                raw.financialLines.any {
                    !it.isDeleted &&
                        it.propertyRemoteId.isNullOrBlank()
                }

        if (hasLegacyRecords) {
            choices += PropertyChoice(
                key = LEGACY_PROPERTY_KEY,
                label = "Legacy / Unassigned",
                propertyRemoteId = null,
                includeAllProperties = false
            )
        }

        propertyChoices = choices

        val selectedIndex =
            choices.indexOfFirst {
                it.key == previousKey
            }.takeIf {
                it >= 0
            } ?: 0

        selectedPropertyKey = choices[selectedIndex].key

        if (::propertySpinner.isInitialized) {
            propertySpinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                choices.map { it.label }
            )

            propertySpinner.setSelection(selectedIndex, false)
        }
    }

    private fun currentPropertyScope(
        range: DateRange
    ): PropertyReportScope {
        val choice =
            propertyChoices.firstOrNull {
                it.key == selectedPropertyKey
            } ?: PropertyChoice(
                key = ALL_PROPERTIES_KEY,
                label = "All Properties - Consolidated",
                propertyRemoteId = null,
                includeAllProperties = true
            )

        return PropertyReportScope(
            hotelRemoteId = hotelRemoteId,
            propertyRemoteId = choice.propertyRemoteId,
            includeAllProperties = choice.includeAllProperties,
            startMillis = range.startMillis,
            endMillis = range.endMillis
        )
    }

    private fun applyPropertyScope() {
        val raw = reportingRawData ?: return

        val dataset = propertyReportBuilder.scope(
            raw,
            currentPropertyScope(visibleReportRange())
        )

        rooms.clear()
        rooms.addAll(dataset.rooms)

        bookings.clear()
        bookings.addAll(dataset.bookings)
    }

    private fun currentPropertyLabel(): String {
        return propertyChoices
            .firstOrNull {
                it.key == selectedPropertyKey
            }
            ?.label
            ?: "All Properties - Consolidated"
    }

    private fun showPropertyPicker() {
        if (propertyChoices.isEmpty()) return

        val labels =
            propertyChoices
                .map { it.label }
                .toTypedArray()

        val selectedIndex =
            propertyChoices
                .indexOfFirst {
                    it.key == selectedPropertyKey
                }
                .coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("Select property")
            .setSingleChoiceItems(
                labels,
                selectedIndex
            ) { dialog, which ->

                val choice =
                    propertyChoices
                        .getOrNull(which)
                        ?: return@setSingleChoiceItems

                selectedPropertyKey =
                    choice.key

                dialog.dismiss()

                applyPropertyScope()
                render()
            }
            .setNegativeButton(
                "Cancel",
                null
            )
            .show()
    }

    private fun renderBalanceDashboard() {
        val raw =
            reportingRawData
                ?: return

        val report =
            propertyBalanceEngine.build(
                raw = raw,
                scope =
                    currentPropertyScope(
                        visibleReportRange()
                    )
            )

        content.addView(
            PropertyBalanceReportView(this).apply {
                bind(
                    report = report,
                    propertyLabel =
                        currentPropertyLabel(),
                    onChangeProperty =
                        ::showPropertyPicker,
                    onSettleOta =
                        { group -> showOtaSettlementSelection(group) }
                )
            }
        )
    }

    private fun showOtaSettlementSelection(
        group: OtaReceivableGroup,
        openSelection: Boolean = true
    ) {
        if (otaSettlementInProgress || otaBalanceCheckInProgress) {
            Toast.makeText(
                this,
                "An OTA balance is already being checked or recorded.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val propertyChoice =
            propertyChoices.firstOrNull {
                it.key == selectedPropertyKey
            }

        val propertyRemoteId =
            propertyChoice
                ?.propertyRemoteId
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        if (
            propertyChoice == null ||
            propertyChoice.includeAllProperties ||
            propertyRemoteId == null
        ) {
            Toast.makeText(
                this,
                "Select one specific property before recording an OTA settlement.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val sourceRemoteId =
            group.sourceRemoteId
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        if (sourceRemoteId == null) {
            Toast.makeText(
                this,
                "This OTA source cannot be settled until it has one stable source ID.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        otaBalanceCheckInProgress = true
        val propertyKeyAtStart = selectedPropertyKey
        lifecycleScope.launch {
            val currentGroup = try {
                val local = PropertyReportingDataSource(
                    context = applicationContext,
                    hotelRemoteId = hotelRemoteId
                ).loadRawData()
                val localGroup = propertyBalanceEngine.build(
                    raw = local,
                    scope = currentPropertyScope(visibleReportRange())
                ).otaReceivables.firstOrNull { it.sourceRemoteId == sourceRemoteId }
                val currentIds = (group.bookings + localGroup?.bookings.orEmpty())
                    .map { it.bookingRemoteId }
                    .distinct()
                val combinedIds = (serverVerifiedOtaBookingIds + currentIds).distinct()
                val candidateIds = combinedIds.takeIf { it.size <= 100 } ?: currentIds
                val server = settlementRepository.loadOtaSettlementServerSnapshot(candidateIds)
                if (selectedPropertyKey != propertyKeyAtStart) return@launch
                val refreshed = OtaSettlementSnapshotPolicy.overlay(local, candidateIds, server)
                serverVerifiedOtaBookingIds.clear()
                serverVerifiedOtaBookingIds.addAll(candidateIds)
                reportingRawData = refreshed
                rebuildPropertyChoices(refreshed)
                applyPropertyScope()
                render()
                propertyBalanceEngine.build(
                    raw = refreshed,
                    scope = currentPropertyScope(visibleReportRange())
                ).otaReceivables.firstOrNull { it.sourceRemoteId == sourceRemoteId }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Toast.makeText(
                    this@RevenueReportActivity,
                    (error.message ?: "Could not verify current cloud balances.") +
                        " No payment was recorded.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            } finally {
                otaBalanceCheckInProgress = false
            }

            if (!openSelection) return@launch
            if (currentGroup == null || currentGroup.bookings.isEmpty()) {
                Toast.makeText(
                    this@RevenueReportActivity,
                    "No unpaid bookings remain for this OTA. Nothing was recorded.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            OtaSettlementSelectionDialog.show(
                activity = this@RevenueReportActivity,
                propertyName = propertyChoice.label,
                sourceName = currentGroup.sourceName,
                bookings = currentGroup.bookings,
                moneyFormatter = { amount -> "\u20B9" + money(amount) }
            ) { selectedRows, settlementReference, note ->

                val selectedTotal = selectedRows.sumOf { it.outstanding }

                otaSettlementInProgress = true

                lifecycleScope.launch {
                    val result = settlementRepository.recordOtaSettlement(
                        propertyRemoteId = propertyRemoteId,
                        sourceRemoteId = sourceRemoteId,
                        sourceName = currentGroup.sourceName,
                        selections = selectedRows.map {
                            OtaSettlementSelection(
                                bookingRemoteId = it.bookingRemoteId,
                                expectedOutstanding = it.outstanding
                            )
                        },
                        settlementReference = settlementReference,
                        note = note
                    )

                    otaSettlementInProgress = false

                    when (result) {
                        is SaveResult.Success -> {
                            Toast.makeText(
                                this@RevenueReportActivity,
                                currentGroup.sourceName +
                                    " payment \u20B9" +
                                    money(selectedTotal) +
                                    " recorded.",
                                Toast.LENGTH_LONG
                            ).show()
                            loadReportingSnapshot()
                        }

                        is SaveResult.Conflict -> {
                            Toast.makeText(
                                this@RevenueReportActivity,
                                result.message,
                                Toast.LENGTH_LONG
                            ).show()
                            showOtaSettlementSelection(currentGroup, openSelection = false)
                        }

                        is SaveResult.Error -> {
                            Toast.makeText(
                                this@RevenueReportActivity,
                                result.message,
                                Toast.LENGTH_LONG
                            ).show()
                            if (isStaleRevisionFailure(result.message) ||
                                result.message.contains("recorded on the server")) {
                                showOtaSettlementSelection(currentGroup, openSelection = false)
                            } else {
                                loadReportingSnapshot()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshReportData() {
        if (!::content.isInitialized) return

        if (reportingRawData == null) {
            loadReportingSnapshot()
        } else {
            applyPropertyScope()
            render()
        }
    }
    private fun visibleReportRange(): DateRange {
        val ranges = mutableListOf(annualRange, monthRange, weekRange)
        customRange?.let { ranges.add(it) }
        return DateRange(
            ranges.minOf { it.startMillis },
            ranges.maxOf { it.endMillis }
        )
    }

    private fun render() {
        if (!::content.isInitialized) return
        content.removeAllViews()

        if (reportKind == ReportKind.BALANCE) {
            renderBalanceDashboard()
            return
        }

        if (reportKind == ReportKind.OCCUPANCY) {
            renderOccupancyDashboard()
            return
        }

        val ledger = ledgerBuilder.build(rooms, bookings)
        val annualStats = revenueStats(ledger, annualRange, fiscalMonthBuckets(annualRange))
        val monthStats = revenueStats(ledger, monthRange, dayBuckets(monthRange))
        val weekStats = revenueStats(ledger, weekRange, dayBuckets(weekRange))

        content.addView(revenueSection(
            title = "Annual Revenue",
            rangeText = financialYearTitle(annualRange),
            previous = { annualRange = shiftRange(annualRange, Calendar.YEAR, -1); refreshReportData() },
            next = { annualRange = shiftRange(annualRange, Calendar.YEAR, 1); refreshReportData() },
            stats = annualStats,
            xLabelsVertical = true
        ))

        content.addView(revenueSection(
            title = "Monthly Revenue",
            rangeText = formatMonth(monthRange.startMillis),
            previous = { monthRange = shiftRange(monthRange, Calendar.MONTH, -1); refreshReportData() },
            next = { monthRange = shiftRange(monthRange, Calendar.MONTH, 1); refreshReportData() },
            stats = monthStats,
            xLabelsVertical = false
        ))

        content.addView(revenueSection(
            title = "Weekly Revenue",
            rangeText = weekTitle(weekRange),
            previous = { weekRange = shiftRange(weekRange, Calendar.DAY_OF_MONTH, -7); refreshReportData() },
            next = { weekRange = shiftRange(weekRange, Calendar.DAY_OF_MONTH, 7); refreshReportData() },
            stats = weekStats,
            xLabelsVertical = false
        ))

        customRange?.let { range ->
            val stats = revenueStats(ledger, range, customBuckets(range))
            content.addView(revenueSection(
                title = "Custom Report",
                rangeText = "${formatDate(range.startMillis)} - ${formatDate(range.endMillis - BusinessDates.DAY_MILLIS)}",
                previous = null,
                next = null,
                stats = stats,
                xLabelsVertical = false
            ))
        }

        content.addView(breakdownSection(
            title = "Annual Revenue & Settlement Breakdown",
            rangeText = financialYearTitle(annualRange),
            breakdown = settlementBreakdown(annualRange)
        ))
        content.addView(breakdownSection(
            title = "Monthly Revenue & Settlement Breakdown",
            rangeText = formatMonth(monthRange.startMillis),
            breakdown = settlementBreakdown(monthRange)
        ))
    }

    private fun revenueSection(
        title: String,
        rangeText: String,
        previous: (() -> Unit)?,
        next: (() -> Unit)?,
        stats: RevenueBlockStats,
        xLabelsVertical: Boolean
    ): View {
        return sectionCard().apply {
            addView(sectionHeader(title, rangeText, previous, next))
            addView(metricStrip(listOf(
                "Revenue" to compactMoney(stats.total),
                "ARR" to compactMoney(stats.arr),
                "Occupancy" to "${stats.occupancyPercent}%",
                "Nights" to "${stats.occupiedNights}/${stats.availableNights}"
            )))
            addView(LineTrendChartView(this@RevenueReportActivity).apply {
                setEntries(stats.entries, ChartValueMode.MONEY, xLabelsVertical)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(if (xLabelsVertical) 275 else 220)))
        }
    }

    private fun breakdownSection(title: String, rangeText: String, breakdown: SettlementBreakdown): View {
        return sectionCard().apply {
            addView(sectionHeader(title, rangeText, null, null))
            addView(breakdownGroup(
                title = "Sales",
                items = listOf(
                    "Gross Sales" to money(breakdown.grossSales),
                    "GST Collected" to money(breakdown.gstCollected),
                    "Net Revenue" to money(breakdown.netRevenue)
                ),
                fill = "#F7FBF8"
            ))
            addView(breakdownGroup(
                title = "Source Expenses",
                items = listOf(
                    "Commission" to money(breakdown.commission),
                    "GST on Commission" to money(breakdown.commissionGst),
                    "Source Fees" to money(breakdown.sourceFees)
                ),
                fill = "#FFF8EC"
            ))
            addView(breakdownGroup(
                title = "Tax Credits",
                items = listOf(
                    "TCS" to money(breakdown.tcs),
                    "TDS" to money(breakdown.tds)
                ),
                fill = "#F4F7FF"
            ))
            addView(breakdownTotalRow("Expected Net Collection", money(breakdown.netCollection)))
        }
    }

    private fun breakdownGroup(title: String, items: List<Pair<String, String>>, fill: String): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = roundedDrawable(Color.parseColor(fill), Color.parseColor("#E8E0EC"), 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10), 0, 0) }

            addView(TextView(this@RevenueReportActivity).apply {
                text = title
                textSize = 14f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.rgb(35, 35, 35))
            })
            addView(metricStrip(items))
        }
    }

    private fun breakdownTotalRow(label: String, value: String): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedDrawable(Color.parseColor("#FFF1F2"), Color.parseColor("#FFD4D6"), 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10), 0, 0) }

            addView(TextView(this@RevenueReportActivity).apply {
                text = label
                textSize = 15f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.rgb(35, 25, 45))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@RevenueReportActivity).apply {
                text = value
                textSize = 18f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.parseColor("#FF5A5F"))
                gravity = Gravity.END
            })
        }
    }

    private fun renderOccupancyDashboard() {
        val raw = reportingRawData ?: return

        val report = propertyOccupancyEngine.build(
            raw = raw,
            scope = currentPropertyScope(visibleReportRange()),
            annual = occupancyPeriodRequest(
                range = annualRange,
                buckets = fiscalMonthBuckets(annualRange)
            ),
            monthly = occupancyPeriodRequest(
                range = monthRange,
                buckets = dayBuckets(monthRange)
            ),
            weekly = occupancyPeriodRequest(
                range = weekRange,
                buckets = dayBuckets(weekRange)
            )
        )

        content.addView(
            PropertyOccupancyReportView(this).apply {
                bind(
                    report = report,
                    propertyLabel = currentPropertyLabel(),
                    annualRangeText = financialYearTitle(annualRange),
                    monthRangeText = formatMonth(monthRange.startMillis),
                    weekRangeText = weekTitle(weekRange),
                    onChangeProperty = ::showPropertyPicker,
                    onAnnualPrevious = {
                        annualRange = shiftRange(
                            annualRange,
                            Calendar.YEAR,
                            -1
                        )
                        refreshReportData()
                    },
                    onAnnualNext = {
                        annualRange = shiftRange(
                            annualRange,
                            Calendar.YEAR,
                            1
                        )
                        refreshReportData()
                    },
                    onMonthPrevious = {
                        monthRange = shiftRange(
                            monthRange,
                            Calendar.MONTH,
                            -1
                        )
                        refreshReportData()
                    },
                    onMonthNext = {
                        monthRange = shiftRange(
                            monthRange,
                            Calendar.MONTH,
                            1
                        )
                        refreshReportData()
                    },
                    onWeekPrevious = {
                        weekRange = shiftRange(
                            weekRange,
                            Calendar.DAY_OF_MONTH,
                            -7
                        )
                        refreshReportData()
                    },
                    onWeekNext = {
                        weekRange = shiftRange(
                            weekRange,
                            Calendar.DAY_OF_MONTH,
                            7
                        )
                        refreshReportData()
                    }
                )
            }
        )
    }

    private fun occupancyPeriodRequest(
        range: DateRange,
        buckets: List<PeriodBucket>
    ): PropertyOccupancyPeriodRequest {
        return PropertyOccupancyPeriodRequest(
            range = range,
            buckets = buckets.map { bucket ->
                PropertyOccupancyBucket(
                    label = bucket.label,
                    range = bucket.range
                )
            }
        )
    }
    private fun sectionCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedDrawable(Color.WHITE, Color.parseColor("#E6E1EA"), 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(14)) }
        }
    }

    private fun sectionHeader(title: String, range: String, previous: (() -> Unit)?, next: (() -> Unit)?): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@RevenueReportActivity).apply {
                text = title
                textSize = 20f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.rgb(20, 20, 20))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (previous != null) addView(navButton("<", previous))
            addView(TextView(this@RevenueReportActivity).apply {
                text = range
                textSize = 13f
                setTextColor(Color.rgb(75, 75, 75))
                gravity = Gravity.CENTER
                setPadding(dp(6), 0, dp(6), 0)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
            if (next != null) addView(navButton(">", next))
        }
    }

    private fun navButton(text: String, action: () -> Unit): View {
        return TextView(this).apply {
            this.text = text
            textSize = 22f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF5A5F"))
            gravity = Gravity.CENTER
            setOnClickListener { action() }
        }.also { it.layoutParams = LinearLayout.LayoutParams(dp(32), dp(36)) }
    }

    private fun metricStrip(items: List<Pair<String, String>>): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(6))
            items.forEach { (label, value) ->
                addView(LinearLayout(this@RevenueReportActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(TextView(this@RevenueReportActivity).apply {
                        text = label
                        textSize = 11f
                        setTextColor(Color.rgb(95, 95, 95))
                    })
                    addView(TextView(this@RevenueReportActivity).apply {
                        text = value
                        textSize = 15f
                        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                        setTextColor(Color.rgb(25, 25, 25))
                    })
                }, weightParams())
            }
        }
    }

    private fun revenueStats(
        ledger: List<RevenueLedgerEntry>,
        range: DateRange,
        buckets: List<PeriodBucket>
    ): RevenueBlockStats {
        val raw = reportingRawData

        if (reportKind == ReportKind.REVENUE && raw != null) {
            val summary = propertyRevenueEngine.build(
                raw = raw,
                scope = currentPropertyScope(range)
            )

            val entries = buckets.map { bucket ->
                bucket.label to propertyRevenueEngine.build(
                    raw = raw,
                    scope = currentPropertyScope(bucket.range)
                ).roomRevenueExGst
            }

            val occupiedNights = occupiedRoomNights(range)
            val availableNights = availableRoomNights(range)
            val arrDivider = occupiedNights.coerceAtLeast(1)

            val occupancyPercent =
                if (availableNights <= 0) {
                    0
                } else {
                    (
                        occupiedNights.toDouble() /
                            availableNights * 100
                        ).roundToInt()
                }

            return RevenueBlockStats(
                total = summary.roomRevenueExGst,
                occupancyPercent = occupancyPercent,
                arr = summary.roomRevenueExGst / arrDivider,
                occupiedNights = occupiedNights,
                availableNights = availableNights,
                entries = entries
            )
        }

        val summary = revenueCalculator.summarize(ledger, range)
        val entries = revenuePeriodValues(ledger, buckets)
        val occupiedNights = occupiedRoomNights(range)
        val availableNights = availableRoomNights(range)
        val arrDivider = occupiedNights.coerceAtLeast(1)

        val occupancyPercent =
            if (availableNights <= 0) {
                0
            } else {
                (
                    occupiedNights.toDouble() /
                        availableNights * 100
                    ).roundToInt()
            }

        return RevenueBlockStats(
            total = summary.roomRevenue,
            occupancyPercent = occupancyPercent,
            arr = summary.roomRevenue / arrDivider,
            occupiedNights = occupiedNights,
            availableNights = availableNights,
            entries = entries
        )
    }

    private fun revenuePeriodValues(ledger: List<RevenueLedgerEntry>, buckets: List<PeriodBucket>): List<Pair<String, Double>> {
        return buckets.map { bucket ->
            val value = ledger
                .filter { it.businessDateMillis in bucket.range.startMillis until bucket.range.endMillis }
                .filter { it.type == RevenueLedgerEntryType.ROOM_REVENUE }
                .sumOf { it.amount }
            bucket.label to value
        }
    }

    private fun settlementBreakdown(
        range: DateRange
    ): SettlementBreakdown {
        val raw = reportingRawData

        if (reportKind == ReportKind.REVENUE && raw != null) {
            val summary = propertyRevenueEngine.build(
                raw = raw,
                scope = currentPropertyScope(range)
            )

            return SettlementBreakdown(
                grossSales = summary.grossRoomBilling,
                gstCollected = summary.gstCollected,
                netRevenue = summary.roomRevenueExGst,
                commission = summary.commissionAttributed,
                commissionGst = summary.commissionGstAttributed,
                sourceFees = summary.sourceFeesAttributed,
                tcs = summary.tcsAttributed,
                tds = summary.tdsAttributed,
                expectedNetCollection = summary.expectedPayoutAttributed
            )
        }

        val activeRoomIds =
            rooms.filter { !it.isDeleted }
                .map { it.remoteId }
                .toSet()

        if (activeRoomIds.isEmpty()) {
            return SettlementBreakdown()
        }

        return bookings
            .filter {
                !it.isDeleted &&
                    it.bookingStatus != BookingStatus.CANCELLED
            }
            .fold(SettlementBreakdown()) { total, booking ->
                val allocation =
                    booking.periodAllocation(
                        range,
                        activeRoomIds
                    )

                if (allocation <= 0.0) {
                    total
                } else {
                    total + SettlementBreakdown(
                        grossSales =
                            booking.grossCharges
                                .takeIf { it > 0.0 }
                                ?: booking.receivable +
                                    booking.propertyTax,
                        gstCollected = booking.propertyTax,
                        netRevenue =
                            booking.roomRevenue
                                .takeIf { it > 0.0 }
                                ?: booking.receivable,
                        commission = booking.commissionAmount,
                        commissionGst = booking.commissionTax,
                        sourceFees = booking.sourceFee,
                        tcs = booking.tcsAmount,
                        tds = booking.tdsAmount
                    ).scaled(allocation)
                }
            }
    }

    private fun BookingEntity.periodAllocation(range: DateRange, activeRoomIds: Set<String>): Double {
        val bookedRoomCount = roomRemoteIds.count { it in activeRoomIds }
        if (bookedRoomCount <= 0) return 0.0
        val totalNights = BusinessDates.stayNights(checkInMillis, checkOutMillis)
        if (totalNights <= 0) return 0.0
        val overlapNights = BusinessDates.overlapNights(checkInMillis, checkOutMillis, range)
        if (overlapNights <= 0) return 0.0
        return overlapNights.toDouble() / totalNights.toDouble()
    }

    private fun fiscalMonthBuckets(range: DateRange): List<PeriodBucket> {
        val start = Calendar.getInstance().apply { timeInMillis = range.startMillis }
        return (0 until 12).map { offset ->
            val bucketStart = Calendar.getInstance().apply {
                timeInMillis = start.timeInMillis
                add(Calendar.MONTH, offset)
            }
            val bucketEnd = Calendar.getInstance().apply {
                timeInMillis = bucketStart.timeInMillis
                add(Calendar.MONTH, 1)
            }
            PeriodBucket(
                SimpleDateFormat("MMM", Locale.getDefault()).format(bucketStart.timeInMillis),
                DateRange(BusinessDates.startOfDay(bucketStart.timeInMillis), BusinessDates.startOfDay(bucketEnd.timeInMillis))
            )
        }
    }

    private fun dayBuckets(range: DateRange): List<PeriodBucket> {
        val days = BusinessDates.rangeDays(range).coerceAtMost(31)
        return (0 until days).map { offset ->
            val start = range.startMillis + offset * BusinessDates.DAY_MILLIS
            PeriodBucket(
                SimpleDateFormat(if (days <= 7) "EEE" else "d", Locale.getDefault()).format(start),
                DateRange(start, start + BusinessDates.DAY_MILLIS)
            )
        }
    }

    private fun customBuckets(range: DateRange): List<PeriodBucket> {
        return if (BusinessDates.rangeDays(range) <= 31) dayBuckets(range) else fiscalMonthBuckets(range)
    }

    private fun currentMonthRange(): DateRange {
        val now = Calendar.getInstance()
        return RevenuePeriod.month(now.get(Calendar.YEAR), now.get(Calendar.MONTH))
    }

    private fun shiftRange(range: DateRange, field: Int, amount: Int): DateRange {
        val start = Calendar.getInstance().apply {
            timeInMillis = range.startMillis
            add(field, amount)
        }
        val end = Calendar.getInstance().apply {
            timeInMillis = range.endMillis
            add(field, amount)
        }
        return DateRange(BusinessDates.startOfDay(start.timeInMillis), BusinessDates.startOfDay(end.timeInMillis))
    }

    private fun occupiedRoomNights(range: DateRange): Int {
        val activeRoomIds = rooms
            .filter { RoomLifecyclePolicy.availableNights(it, range) > 0 }
            .map { it.remoteId }
            .toSet()
        if (activeRoomIds.isEmpty()) return 0
        return bookings.filter { !it.isDeleted && it.bookingStatus != BookingStatus.CANCELLED }.sumOf { booking ->
            BusinessDates.overlapNights(booking.checkInMillis, booking.checkOutMillis, range) *
                booking.roomRemoteIds.count { it in activeRoomIds }
        }
    }

    private fun availableRoomNights(range: DateRange): Int {
        return rooms.sumOf { RoomLifecyclePolicy.availableNights(it, range) }
    }

    private fun chooseCustomRange() {
        val start = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            start.set(y, m, d, 0, 0, 0)
            val end = Calendar.getInstance()
            DatePickerDialog(this, { _, ey, em, ed ->
                end.set(ey, em, ed, 0, 0, 0)
                end.add(Calendar.DAY_OF_MONTH, 1)
                if (end.timeInMillis > start.timeInMillis) {
                    customRange = DateRange(BusinessDates.startOfDay(start.timeInMillis), BusinessDates.startOfDay(end.timeInMillis))
                    refreshReportData()
                }
            }, start.get(Calendar.YEAR), start.get(Calendar.MONTH), start.get(Calendar.DAY_OF_MONTH)).show()
        }, start.get(Calendar.YEAR), start.get(Calendar.MONTH), start.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun compactMoney(amount: Double): String {
        val value = amount.roundToInt()
        return when {
            value >= 100_000 -> formatCompact(value / 100_000.0, "L")
            value >= 1_000 -> formatCompact(value / 1_000.0, "K")
            else -> value.toString()
        }
    }

    private fun formatCompact(value: Double, suffix: String): String {
        val rounded = (value * 10).roundToInt() / 10.0
        return if (rounded % 1.0 == 0.0) "${rounded.toInt()}$suffix" else String.format(Locale.getDefault(), "%.1f%s", rounded, suffix)
    }

    private fun money(amount: Double): String {
        if (amount > 0.001 && amount < 0.5) {
            return String.format(Locale.getDefault(), "%,.2f", amount)
        }
        val value = amount.roundToInt()
        return String.format(Locale.getDefault(), "%,d", value)
    }


    private fun financialYearTitle(range: DateRange): String {
        val startYear = Calendar.getInstance().apply { timeInMillis = range.startMillis }.get(Calendar.YEAR)
        return "FY $startYear-${(startYear + 1).toString().takeLast(2)}"
    }

    private fun weekTitle(range: DateRange): String {
        return "${formatDate(range.startMillis)} - ${formatDate(range.endMillis - BusinessDates.DAY_MILLIS)}"
    }

    private fun formatMonth(millis: Long): String = SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(millis)

    private fun formatDate(millis: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(millis)

    private fun roundedDrawable(fill: Int, stroke: Int, radiusDp: Int): android.graphics.drawable.GradientDrawable {
        return android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }
    }

    private fun weightParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
    }

    private fun spacer(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(height))
    }

    private fun statusBarHeight(): Int {
        val resourceId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resourceId > 0) resources.getDimensionPixelSize(resourceId) else 0
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun List<RevenueLedgerEntry>.sumByType(type: String): Double = filter { it.type == type }.sumOf { it.amount }

    private data class PeriodBucket(val label: String, val range: DateRange)

    private data class PropertyChoice(
        val key: String,
        val label: String,
        val propertyRemoteId: String?,
        val includeAllProperties: Boolean
    )

    private data class RevenueBlockStats(
        val total: Double,
        val occupancyPercent: Int,
        val arr: Double,
        val occupiedNights: Int,
        val availableNights: Int,
        val entries: List<Pair<String, Double>>
    )

    private enum class ReportKind {
        REVENUE, OCCUPANCY, BALANCE
    }

    private data class SettlementBreakdown(
        val grossSales: Double = 0.0,
        val gstCollected: Double = 0.0,
        val netRevenue: Double = 0.0,
        val commission: Double = 0.0,
        val commissionGst: Double = 0.0,
        val sourceFees: Double = 0.0,
        val tcs: Double = 0.0,
        val tds: Double = 0.0,
        val expectedNetCollection: Double? = null
    ) {
        val netCollection: Double
            get() = expectedNetCollection
                ?: (grossSales - commission - commissionGst - sourceFees - tcs - tds)
                    .coerceAtLeast(0.0)

        fun scaled(factor: Double): SettlementBreakdown {
            return copy(
                grossSales = grossSales * factor,
                gstCollected = gstCollected * factor,
                netRevenue = netRevenue * factor,
                commission = commission * factor,
                commissionGst = commissionGst * factor,
                sourceFees = sourceFees * factor,
                tcs = tcs * factor,
                tds = tds * factor,
                expectedNetCollection = expectedNetCollection?.times(factor)
            )
        }

        operator fun plus(other: SettlementBreakdown): SettlementBreakdown {
            return SettlementBreakdown(
                grossSales = grossSales + other.grossSales,
                gstCollected = gstCollected + other.gstCollected,
                netRevenue = netRevenue + other.netRevenue,
                commission = commission + other.commission,
                commissionGst = commissionGst + other.commissionGst,
                sourceFees = sourceFees + other.sourceFees,
                tcs = tcs + other.tcs,
                tds = tds + other.tds,
                expectedNetCollection =
                    if (
                        expectedNetCollection != null &&
                        other.expectedNetCollection != null
                    ) {
                        expectedNetCollection + other.expectedNetCollection
                    } else {
                        null
                    }
            )
        }
    }
}

enum class ChartValueMode {
    MONEY, PERCENT
}

class LineTrendChartView(context: android.content.Context) : View(context) {
    private val entries = mutableListOf<Pair<String, Double>>()
    private var valueMode: ChartValueMode = ChartValueMode.MONEY
    private var verticalLabels: Boolean = false

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5A5F")
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#14FF5A5F")
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF1F2")
        strokeWidth = 1f
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(108, 108, 108)
        textSize = 21f
        textAlign = Paint.Align.RIGHT
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(82, 82, 82)
        textSize = 21f
        textAlign = Paint.Align.CENTER
    }

    fun setEntries(newEntries: List<Pair<String, Double>>, mode: ChartValueMode, xLabelsVertical: Boolean) {
        entries.clear()
        entries.addAll(newEntries)
        valueMode = mode
        verticalLabels = xLabelsVertical
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty()) return

        val left = 62f
        val top = 24f
        val right = width - 16f
        val bottom = height - if (verticalLabels) 92f else 42f
        val chartWidth = (right - left).coerceAtLeast(1f)
        val chartHeight = (bottom - top).coerceAtLeast(1f)
        val maxValue = niceAxisMax(entries.maxOf { it.second })

        repeat(4) { index ->
            val fraction = index / 3f
            val y = top + fraction * chartHeight
            val value = maxValue * (1f - fraction)
            canvas.drawLine(left, y, right, y, gridPaint)
            canvas.drawText(formatChartValue(value), left - 8f, y + 7f, axisPaint)
        }

        val points = entries.mapIndexed { index, item ->
            val x = if (entries.size == 1) left + chartWidth / 2f else left + index * (chartWidth / (entries.size - 1))
            val y = bottom - ((item.second / maxValue) * chartHeight).toFloat()
            x to y
        }

        val path = android.graphics.Path()
        points.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(point.first, point.second) else path.lineTo(point.first, point.second)
        }
        canvas.drawPath(path, linePaint)

        val fillPath = android.graphics.Path(path).apply {
            lineTo(points.last().first, bottom)
            lineTo(points.first().first, bottom)
            close()
        }
        canvas.drawPath(fillPath, fillPaint)

        val labelEvery = labelStep(entries.size)
        entries.forEachIndexed { index, item ->
            if (index % labelEvery == 0 || index == entries.lastIndex) {
                val x = if (entries.size == 1) left + chartWidth / 2f else left + index * (chartWidth / (entries.size - 1))
                if (verticalLabels) {
                    canvas.save()
                    canvas.rotate(-90f, x, height - 24f)
                    canvas.drawText(item.first, x, height - 24f, labelPaint)
                    canvas.restore()
                } else {
                    canvas.drawText(item.first, x, height - 10f, labelPaint)
                }
            }
        }
    }

    private fun labelStep(count: Int): Int = when {
        count <= 12 -> 1
        count <= 31 -> 5
        else -> ceil(count / 8.0).toInt()
    }

    private fun niceAxisMax(maxEntry: Double): Double {
        if (valueMode == ChartValueMode.PERCENT) return 100.0
        return niceMoneyAxisMax(maxEntry)
    }

    private fun formatChartValue(value: Double): String {
        return when (valueMode) {
            ChartValueMode.PERCENT -> "${value.roundToInt()}%"
            ChartValueMode.MONEY -> compactChartMoney(value)
        }
    }
}

class ComparisonLineChartView(context: android.content.Context) : View(context) {
    private val previous = mutableListOf<Pair<String, Double>>()
    private val current = mutableListOf<Pair<String, Double>>()
    private val previousPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB3B5")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }
    private val currentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5A5F")
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF1F2")
        strokeWidth = 1f
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(108, 108, 108)
        textSize = 21f
        textAlign = Paint.Align.RIGHT
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(82, 82, 82)
        textSize = 21f
        textAlign = Paint.Align.CENTER
    }

    fun setEntries(previousEntries: List<Pair<String, Double>>, currentEntries: List<Pair<String, Double>>) {
        previous.clear()
        previous.addAll(previousEntries)
        current.clear()
        current.addAll(currentEntries)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (current.isEmpty()) return
        val left = 62f
        val top = 24f
        val right = width - 16f
        val bottom = height - 74f
        val chartWidth = (right - left).coerceAtLeast(1f)
        val chartHeight = (bottom - top).coerceAtLeast(1f)
        val maxEntry = (current + previous).maxOfOrNull { it.second } ?: 0.0
        val maxValue = niceMoneyAxisMax(maxEntry)

        repeat(4) { index ->
            val fraction = index / 3f
            val y = top + fraction * chartHeight
            val value = maxValue * (1f - fraction)
            canvas.drawLine(left, y, right, y, gridPaint)
            canvas.drawText(compactChartMoney(value), left - 8f, y + 7f, axisPaint)
        }

        drawLine(canvas, previous, left, right, bottom, chartWidth, chartHeight, maxValue, previousPaint)
        drawLine(canvas, current, left, right, bottom, chartWidth, chartHeight, maxValue, currentPaint)

        current.forEachIndexed { index, item ->
            val x = if (current.size == 1) left + chartWidth / 2f else left + index * (chartWidth / (current.size - 1))
            canvas.save()
            canvas.rotate(-90f, x, height - 24f)
                    canvas.drawText(item.first, x, height - 24f, labelPaint)
            canvas.restore()
        }
    }

    private fun drawLine(
        canvas: Canvas,
        values: List<Pair<String, Double>>,
        left: Float,
        right: Float,
        bottom: Float,
        chartWidth: Float,
        chartHeight: Float,
        maxValue: Double,
        paint: Paint
    ) {
        if (values.isEmpty()) return
        val path = android.graphics.Path()
        values.forEachIndexed { index, item ->
            val x = if (values.size == 1) left + (right - left) / 2f else left + index * (chartWidth / (values.size - 1))
            val y = bottom - ((item.second / maxValue) * chartHeight).toFloat()
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, paint)
    }
}

private fun niceMoneyAxisMax(maxEntry: Double): Double {
    if (maxEntry <= 0.0) return 1.0
    val rawStep = maxEntry / 3.0
    val step = when {
        rawStep >= 100_000.0 -> ceil(rawStep / 100_000.0) * 100_000.0
        rawStep >= 10_000.0 -> ceil(rawStep / 10_000.0) * 10_000.0
        rawStep >= 1_000.0 -> ceil(rawStep / 1_000.0) * 1_000.0
        rawStep >= 100.0 -> ceil(rawStep / 100.0) * 100.0
        rawStep >= 10.0 -> ceil(rawStep / 10.0) * 10.0
        else -> ceil(rawStep).coerceAtLeast(1.0)
    }
    return (step * 3.0).coerceAtLeast(1.0)
}

private fun compactChartMoney(amount: Double): String {
    val value = amount.roundToInt()
    return when {
        value >= 100_000 -> compactDecimal(value / 100_000.0, "L")
        value >= 1_000 -> compactDecimal(value / 1_000.0, "K")
        else -> value.toString()
    }
}

private fun compactDecimal(value: Double, suffix: String): String {
    val rounded = (value * 10).roundToInt() / 10.0
    return if (rounded % 1.0 == 0.0) "${rounded.toInt()}$suffix" else String.format(Locale.getDefault(), "%.1f%s", rounded, suffix)
}




