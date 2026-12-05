package com.example.bookingregister.finance.pms

import android.app.DatePickerDialog
import android.app.Dialog
import android.widget.HorizontalScrollView
import com.example.bookingregister.finance.dev.FinanceSharedItemPicker
import com.example.bookingregister.finance.dev.FinanceSharedItemSelectionPolicy
import android.content.Intent
import android.widget.CheckBox
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextWatcher
import android.text.Editable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.finance.dev.FinanceDemoAccountingRulePolicy
import com.example.bookingregister.finance.dev.FinanceDemoAccountingRuleProposal
import com.example.bookingregister.finance.dev.FinanceActivityPolicy
import com.example.bookingregister.finance.dev.FinanceCatalogQualityRules
import com.example.bookingregister.finance.dev.FinanceCatalogQualityScreen
import com.example.bookingregister.finance.dev.FinanceQualityGroup
import com.example.bookingregister.finance.dev.FinanceQualityIssue
import com.example.bookingregister.finance.dev.FinanceQualityItem
import com.example.bookingregister.finance.dev.FinanceQualityType
import com.example.bookingregister.finance.dev.FinanceGlobalCatalogDefaults
import com.example.bookingregister.finance.dev.FinanceOrderItemSearch
import com.example.bookingregister.finance.dev.FinanceUi
import com.example.bookingregister.finance.dev.HotelPurchaseCategory
import com.example.bookingregister.finance.dev.HotelPurchaseCatalog
import com.example.bookingregister.finance.dev.HotelPurchaseItem
import com.example.bookingregister.finance.dev.HotelStockDepartmentPolicy
import com.example.bookingregister.finance.dev.FinancePurchaseUnitPolicy
import com.bookingregister.reporting.PmsReportSource
import com.bookingregister.reporting.RecordedBill
import com.bookingregister.reporting.RecordedLedger
import com.bookingregister.reporting.ReportingSample
import com.bookingregister.reporting.ReportingScreen
import com.google.android.material.button.MaterialButton
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Native Finance workspace, no second Activity, local ledger or duplicate catalog. */
internal class PmsFinanceWorkspace(
    private val host: AppCompatActivity,
    private val propertyLabel: String,
    private val store: PmsFinanceStore,
    private val writable: Boolean,
    initialSection: String,
    private val onSection: (String) -> Unit,
    private val chooseProperty: () -> Unit,
    private val verifyWrite: suspend () -> Unit,
    private val sessionValid: () -> Boolean,
    private val retry: () -> Unit,
    private val consolidated: (suspend ()->Pair<PmsReportSource,Map<String,Pair<PmsLedgerSnapshot,PmsPeopleSnapshot>>>)? = null,
    private val reportSource: PmsReportSource
) : LinearLayout(host) {
    private val teal = Color.parseColor("#006E3C")
    private val ink = Color.parseColor("#122337")
    private val muted = Color.parseColor("#64707E")
    private val amber = Color.parseColor("#C58443")
    private val red = Color.parseColor("#D36459")
    private val catalog by lazy { PmsFinanceCatalog(host.applicationContext) }
    private val views = col()
    private val nav = row()
    private val referenceHeader = row().apply {
        setPadding(dp(16), dp(8), dp(16), dp(7))
        setBackgroundColor(Color.WHITE)
        visibility = View.GONE
    }
    private val innerHeader = LinearLayout(host).apply { orientation = VERTICAL }
    private val innerFooter = LinearLayout(host).apply { orientation = VERTICAL }
    private val scroll = ScrollView(host).apply { isFillViewport=true }
    private val reportContent = LinearLayout(host).apply { orientation = VERTICAL; visibility = View.GONE }
    private val contentFrame=FrameLayout(host)
    private val addExpense = TextView(host).apply {
        text = "+"
        textSize = 30f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        elevation = dp(7).toFloat()
        background = GradientDrawable().apply {
            setColor(FinanceUi.green)
            cornerRadius = dp(50).toFloat()
        }
        visibility = View.GONE
        contentDescription = "Add Expense"
        setOnClickListener { snapshot?.let { expenseForm(it) } }
    }
    private val detailBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                section == "Manpower" && selectedEmployee != null -> selectedEmployee = null
                section == "Vendors" && statementVendor != null -> statementVendor = null
                section == mastersDestination -> { returnToFinanceSettings(); return }
                section == "Fixed costs" -> { navigate(backFromContracts); return }
                section == "Purchase" && purchaseMode == "Stock" -> {
                    leaveMonthlyStock()
                    return
                }
                section == "Purchase" && orderFilterOpen -> orderFilterOpen = false
                section == "Business health" -> {
                    if (financeReportScreen?.navigateBack() == true) return
                    if (bridgeMode) {
                        bridgeMode = false
                        auditMode = false
                        bridgeJob?.cancel()
                    } else if (allReports) {
                        allReports = false
                        consolidatedJob?.cancel()
                    } else {
                        navigate("Expenses")
                        return
                    }
                }
                duesOnly -> duesOnly = false
            }
            scroll.scrollTo(0, 0)
            render()
        }
    }
    private var selectedEmployee:String?=null
    private var employeeTab=0
    private var showPreviousContracts=false
    private var itemDialog:Dialog?=null
    private var orderFilterOpen=false
    private var allReports=false
    private var consolidatedJob:Job?=null
    private var consolidatedError:String?=null
    private var consolidatedData:Pair<PmsReportSource,Map<String,Pair<PmsLedgerSnapshot,PmsPeopleSnapshot>>>?=null
    private var people: PmsPeopleSnapshot? = null
    private var peopleLoading=false
    private var peopleError:String?=null
    private var salaryReviewNeeded=false
    private var peopleJob:Job?=null
    private var peopleMonth=YearMonth.now().minusMonths(1)
    private var peopleMode="Employees"
    private var attendanceEmployee:String?=null
    private var section = initialSection
    private var snapshot: PmsLedgerSnapshot? = null
    private var listeners: List<ListenerRegistration> = emptyList()
    private var dialog: AlertDialog? = null
    private var expenseEntryDialog: AlertDialog? = null
    private var expenseEditor: PmsExpenseEditor? = null
    private val payeePaymentDialog = PmsPayeePaymentDialog(
        host, valid = { writable && isAttachedToWindow && sessionValid() }, verifyWrite = verifyWrite
    )
    private var writeJob: Job? = null
    private var syncError = false
    private var month = YearMonth.now()
    private var statementVendor: String? = null
    private var backFromContracts = "Expenses"
    private var financeReportScreen: ReportingScreen? = null
    private var vendorCsvLauncher: ActivityResultLauncher<String>? = null
    private var vendorCsvContents: String? = null
    private var periodMode = "Month"
    private var financialStart = currentFinancialStart()
    private var purchaseOrders:List<PmsPurchaseOrder>?=null
    private var purchaseError=false
    private var catalogJob:Job?=null
    private var catalogDefaultsReady=false
    private var catalogDefaultsError:String?=null
    private var purchaseMode="Orders"
    private var orderFilter="Pending delivery"
    private var duesOnly=false
    private var taxMode=false
    private var bridgeMode=false
    private var auditMode=false
    private var auditEvidence:PmsAuditEvidence?=null
    private var auditTax:List<PmsTaxDocument>?=null
    private var bridgeMonth=YearMonth.now().minusMonths(1)
    private var bridgeAssignments:PmsBridgeAssignments?=null
    private var bridgeStock:PmsStockValuation?=null
    private var bridgeStockError:String?=null
    private var bridgeError:String?=null
    private var bridgeLoading=false
    private var bridgeJob:Job?=null
    private var taxMonth=YearMonth.now()
    private var taxDocs:List<PmsTaxDocument>?=null
    private var taxHistory:PmsTaxHistory?=null
    private var taxSelected:PmsTaxDocument?=null
    private var taxLoading=false
    private var taxError:String?=null
    private var taxJob:Job?=null
    private var stockMonth=YearMonth.now()
    private var stockPreview:PmsStockPreview?=null
    private var showStockCost=false
    private var stockCost:PmsStockValuation?=null
    private var stockCostError:String?=null
    private var stockJob:Job?=null
    private var stockDraftJob: Job? = null
    private var stockDraftDirty = false
    private var stockDraftContinuation: (() -> Unit)? = null
    private data class StockDraftSubmission(val operationId: String, val fields: Map<String, Any>, val input: Map<String, String>)
    private var stockDraftSubmission: StockDraftSubmission? = null
    private var stockLoading=false
    private var stockError:String?=null
    private var stockRevision:Long?=null
    private var stockStatus:TextView?=null
    private var stockDept="All departments"
    private var stockSearch = ""
    private val countTexts=mutableMapOf<String,String>()
    private var customFrom = month.atDay(1)
    private var customTo = LocalDate.now()
    private val format = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.WHITE)
        scroll.addView(views, FrameLayout.LayoutParams(-1,-2))
        contentFrame.addView(scroll,FrameLayout.LayoutParams(-1,-1))
        contentFrame.addView(reportContent, FrameLayout.LayoutParams(-1, -1))
        contentFrame.addView(addExpense, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(18)
            bottomMargin = dp(18)
        })
        addView(referenceHeader, LinearLayout.LayoutParams(-1, -2))
        addView(innerHeader, LinearLayout.LayoutParams(-1, -2))
        addView(contentFrame, LinearLayout.LayoutParams(-1,0,1f))
        addView(innerFooter, LinearLayout.LayoutParams(-1, -2))
        addView(nav, LinearLayout.LayoutParams(-1,-2))
        renderNav()
        render()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        vendorCsvLauncher = host.activityResultRegistry.register(
            "finance-vendor-csv:${UUID.randomUUID()}", ActivityResultContracts.CreateDocument("text/csv")
        ) { uri ->
            val contents = vendorCsvContents
            vendorCsvContents = null
            if (uri != null && contents != null && isAttachedToWindow && sessionValid()) {
                val message = runCatching {
                    checkNotNull(host.contentResolver.openOutputStream(uri)).use { stream ->
                        stream.write(contents.toByteArray(Charsets.UTF_8))
                    }
                    "Vendor statement saved"
                }.getOrElse { "Download failed: ${it.message.orEmpty()}" }
                Toast.makeText(host, message, Toast.LENGTH_SHORT).show()
            }
        }
        host.onBackPressedDispatcher.addCallback(host, detailBack)
        listeners = store.observe { data, error ->
            if (!isAttachedToWindow) return@observe
            snapshot = data.takeIf { sessionValid() }
            syncError = error || !sessionValid()
            if (syncError) {
                dialog?.dismiss()
                expenseEntryDialog?.dismiss()
                itemDialog?.dismiss()
                payeePaymentDialog.dismiss()
            }
            snapshot?.let { expenseEditor?.refreshSuppliers(it) }
            if (section != "Catalog" && (syncError || !(section=="Purchase" && purchaseMode=="Stock" && stockPreview!=null))) render()
        }
        loadCatalogDefaults()
        if(section in listOf("Expenses","Vendors","Manpower","Fixed costs","Business health"))loadPeople()
        listeners += store.observePurchasing({ orders,error ->
            if(!isAttachedToWindow)return@observePurchasing
            purchaseOrders=orders.takeIf { sessionValid() };purchaseError=error
            if((section=="Purchase"&&purchaseMode=="Orders")||section=="Expenses")render()
        }, { revision ->
            if(!isAttachedToWindow)return@observePurchasing
            stockRevision=revision
            val preview=stockPreview
            if(!sessionValid()){render();return@observePurchasing}
            if(preview!=null&&!preview.closed&&section=="Purchase"&&purchaseMode=="Stock"){
                if(preview.revision!=revision)stockStatus?.text="Stock changed · Refresh before saving"
                else if(preview.openingReady && !stockDraftDirty && stockDraftJob?.isActive != true) {
                    stockStatus?.text = stockDraftStatus()
                }
            }
        })
    }
    override fun onDetachedFromWindow() {
        payeePaymentDialog.dismiss()
        vendorCsvLauncher?.unregister()
        vendorCsvLauncher = null
        vendorCsvContents = null
        detailBack.remove()
        listeners.forEach { it.remove() }
        listeners = emptyList()
        writeJob?.cancel()
        stockJob?.cancel()
        stockDraftJob?.cancel()
        stockDraftContinuation = null
        peopleJob?.cancel();taxJob?.cancel();bridgeJob?.cancel();catalogJob?.cancel();consolidatedJob?.cancel()
        people=null
        dialog?.dismiss();itemDialog?.dismiss();itemDialog=null
        expenseEntryDialog?.dismiss()
        dialog = null
        financeReportScreen = null
        snapshot = null
        super.onDetachedFromWindow()
    }

    private var mastersDestination: String? = null

    private fun navigate(name:String, fromMasters: Boolean = false) {
        if (section == "Purchase" && purchaseMode == "Stock" && (stockDraftDirty || stockDraftJob?.isActive == true)) {
            afterStockDraftSaved { navigate(name, fromMasters) }
            return
        }
        mastersDestination = name.takeIf { fromMasters }
        if (name == "Fixed costs") backFromContracts = section
        consolidatedJob?.cancel();allReports=false;consolidatedData=null;consolidatedError=null
        section=name;statementVendor=null;selectedEmployee=null;attendanceEmployee=null;peopleMode="Employees";duesOnly=false
        taxMode=false;taxJob?.cancel();bridgeMode=false;auditMode=false;bridgeJob?.cancel()
        if(name=="Purchase"){purchaseMode="Orders";orderFilterOpen=false}
        onSection(name);renderNav();scroll.scrollTo(0,0)
        if(name in listOf("Catalog","Expenses","Purchase"))loadCatalogDefaults()
        if(name in listOf("Expenses","Vendors","Manpower","Fixed costs","Business health")&&people==null)loadPeople() else render()
    }
    private fun renderNav() {
        nav.removeAllViews()
        nav.setPadding(dp(4), dp(4), dp(4), dp(4))
        nav.setBackgroundColor(FinanceUi.surface)
        val sections = listOf("Expenses", "Purchase", "Vendors", "Manpower", "Business health")
        val symbols = listOf("▤", "♧", "▣", "♙", "▥")
        sections.forEachIndexed { index, name ->
            val title = if (name == "Business health") "Reports" else name
            val selected = (section == name && !duesOnly) || (name == "Expenses" && section in listOf("Catalog", "Fixed costs"))
            val color = if (selected) FinanceUi.green else FinanceUi.ink
            nav.addView(LinearLayout(host).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(1), dp(3), dp(1), dp(3))
                background = GradientDrawable().apply {
                    setColor(if (selected) FinanceUi.mint else Color.TRANSPARENT)
                    cornerRadius = dp(12).toFloat()
                }
                addView(financeTabLabel(symbols[index], 22f, color, bold = true))
                addView(financeTabLabel(title, 11f, color, bold = selected).apply { maxLines = 1 })
                contentDescription = title
                isFocusable = true
                setOnClickListener { if (section != name || duesOnly) navigate(name) }
            }, LinearLayout.LayoutParams(0, dp(54), 1f))
        }
    }

    private fun financeTabLabel(value: String, size: Float, color: Int, bold: Boolean) =
        TextView(host).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(-2, -2)
        }
    private val expenseStatusOptions = listOf("All", "Not paid", "Partially paid", "Paid")
    private var expenseStatus = expenseStatusOptions.first()

    private fun financeMenu(anchor: View) {
        val popup = PopupMenu(host, anchor)
        val actions = mutableMapOf<Int, () -> Unit>()
        fun option(id: Int, title: String, action: () -> Unit) {
            popup.menu.add(0, id, id, title)
            actions[id] = action
        }
        if (section == "Expenses" && !taxMode) {
            expenseStatusOptions.forEachIndexed { index, status ->
                option(index, if (index == 0) "All Expenses" else status) {
                    expenseStatus = status
                    render()
                }
                popup.menu.findItem(index).apply {
                    isCheckable = true
                    isChecked = expenseStatus == status
                }
            }
        }
        option(100, "Accounting Standards & Tax Rules", ::accountingRuleHistory)
        option(101, "Masters and settings", ::showFinanceSettings)
        option(102, "Accounting review / CA records") {
            navigate("Business health")
            bridgeMode = true
            auditMode = true
            render()
        }
        option(103, "Sample reports (demo)") {
            val sample = ReportingSample.make()
            itemDialog = ReportingScreen(host, ReportingScreen.Snapshot(
                sample.days, sample.expenses, sample.properties, sample = true
            )).show()
        }
        option(104, "Fixed costs") { navigate("Fixed costs") }
        option(105, "Tax evidence register") {
            navigate("Expenses")
            taxMode = true
            taxMonth = month
            taxSelected = null
            loadTaxEvidence()
        }
        option(106, "Refresh accounts", retry)
        option(107, "Select finance property · $propertyLabel", chooseProperty)
        option(108, "Back to Booking") { host.onBackPressedDispatcher.onBackPressed() }
        option(109, "Departmental profitability review") {
            navigate("Business health")
            bridgeMode = true
            auditMode = false
            loadProfitBridge()
        }
        popup.setOnMenuItemClickListener { item ->
            if (!sessionValid()) false else actions[item.itemId]?.let { it(); true } ?: false
        }
        popup.show()
    }

    private fun showFinanceSettings() {
        if (!sessionValid()) return
        val masterData = listOf(
            PmsFinanceSettings.Option("Global Catalog", "18 accounting categories · 175 expense types · Item groups") {
                navigate("Catalog", fromMasters = true)
            },
            PmsFinanceSettings.Option("Vendor Master", "Create or update suppliers, landlords and service providers") {
                navigate("Vendors", fromMasters = true)
            },
            PmsFinanceSettings.Option("Employee Master", "Add staff · Department · Monthly salary · Paid-rest policy") {
                navigate("Manpower", fromMasters = true)
            }
        )
        val configuration = listOf(
            PmsFinanceSettings.Option("Recurring Expenses", "Rent, contracts and other monthly obligations") {
                navigate("Fixed costs", fromMasters = true)
            },
            PmsFinanceSettings.Option("Departments & Properties", "Current department list and selected property") {
                if (sessionValid()) {
                    val departments = FinanceGlobalCatalogDefaults.departments.joinToString("\n") { "• $it" }
                    dialog = AlertDialog.Builder(host).setTitle("Departments & Properties")
                        .setMessage("$propertyLabel\n\nDepartment options currently available:\n\n$departments")
                        .setPositiveButton("Close") { _, _ -> showFinanceSettings() }.show()
                }
            }
        )
        itemDialog = PmsFinanceSettings(host).show(masterData, configuration)
    }

    private fun returnToFinanceSettings() {
        navigate("Expenses")
        showFinanceSettings()
    }

    private fun matchesExpenseStatus(amount: Long, due: Long): Boolean =
        expenseStatus == "All" || FinanceActivityPolicy.status(amount, due) == expenseStatus

    private fun loadPeople() {
        if(!isAttachedToWindow||!sessionValid()||peopleLoading)return
        peopleLoading=true;people=null;peopleError=null;salaryReviewNeeded=false;render()
        peopleJob=host.lifecycleScope.launch {
            try {
                if(writable){
                    verifyWrite()
                    var more=true
                    var batches=0
                    while(more && batches<26 && isAttachedToWindow && sessionValid()){
                        val response=store.people("SYNC_RECURRING",UUID.randomUUID().toString()) as? Map<*,*>
                            ?: error("Recurring issue response unavailable")
                        more=response["more"] as? Boolean ?: error("Recurring issue response invalid")
                        batches++
                    }
                    check(!more){"Recurring expense issue incomplete; refresh accounts"}
                    more=true;batches=0
                    while(more&&batches<51&&isAttachedToWindow&&sessionValid()){
                        val response=store.people("SYNC_SALARY",UUID.randomUUID().toString()) as? Map<*,*>
                            ?: error("Salary issue response unavailable")
                        if((response["review"] as? Number)?.toInt()?.let{it>0}==true)salaryReviewNeeded=true
                        more=response["more"] as? Boolean ?: error("Salary issue response invalid")
                        batches++
                    }
                    check(!more){"Salary issue incomplete; refresh accounts"}
                }
                val result=PmsPeopleSnapshot.decode(store.people("LIST",null))
                if(isAttachedToWindow&&sessionValid())people=result
            } catch(e:Exception) {
                if(e is CancellationException)throw e
                peopleError=e.message?.take(150) ?: "Finance sync failed"
            } finally {
                peopleLoading=false
                if(isAttachedToWindow&&sessionValid())render()
            }
        }
    }
    private fun render() {
        val valid = sessionValid()
        financeReportScreen = null
        val detail = valid && ((section == "Manpower" && selectedEmployee != null) ||
            (section == "Vendors" && statementVendor != null) ||
            (section == "Purchase" && (purchaseMode == "Stock" || orderFilterOpen)) ||
            section == "Fixed costs" || (section == "Expenses" && duesOnly))
        detailBack.isEnabled = detail || valid && (section == "Business health" || section == mastersDestination)
        nav.visibility = if (detail && section != "Vendors" && !duesOnly) View.GONE else View.VISIBLE
        renderNav()
        views.removeAllViews()
        scroll.visibility = View.VISIBLE
        reportContent.removeAllViews()
        reportContent.visibility = View.GONE
        referenceHeader.removeAllViews()
        innerHeader.removeAllViews()
        innerFooter.removeAllViews()
        setBackgroundColor(Color.WHITE)
        innerHeader.setPadding(0, 0, 0, 0)
        innerFooter.setPadding(0, 0, 0, 0)
        val referenceTitle = when {
            duesOnly -> "Payments & Dues"
            section == "Vendors" -> "Vendors"
            section == "Expenses" && !taxMode -> "Expenses"
            !detail && section == "Purchase" -> "Purchasing"
            !detail && section == "Manpower" -> "Manpower"
            section == "Business health" -> "Reports"
            section == "Catalog" && section == mastersDestination -> "Global Catalog"
            else -> null
        }
        val showReferenceHeader = valid && referenceTitle != null
        referenceHeader.visibility = if (showReferenceHeader) View.VISIBLE else View.GONE
        if (showReferenceHeader) {
            val catalogFromSettings = section == "Catalog" && section == mastersDestination
            if (duesOnly || catalogFromSettings) referenceHeader.addView(financeTabLabel("‹", 26f, ink, bold = true).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                contentDescription = "Back"
                setOnClickListener { if (catalogFromSettings) returnToFinanceSettings() else { duesOnly = false; render() } }
            }, LinearLayout.LayoutParams(dp(38), dp(42)))
            val title = checkNotNull(referenceTitle)
            referenceHeader.addView(financeTabLabel(title, 21f, ink, bold = true).apply {
                isSingleLine = true
                gravity = Gravity.START
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (section == "Expenses" && !duesOnly) {
                referenceHeader.addView(financeTabLabel("⋮", 25f, ink, bold = true).apply {
                    contentDescription = "Finance settings"
                    setOnClickListener(::financeMenu)
                }, LinearLayout.LayoutParams(dp(34), dp(42)))
            }
        }
        val horizontalPadding = dp(when (referenceTitle) {
            "Purchasing" -> 17
            null -> when {
                section == "Manpower" && selectedEmployee != null -> 16
                section == "Purchase" && purchaseMode == "Stock" -> 12
                else -> 8
            }
            else -> 14
        })
        views.setPadding(horizontalPadding, dp(if (showReferenceHeader) 4 else 6), horizontalPadding,
            dp(if (showReferenceHeader) 12 else 8))
        addExpense.visibility=if(section=="Expenses"&&writable&&snapshot!=null&&sessionValid()&&!taxMode&&!duesOnly)View.VISIBLE else View.GONE
        if (addExpense.visibility == View.VISIBLE) views.setPadding(views.paddingLeft, views.paddingTop, views.paddingRight, dp(78))
        if (!valid) {
            views.addView(card().apply { addView(label("Finance access expired", 16f)); addView(button("Reconnect") { retry() }) })
            return
        }
        if(!showReferenceHeader&&!(section=="Manpower"&&selectedEmployee!=null)&&section!="Fixed costs"&&!(section=="Purchase"&&detail))views.addView(row().apply{
            addView(label(when(section){"Business health"->"Reports";"Purchase"->"Purchasing";else->section},24f,true),LinearLayout.LayoutParams(0,-2,1f))
            addView(label("⋮",24f,true,teal).apply{minimumWidth=dp(44);gravity=Gravity.CENTER;contentDescription="Finance settings";setOnClickListener(::financeMenu)})
        })
        if (section == "Catalog") { renderCatalog(); return }
        val data = snapshot
        if (data == null) {
            views.addView(card().apply {
                addView(label(if (syncError) "Finance sync unavailable" else "Syncing Finance…", 15f))
                if (syncError) addView(button("Retry") { retry() })
            })
            return
        }
        if(salaryReviewNeeded&&section in listOf("Expenses","Manpower","Business health"))views.addView(label("Some scheduled salaries need review before issue.",13f,true,amber))
        when(section){
            "Manpower","Fixed costs","Business health" -> {
                val p=people
                if(p==null)views.addView(card().apply {
                    addView(label(if(peopleLoading)"Syncing property accounts…" else peopleError?:"Load property accounts",15f))
                    if(!peopleLoading)addView(button("Refresh"){loadPeople()})
                }) else if(section=="Business health")renderBusiness(data,p) else renderPeople(p)
            }
            "Vendors" -> renderVendors(data)
            "Purchase" -> if(purchaseMode=="Stock")renderStock() else renderPurchases(data)
            else -> renderExpenses(data)
        }
    }

    private fun peopleAction(action:String,fields:Map<String,Any?>):suspend ()->Unit {
        val op=UUID.randomUUID().toString()
        return { store.people(action,op,fields);loadPeople() }
    }

    private fun monthSelector(value:YearMonth,change:(YearMonth)->Unit)=row().apply {
        addView(button("‹",false){change(value.minusMonths(1))})
        addView(label(value.toString(),17f,true).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(0,-2,1f))
        addView(button("›",false){change(value.plusMonths(1).coerceAtMost(YearMonth.now()))})
    }

    private fun renderPeople(p:PmsPeopleSnapshot) {
        val staff=section=="Manpower"
        if(!staff){renderContracts(p);return}
        if(staff&&selectedEmployee!=null&&peopleMode=="Employees"){
            val employee=p.employees.firstOrNull{it.id==selectedEmployee}
            if(employee!=null){renderEmployee(p,employee);return}
            selectedEmployee=null
        }
        if(staff&&peopleMode=="Employees"&&selectedEmployee==null){
            val directory = LinearLayout(host).apply { orientation = VERTICAL }
            views.addView(directory)
            PmsManpowerDirectory(host, p.employees, writable, onAdd = { employeeForm(null) },
                onEdit = { editStaff(it) }, onOpen = { openEmployeeProfile(it) }).render(directory)
            views.addView(row().apply{
                listOf("Salary ledger","Advances").forEach{mode->addView(button(mode,false){peopleMode=mode;render()},LinearLayout.LayoutParams(0,-2,1f))}
            })
            return
        }
        views.addView(card().apply {
            if(staff)addView(button("‹ Staff directory",false){peopleMode="Employees";selectedEmployee=null;attendanceEmployee=null;render()})
            addView(label(if(staff)"Manpower & salary" else "Fixed recurring expenses",19f,true))
            addView(monthSelector(peopleMonth){peopleMonth=it;render()})
            addView(button("Refresh accounts",false){loadPeople()})
            if(staff){
                val tabs=row()
                listOf("Employees","Salary ledger","Advances").forEach { t->tabs.addView(button(t,peopleMode==t){peopleMode=t;render()},LinearLayout.LayoutParams(0,-2,1f)) }
                addView(tabs)
                if(writable&&peopleMode=="Employees")addView(button("+ Add employee"){employeeForm(null)})
            }else if(writable)addView(button("+ Add recurring expense"){contractForm(null)})
        })
        if(staff&&peopleMode=="Advances"){
            for(a in p.advances.sortedByDescending{it.date})views.addView(card().apply {
                addView(label(a.name+" · "+money(a.amount),16f,true));addView(label("${a.date} · ${a.method} · Unallocated ${money(a.available)}",13f))
            })
            if(p.advances.isEmpty())views.addView(label("No advances recorded",14f,color=muted))
            return
        }
        if(staff&&peopleMode=="Employees"){
            for(e in p.employees.filter{it.id==selectedEmployee}.sortedBy{it.name.lowercase()})views.addView(card().apply {
                val term=e.term(peopleMonth)
                addView(label(e.name,18f,true));addView(label("${e.role} · ${e.department} · Joined ${e.joined}",13f))
                if(e.exit!=null)addView(label("Last working day ${e.exit}",13f))
                if(e.exitReview!=null)addView(label("Approved company exit benefit · ${e.exitReview.companyDays} days · ${money(e.exitReview.companyAmount)}",13f,true))
                
                if(term!=null)addView(label("Monthly salary ${money(term.monthly)} · Pay day ${term.payDay} · Credits ${term.rest}",14f))
                if(writable){
                    addView(button("Staff actions  ⋮",false){
                        val actions=mutableListOf<Pair<String,()->Unit>>()
                        if(e.exitReview==null)actions.add("Review final settlement" to {exitReviewForm(e,p)})
                        if(e.exit==null){actions.add("Revise salary terms" to {employeeForm(e)});actions.add("Record last working day" to {exitForm(e)})}
                        actions.add("Record salary advance" to {advanceForm(e)});actions.add("Add bonus" to {bonusForm(e)})
                        AlertDialog.Builder(host).setTitle(e.name).setItems(actions.map{it.first}.toTypedArray()){_,i->actions[i].second()}.show()
                    })
                    if(term!=null&&p.charges.none{it.sourceId==e.id&&it.period==peopleMonth&&it.kind=="SALARY"}){
                        val draft=p.salaryDrafts.firstOrNull{it.sourceId==e.id&&it.period==peopleMonth}
                        if(draft!=null)addView(label("Unissued salary draft · ${money(draft.gross)}",13f,true))
                        addView(button(if(draft==null)"Prepare salary draft" else "Review / revise salary draft"){salaryForm(e,term)})
                        if(draft!=null)addView(button("Issue saved salary bill",false){salaryForm(e,term,true)})
                    }
                }
                val issued=p.charges.filter{it.sourceId==e.id}
                p.bonuses.filter{it.sourceId==e.id&&it.period==peopleMonth}.forEach{b->
                    addView(label("${b.date} · ${b.title} · ${money(b.amount)}"+if(b.active)"" else " · Cancelled",13f))
                    if(writable&&b.active&&issued.none{it.period==b.period})addView(button("Cancel bonus",false){voidBonusForm(b)})
                }
                val due=issued.sumOf{it.due}
                addView(label("Outstanding salary ${money(due)}",14f,true))
                val bank=FinanceLeaveBankPolicy.balance(p.leaveMonths(e))
                addView(label("Company leave bank · unused ${bank.unused} · unresolved ${bank.unresolvedExtra} days",13f))
                addView(label("Only complete attendance months count; statutory leave is separate.",12f,color=muted))
                addView(button(if(attendanceEmployee==e.id)"Hide attendance" else "Attendance",false){
                    attendanceEmployee=if(attendanceEmployee==e.id)null else e.id;render()
                })
                if(attendanceEmployee==e.id)attendanceCalendar(this,e,p)
                addView(button("Employee statement",false){personStatement(p,e.id,e.name)})
            })
        }
        if(!staff){
            for(c in p.contracts.sortedBy{it.name.lowercase()})views.addView(card().apply{
                val t=c.term(peopleMonth)
                addView(label(c.name,17f,true));addView(label(catalog.expense.findType(c.typeCode)?.second?.name ?: c.typeCode,13f))
                if(t!=null)addView(label("${money(t.amount)} / month · Due day ${t.day} · ${t.mode}",14f))
                if(c.lastMonth!=null)addView(label("Ends after ${c.lastMonth}",13f))
                if(writable){if(c.lastMonth==null){
                    addView(button("Revise future terms",false){contractForm(c)})
                    addView(button("End recurring expense",false){contractEnd(c)})
                }
                    if(t!=null&&p.charges.none{it.sourceId==c.id&&it.period==peopleMonth})addView(button("Issue monthly expense"){fixedIssue(c,t)})}
                addView(button("Expense statement",false){personStatement(p,c.id,c.name)})
            })
        }
        if(!staff||peopleMode=="Salary ledger"){
            val charges=p.charges.filter { (if(staff)it.kind in listOf("SALARY","EXIT_BENEFIT") else it.kind in listOf("FIXED","LEASE_TAX"))&&it.period==peopleMonth }
            views.addView(card().apply {
                addView(label("Issued ${money(charges.sumOf{it.gross})}",18f,true))
                addView(label("Outstanding ${money(charges.sumOf{it.due+it.governmentDue})}",15f,true,red))
            })
            for(c in charges.sortedBy{it.name.lowercase()}) views.addView(card().apply {
                addView(label(c.name+(if(c.isTax)" · ${c.taxMode}" else "")+" · "+money(c.gross),17f,true))
                addView(label("Payee due ${money(c.due)} · Settled ${money(c.paid)}",14f))
                if(c.allocated>0)addView(label("Advance applied ${money(c.allocated)}",13f))
                if(c.government>0)addView(label("RCM due ${money(c.governmentDue)}",14f,true))
                if(writable&&c.due>0)addView(button(if(c.isTax)"Record landlord GST payment" else "Record payment"){peoplePayment(c,false)})
                if(writable&&c.governmentDue>0)addView(button("Record RCM payment",false){peoplePayment(c,true)})
            })
        }
    }

    private fun simpleLine(parent:LinearLayout,left:String,right:String,color:Int=ink){
        parent.addView(row().apply{
            setPadding(0,dp(7),0,dp(7))
            addView(label(left,14f),LinearLayout.LayoutParams(0,-2,1f))
            addView(label(right,14f,true,color))
        })
    }

    private fun openEmployeeProfile(employee: PmsPerson, tab: Int = 0) {
        if (section != "Manpower") navigate("Manpower")
        selectedEmployee = employee.id
        peopleMode = "Employees"
        employeeTab = tab
        peopleMonth = YearMonth.now().coerceAtLeast(YearMonth.from(employee.joined))
        employee.exit?.let { peopleMonth = minOf(peopleMonth, YearMonth.from(it)) }
        scroll.scrollTo(0, 0)
        render()
    }
    private fun rule(parent:LinearLayout){parent.addView(View(host).apply{setBackgroundColor(0xFFE2E8EB.toInt())},LinearLayout.LayoutParams(-1,dp(1)))}

    private fun gap(parent: LinearLayout, height: Int) =
        parent.addView(View(host), LinearLayout.LayoutParams(1, dp(height)))

    private fun staffLink(title: String, color: Int = teal, click: () -> Unit) =
        FinanceUi.label(host, title, 13f, true, color).apply {
            minimumHeight = dp(36)
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            setOnClickListener { click() }
        }

    private fun staffForm() = LinearLayout(host).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(10))
    }

    private fun staffField(form: LinearLayout, caption: String, control: View) {
        form.addView(FinanceUi.label(host, caption, 12f, true, muted))
        gap(form, 4)
        form.addView(control, LinearLayout.LayoutParams(-1, -2))
        gap(form, 10)
    }
    private fun displayStaffDepartment(name:String)=when(name.trim().lowercase(Locale.ROOT)){
        "administration"->"Management"
        "marketing","marketing & sales","sales & marketing"->"Marketing and Sales"
        else->name
    }
    private fun staffPalette(name:String):Pair<Int,Int> = when(name.trim().lowercase(Locale.ROOT)){
        "management","administration"->0xFF214A9B.toInt() to 0xFFEAF1FF.toInt()
        "kitchen"->0xFF9C510E.toInt() to 0xFFFFF1E1.toInt()
        "housekeeping"->0xFF07786C.toInt() to 0xFFE6F7F2.toInt()
        "marketing and sales","marketing","sales"->0xFF6F42A3.toInt() to 0xFFF3ECFF.toInt()
        "front office","reception"->0xFF1C718C.toInt() to 0xFFE7F5FB.toInt()
        else->0xFF43566F.toInt() to 0xFFF0F3F8.toInt()
    }
    private fun selectStaffMonth(first:YearMonth,last:YearMonth){
        val input=edit("YYYY-MM",peopleMonth.toString(),7)
        val d=AlertDialog.Builder(host).setTitle("Payroll month").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Open",null).create()
        d.setOnShowListener{d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            try{
                val target=YearMonth.parse(input.text.toString().trim())
                require(target in first..last){"Choose an employment month from $first to $last"}
                peopleMonth=target;d.dismiss();render()
            }catch(e:Exception){input.error=e.message?:"Use YYYY-MM"}
        }}
        d.show()
    }
    private fun renderEmployee(p:PmsPeopleSnapshot,e:PmsPerson){
        val first=YearMonth.from(e.joined)
        val last=minOf(YearMonth.now(),e.exit?.let{YearMonth.from(it)}?:YearMonth.now())
        val term=e.term(peopleMonth)
        innerHeader.addView(row().apply {
            setPadding(dp(14), dp(10), dp(15), dp(9))
            addView(financeTabLabel("‹", 28f, ink, false).apply {
                contentDescription = "Back"
                setOnClickListener { selectedEmployee = null; scroll.scrollTo(0, 0); render() }
            }, LinearLayout.LayoutParams(dp(35), dp(43)))
            addView(FinanceUi.label(host, "Salary", 20f, true), LinearLayout.LayoutParams(0, -2, 1f))
            if (writable) addView(FinanceUi.label(host, "Edit Staff", 13f, true, teal).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { editStaff(e) }
            })
        })
        views.addView(row().apply{
            addView(LinearLayout(host).apply {
                orientation = VERTICAL
                addView(FinanceUi.label(host, e.name, 18f, true))
                addView(FinanceUi.label(host, e.role.ifBlank { displayStaffDepartment(e.department) }, 13f, color = muted).apply {
                    if (writable) setOnClickListener { editStaff(e, designationOnly = true) }
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(LinearLayout(host).apply {
                orientation = VERTICAL
                gravity = Gravity.END
                addView(FinanceUi.label(host, term?.let { money(it.monthly) + "/Month" } ?: "—", 15f, true))
                addView(FinanceUi.label(host, displayStaffDepartment(e.department), 12f, true, staffPalette(e.department).first))
            })
        })
        views.addView(View(host), LinearLayout.LayoutParams(1, dp(11)))
        views.addView(row().apply{
            addView(label("‹",24f,true,if(peopleMonth>first)ink else 0xFFC3C5C8.toInt()).apply{gravity=Gravity.CENTER;setOnClickListener{if(peopleMonth>first){peopleMonth=peopleMonth.minusMonths(1);render()}}},LinearLayout.LayoutParams(dp(46),dp(43)))
            addView(label(peopleMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy",Locale.ENGLISH))+"  ⌄",17f,true).apply{gravity=Gravity.CENTER;setOnClickListener{selectStaffMonth(first,last)}},LinearLayout.LayoutParams(0,dp(43),1f))
            addView(label("›",24f,true,if(peopleMonth<last)ink else 0xFFC3C5C8.toInt()).apply{gravity=Gravity.CENTER;setOnClickListener{if(peopleMonth<last){peopleMonth=peopleMonth.plusMonths(1);render()}}},LinearLayout.LayoutParams(dp(46),dp(43)))
        })
        rule(views)
        views.addView(View(host), LinearLayout.LayoutParams(1, dp(6)))
        views.addView(HorizontalScrollView(host).apply{
            isHorizontalScrollBarEnabled=false
            addView(row().apply{
                listOf("Attendance","Advance","Bonus","Earned Leaves","Salary Slip").forEachIndexed{i,name->
                    addView(LinearLayout(host).apply{
                        orientation=VERTICAL
                        gravity=Gravity.CENTER
                        addView(FinanceUi.label(host,name,13f,employeeTab==i,if(employeeTab==i)teal else muted).apply{gravity=Gravity.CENTER;setPadding(dp(8),dp(10),dp(8),dp(12))})
                        addView(View(host).apply{setBackgroundColor(if(employeeTab==i)teal else Color.TRANSPARENT)},LinearLayout.LayoutParams(-1,dp(3)))
                        setOnClickListener{employeeTab=i;render()}
                    },LinearLayout.LayoutParams(dp(if(i==3)120 else 105),-2))
                }
            })
            post { scrollTo(dp(if (employeeTab > 3) employeeTab * 105 + 15 else employeeTab * 105), 0) }
        })
        views.addView(View(host), LinearLayout.LayoutParams(1, dp(17)))
        val issued=p.charges.firstOrNull{it.sourceId==e.id&&it.period==peopleMonth&&it.kind=="SALARY"}
        when(employeeTab){
            0->attendanceCalendar(views,e,p)
            1->{
                views.addView(row().apply {
                    addView(FinanceUi.label(host, "Advances · $peopleMonth", 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
                    if (writable) addView(staffLink("+ Add") { advanceForm(e) })
                })
                gap(views, 10)
                rule(views)
                val current=p.advances.filter{it.sourceId==e.id&&YearMonth.from(it.date)==peopleMonth}.sortedByDescending{it.date}
                if (current.isEmpty()) views.addView(FinanceUi.label(host, "No advance recorded for this month.", 13f, color = muted).apply {
                    setPadding(0, dp(15), 0, dp(15))
                })
                current.forEach{a->
                    simpleLine(views,a.date.toString()+(if(a.reversedOn!=null)" · Reversed" else ""),money(a.amount))
                    if(writable&&a.reversedOn==null&&a.amount==a.available)views.addView(staffLink("Correct entry") {peopleReversal(e.id,null,a.id)})
                }
                rule(views);gap(views,11);simpleLine(views,"Total advance in month",money(current.filter{it.reversedOn==null}.sumOf{it.amount}))
                val carry=p.advances.filter{it.sourceId==e.id&&it.reversedOn==null&&YearMonth.from(it.date)<peopleMonth}.sumOf{it.available}
                if(carry>0)simpleLine(views,"Earlier advance carried forward",money(carry))
                gap(views, 12)
                views.addView(FinanceUi.label(host,"Eligible advances reduce salary when issued. No second cash payment is created.",12f,color=muted))
                views.addView(staffLink("View / correct advance entries  ›") { personStatement(p, e.id, e.name) })
            }
            2->{
                views.addView(row().apply {
                    addView(FinanceUi.label(host, "Bonus · $peopleMonth", 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
                    if (writable && issued == null) addView(staffLink("+ Add") { bonusForm(e) })
                })
                gap(views,11)
                rule(views)
                val bonuses=p.bonuses.filter{it.sourceId==e.id&&it.period==peopleMonth}
                if (bonuses.isEmpty()) views.addView(FinanceUi.label(host, "No bonus for this month.", 13f, color = muted).apply {
                    setPadding(0, dp(15), 0, dp(15))
                })
                bonuses.forEach { bonus ->
                    views.addView(row().apply {
                        setPadding(0, dp(10), 0, dp(10))
                        addView(FinanceUi.label(host, "${bonus.title} · ${bonus.date}" + if (bonus.active) "" else " · Cancelled", 13f),
                            LinearLayout.LayoutParams(0, -2, 1f))
                        addView(FinanceUi.label(host, "+" + money(bonus.amount), 14f, true, teal))
                        if (writable && bonus.active && issued == null) {
                            isFocusable = true
                            contentDescription = "Cancel bonus ${bonus.title}"
                            setOnClickListener { voidBonusForm(bonus) }
                        }
                    })
                }
                rule(views);simpleLine(views,"Total bonus",money(bonuses.filter{it.active}.sumOf{it.amount}),teal)
                if (issued != null) views.addView(FinanceUi.label(host,
                    "Issued salary cannot be changed; any correction requires an approved adjustment.", 12f, color = muted))
            }
            3->{
                views.addView(FinanceUi.label(host, "Earned Leaves", 16f, true))
                gap(views,4)
                views.addView(FinanceUi.label(host,"Calculated automatically from the Attendance calendar. No manual entries.",12f,color=muted))
                gap(views,12);rule(views)
                val months=p.leaveMonths(e).filter{YearMonth.parse(it.period)<=peopleMonth}
                var current=first
                while(current<=peopleMonth){
                    val m=months.firstOrNull{it.period==current.toString()}
                    simpleLine(views,current.format(DateTimeFormatter.ofPattern("MMMM yyyy",Locale.ENGLISH)),m?.let{"${it.unusedCredits} unused · ${it.unresolvedExtra} unresolved"}?:if(current==YearMonth.now())"In progress" else "Attendance pending",if(m==null)muted else teal)
                    current=current.plusMonths(1)
                }
                val bank=FinanceLeaveBankPolicy.balance(months)
                rule(views);gap(views,9);simpleLine(views,"Company leave bank",bank.unused.toString(),teal)
                simpleLine(views,"Unresolved days",bank.unresolvedExtra.toString(),red)
                views.addView(label("Only completed attendance months count. Statutory leave is separate.",12f,color=muted))
            }
            else->{
                views.addView(FinanceUi.label(host,"Salary Slip · $peopleMonth",16f,true));gap(views,10);rule(views)
                val bonus=p.bonuses.filter{it.sourceId==e.id&&it.period==peopleMonth&&it.active}.sumOf{it.amount}
                val draft=p.salaryDrafts.firstOrNull{it.sourceId==e.id&&it.period==peopleMonth}
                val closed=minOf(peopleMonth.atEndOfMonth(),e.exit?:peopleMonth.atEndOfMonth())<=LocalDate.now()
                val base=term?.let{runCatching{FinancePayrollPolicy.calculate(peopleMonth,it.monthly,e.joined,e.exit,draft?.absence?:0,it.rest,draft?.extra?:0,draft?.adjustment?:bonus)}.getOrNull()}
                val gross=issued?.amount?:draft?.gross?:base?.grossPayPaise
                val shownBase=if(issued!=null)issued.salaryBase else draft?.let{it.gross-it.adjustment}?:base?.basePayPaise
                val adjustment=if(issued!=null)issued.salaryAdjustment else draft?.adjustment?:bonus
                val advance=if(issued!=null)issued.allocated else gross?.let{g->
                    FinanceSalaryAdvancePolicy.plan(peopleMonth,g,p.advances.filter{it.sourceId==e.id&&it.reversedOn==null}.map{FinanceSalaryAdvancePolicy.Advance(it.id,it.date.toString(),it.amount,it.available)}).sumOf{it.amount}
                }
                val cash=issued?.let{it.paid-it.allocated}?:0L
                simpleLine(views,if(issued!=null&&shownBase==null)"Issued salary" else "Basic Salary",shownBase?.let(::money)?:issued?.amount?.let(::money)?:"—")
                simpleLine(views,"Advance",advance?.let{if(it>0)"−"+money(it) else money(0)}?:"—",if((advance?:0)>0)red else ink)
                if(adjustment!=null)simpleLine(views,if(issued!=null&&adjustment!=bonus)"Prior approved adjustment" else "Bonus",if(adjustment>0)"+"+money(adjustment) else money(adjustment),if(adjustment>0)teal else if(adjustment<0)red else ink)
                if(cash>0)simpleLine(views,"Salary already paid","−"+money(cash),red)
                rule(views);gap(views,10)
                val due=issued?.due?:gross?.let{it-(advance?:0L)}
                simpleLine(views,"Grand Total",due?.let(::money)?:"—",teal)
                gap(views,16)
                if(writable)views.addView(FinanceUi.action(host,"Pay Now",true){
                    when{
                        issued!=null&&issued.due<=0->Toast.makeText(host,"Salary already settled",Toast.LENGTH_SHORT).show()
                        issued!=null->peoplePayment(issued,false)
                        !closed->Toast.makeText(host,"Month is running. Record salary advances until month-end.",Toast.LENGTH_LONG).show()
                        term!=null->salaryForm(e,term,issue=draft!=null)
                    }
                })
                gap(views,12)
                views.addView(label(when{
                    issued!=null->"Issued · Due ${issued.dueDate} · Settled ${money(issued.paid)}"
                    closed->"Preview only · Review and issue salary before recording payment"
                    else->"Running month · Salary cannot be issued before month-end"
                },12f,color=muted))
                if(writable&&issued==null&&term!=null)views.addView(staffLink(if(draft==null)"Prepare salary draft" else "Review salary draft"){salaryForm(e,term)})
                views.addView(staffLink("Employee ledger  ›"){personStatement(p,e.id,e.name)})
                if (issued != null) views.addView(staffLink("View dated salary payments  ›", muted) {
                    personStatement(p, e.id, e.name, peopleMonth.atDay(1), peopleMonth.atEndOfMonth())
                })
                if(writable&&e.exitReview==null)views.addView(staffLink("Final settlement  ›",muted){exitReviewForm(e,p)})
                if(writable&&e.exit==null)views.addView(staffLink("Record last working day",muted){exitForm(e)})
                e.exitReview?.let{views.addView(label("Approved exit benefit · ${money(it.companyAmount)}",13f,true))}
            }
        }
    }
    private fun renderContracts(p:PmsPeopleSnapshot){
        val green = 0xFF0D6F56.toInt()
        val pale = 0xFFEDF5F1.toInt()
        val edge = 0xFFE0E7ED.toInt()
        setBackgroundColor(0xFFF7F9FC.toInt())
        views.setPadding(dp(15), dp(16), dp(15), dp(28))
        fun contractAction(title: String, primary: Boolean = false, click: () -> Unit) =
            FinanceUi.action(host, title, primary, click).apply {
                val fill = if (primary) green else pale
                minHeight = dp(45)
                setPadding(dp(11), dp(9), dp(11), dp(9))
                setTextColor(if (primary) Color.WHITE else green)
                background = FinanceUi.shape(host, fill, fill, 12)
            }
        fun contractCard() = LinearLayout(host).apply {
            orientation = VERTICAL
            background = FinanceUi.shape(host, Color.WHITE, edge, 16)
            setPadding(dp(17), dp(15), dp(17), dp(15))
        }
        innerHeader.addView(row().apply {
            setPadding(dp(16), dp(16), dp(16), dp(12))
            setBackgroundColor(Color.WHITE)
            addView(contractAction("‹") {
                if (section == mastersDestination) returnToFinanceSettings() else navigate(backFromContracts)
            }.apply { contentDescription = "Back" }, LinearLayout.LayoutParams(dp(46), dp(44)))
            addView(LinearLayout(host).apply {
                orientation = VERTICAL
                addView(FinanceUi.label(host, "Recurring Contracts", 20f, true))
                addView(FinanceUi.label(host, "Manage regular vendor commitments", 12f, color = muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        if (writable) views.addView(contractAction("+ Add Contract", true) { contractForm(null) })
        gap(views, 19)
        val active = p.contracts.filter { it.lastMonth == null }
        val previous=p.contracts.filterNot{it in active}
        views.addView(row().apply {
            addView(FinanceUi.label(host, "Existing Contracts", 18f, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(FinanceUi.label(host, "${active.size} active", 12f, true, muted))
        })
        gap(views, 10)
        fun show(c:PmsContract){
            val t=c.terms.lastOrNull()
            views.addView(contractCard().apply {
                addView(row().apply {
                    addView(FinanceUi.label(host, catalog.expense.findType(c.typeCode)?.second?.name ?: c.typeCode, 16f, true),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    addView(FinanceUi.label(host, if (c in active) "ACTIVE" else "ENDED", 10f, true, if (c in active) green else muted))
                })
                gap(this, 5)
                addView(FinanceUi.label(host, "${c.name} · ${c.department}", 12f, color = muted))
                if (t != null) {
                    gap(this, 7)
                    addView(FinanceUi.label(host, money(t.amount) + " / month", 16f, true))
                    gap(this, 3)
                    addView(FinanceUi.label(host, "Due on day ${t.day} of each month", 12f, color = muted))
                }
                if(c.lastMonth!=null)addView(label("Ends after ${c.lastMonth}",12f,color=muted))
                if (writable && c.lastMonth == null) {
                    gap(this, 10)
                    addView(row().apply {
                        addView(contractAction("Edit Contract", true) { contractForm(c) }, LinearLayout.LayoutParams(0, dp(44), 1f))
                        addView(View(host), LinearLayout.LayoutParams(dp(8), 1))
                        addView(contractAction("Stop") { contractEnd(c) }, LinearLayout.LayoutParams(0, dp(44), .7f))
                    })
                }
                fun monthlyBills(){
                    val detail=col()
                    detail.addView(monthSelector(peopleMonth){peopleMonth=it;dialog?.dismiss();monthlyBills()})
                    val term=c.term(peopleMonth)
                    if(writable&&term!=null&&p.charges.none{it.sourceId==c.id&&it.period==peopleMonth})detail.addView(button("Issue monthly expense"){dialog?.dismiss();fixedIssue(c,term)})
                    p.charges.filter{it.sourceId==c.id&&it.period==peopleMonth}.forEach{bill->
                        detail.addView(label(bill.kind+" · "+money(bill.gross),16f,true))
                        detail.addView(label("Payee due "+money(bill.due)+" · Tax due "+money(bill.governmentDue),13f))
                        if(writable&&bill.due>0)detail.addView(button("Record payment",false){dialog?.dismiss();peoplePayment(bill,false)})
                        if(writable&&bill.governmentDue>0)detail.addView(button("Record RCM payment",false){dialog?.dismiss();peoplePayment(bill,true)})
                    }
                    dialog=AlertDialog.Builder(host).setTitle(c.name+" · "+peopleMonth).setView(ScrollView(host).apply{addView(detail)}).setPositiveButton("Close",null).create().also{it.show()}
                }
                addView(row().apply {
                    addView(staffLink("Expense statement", green) { personStatement(p,c.id,c.name) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(staffLink("Monthly bills  ›", green, ::monthlyBills))
                })
                if (writable && c.vendorId == null) addView(staffLink("Verify original vendor", green) { linkContractVendor(c) })
            })
            gap(views, 9)
        }
        if (active.isEmpty()) views.addView(contractCard().apply {
            addView(FinanceUi.label(host, "No active contracts. Tap Add Contract to create one.", 13f, color = muted))
        })
        active.sortedBy{it.name.lowercase()}.forEach(::show)
        if(previous.isNotEmpty()){
            gap(views, 7)
            views.addView(contractAction(if(showPreviousContracts)"Hide Previous Contracts" else "View ${previous.size} Previous Contracts"){showPreviousContracts=!showPreviousContracts;render()})
            if(showPreviousContracts)previous.forEach(::show)
        }
    }

    private fun attendanceCalendar(parent:LinearLayout,e:PmsPerson,p:PmsPeopleSnapshot){
        val period=peopleMonth
        val first=maxOf(e.joined,period.atDay(1))
        val last=minOf(e.exit?:period.atEndOfMonth(),period.atEndOfMonth())
        if(first>last){parent.addView(label("Not employed in this month",13f));return}
        val today=LocalDate.now()
        val days=p.attendance.firstOrNull{it.sourceId==e.id&&it.period==period}?.days.orEmpty()
        parent.addView(label("Attendance · $period",16f,true))
        parent.addView(label("Tap = Present · Double-tap = Absent · Hold = Clear",12f,color=muted))
        parent.addView(row().apply{
            listOf("Mon","Tue","Wed","Thu","Fri","Sat","Sun").forEach{
                addView(label(it,11f,true,muted).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,dp(28),1f))
            }
        })
        val offset=period.atDay(1).dayOfWeek.value-1
        for(week in 0 until (offset+period.lengthOfMonth()+6)/7){
            parent.addView(row().apply{
                for(column in 0..6){
                    val n=week*7+column-offset+1
                    if(n !in 1..period.lengthOfMonth()){
                        addView(View(host),LinearLayout.LayoutParams(0,dp(48),1f));continue
                    }
                    val d=period.atDay(n);val old=days[d].orEmpty()
                    val eligible=d>=first&&d<=last&&d<=today
                    val color=if(!eligible)muted else if(old=="P")teal else if(old=="A")red else ink
                    val cell=label(n.toString()+when(old){"P"->" ✓";"A"->" ×";else->""},12f,true,color).apply{
                        gravity=Gravity.CENTER
                        background=GradientDrawable().apply{
                            cornerRadius=dp(8).toFloat()
                            setColor(if(!eligible)0xFFF0F2F5.toInt() else if(old=="P")0xFFDFF4E5.toInt() else if(old=="A")0xFFFFE5E8.toInt() else 0xFFEAF0F7.toInt())
                        }
                        contentDescription="$d: "+when(old){"P"->"Present";"A"->"Absent";else->"Unmarked"}
                        if(eligible&&writable&&e.exitReview==null){
                            val detector=GestureDetector(host,object:GestureDetector.SimpleOnGestureListener(){
                                override fun onDown(event:MotionEvent)=true
                                override fun onSingleTapConfirmed(event:MotionEvent):Boolean{changeAttendance(e,period,d,old,"P",last<=today);return true}
                                override fun onDoubleTap(event:MotionEvent):Boolean{changeAttendance(e,period,d,old,"A",last<=today);return true}
                                override fun onLongPress(event:MotionEvent){changeAttendance(e,period,d,old,"",last<=today)}
                            })
                            isClickable=true
                            setOnTouchListener{_,event->detector.onTouchEvent(event);true}
                        }
                    }
                    addView(cell,LinearLayout.LayoutParams(0,dp(48),1f).apply{setMargins(dp(2),dp(2),dp(2),dp(2))})
                }
            })
        }
        val marked=days.filterKeys{it>=first&&it<=last}
        val elapsed=(minOf(last,today).toEpochDay()-first.toEpochDay()+1).coerceAtLeast(0L)
        val missing=elapsed-marked.keys.count{it<=today}
        parent.addView(label("Present ${marked.values.count{it=="P"}} · Absent ${marked.values.count{it=="A"}} · Unmarked elapsed $missing",13f))
        if(writable&&e.exitReview==null&&missing>0)parent.addView(button("Mark unmarked elapsed days Present",false){
            val f=col();f.addView(label("Only unmarked elapsed days will be marked Present. Existing absences remain unchanged. Confirm after checking attendance.",14f))
            saveDialog("Mark $missing days present?",f){peopleAction("ATTENDANCE_BULK",mapOf("employeeId" to e.id,"period" to period.toString()))}
        })
        parent.addView(label(if(last>today)"Leave credits are calculated after the month ends." else if(missing>0)"Leave credits pending: complete the attendance register." else "Month complete · company leave credits calculated.",12f,color=muted))
        val summary=p.leaveMonths(e).firstOrNull{it.period==period.toString()}
        val record=p.attendance.firstOrNull{it.sourceId==e.id&&it.period==period}
        val historical=record?.manualLeave
        if(historical!=null)parent.addView(label("Historical manual leave: ${historical.nonWorking} non-working days · ${historical.approvedExtra} approved extra. ${historical.reason} · Attendance remains authoritative.",12f,color=muted))
        if(writable&&e.exitReview==null&&last<=today&&missing>0&&e.term(period)!=null)parent.addView(button("Record historical leave totals",false){
            val f=col();val absence=edit("Non-working days",historical?.nonWorking?.toString()?:"0",2,true)
            val extra=edit("Manager-approved extra paid days",historical?.approvedExtra?.toString()?:"0",2,true)
            val reason=edit("Reason / approval","",240)
            f.addView(label("Historical totals do not replace daily attendance or qualify for exit benefit. Confirm attendance separately.",13f,color=muted))
            listOf(absence,extra,reason).forEach{f.addView(it)}
            saveDialog("Historical leave · "+period,f){
                peopleAction("SAVE_LEAVE_MONTH",mapOf("employeeId" to e.id,"revision" to e.revision,"period" to period.toString(),"manualRevision" to (historical?.revision?:0L),"absence" to absence.text.toString().toInt(),"extra" to extra.text.toString().toInt(),"reason" to reason.text.toString()))
            }
        })
        if(summary!=null&&record!=null){
            parent.addView(label("Credits ${summary.credits} · Used ${summary.usedCredits} · Approved extra ${summary.managerPaidExtra} · Unresolved ${summary.unresolvedExtra} · Unused ${summary.unusedCredits}",13f,true))
            if(record.approvalReason.isNotBlank())parent.addView(label(record.approvalReason,12f,color=muted))
            if(writable&&e.exitReview==null&&(summary.unresolvedExtra+summary.managerPaidExtra)>0)parent.addView(button("Manager-approved extra paid days",false){
                val f=col();val extra=edit("Approved extra days (0–${summary.unresolvedExtra+summary.managerPaidExtra})",summary.managerPaidExtra.toString(),2,true);val reason=edit("Manager approval / correction reason","",240)
                f.addView(label("Discretionary company leave only; this does not change issued salary.",13f,color=muted));f.addView(extra);f.addView(reason)
                saveDialog("Approve extra paid days",f){
                    val value=extra.text.toString().toInt()
                    require(value in 0..(summary.unresolvedExtra+summary.managerPaidExtra)&&reason.text.toString().isNotBlank()){"Enter valid days and manager approval reason"}
                    peopleAction("APPROVE_EXTRA_LEAVE",mapOf("employeeId" to e.id,"period" to period.toString(),"previous" to record.approvedExtraPaid,"absent" to summary.nonWorking,"credits" to summary.credits,"approvedExtra" to value,"reason" to reason.text.toString()))
                }
            })
        }

    }
    private fun changeAttendance(e:PmsPerson,period:YearMonth,d:LocalDate,old:String,value:String,closed:Boolean){
        if(old==value||!writable||!sessionValid()||peopleLoading||writeJob?.isActive==true)return
        val fields=mapOf("employeeId" to e.id,"period" to period.toString(),"date" to d.toString(),"previous" to old,"status" to value)
        if(closed&&old.isNotEmpty()){
            val f=col();val reason=edit("Correction reason","",240);f.addView(reason)
            saveDialog("Correct attendance · $d",f){peopleAction("ATTENDANCE_DAY",fields+mapOf("reason" to reason.text.toString()))}
        }else{
            val task=peopleAction("ATTENDANCE_DAY",fields+mapOf("reason" to ""))
            writeJob=host.lifecycleScope.launch{
                try{verifyWrite();task()}catch(ex:Exception){
                    if(ex is CancellationException)throw ex
                    Toast.makeText(host,ex.message?:"Attendance not saved",Toast.LENGTH_LONG).show()
                    loadPeople()
                }
            }
        }
    }

    private fun editStaff(employee: PmsPerson, designationOnly: Boolean = false) {
        if (!writable || !sessionValid()) return
        val term = employee.terms.lastOrNull() ?: return
        val paid = people?.charges.orEmpty().filter { it.sourceId == employee.id && it.kind == "SALARY" }.maxOfOrNull { it.period }
        val effective = if (paid == null) term.effective else maxOf(YearMonth.now(), paid.plusMonths(1), term.effective)
        val form = staffForm()
        val name = edit("Employee name", employee.name, 120)
        val designation = edit("Chef, Manager, Helper …", employee.role, 80)
        val departments = (FinanceGlobalCatalogDefaults.departments + employee.department).distinct()
        val department = spinner(departments).apply { setSelection(departments.indexOf(employee.department)) }
        val joined = dateField(employee.joined)
        val salary = edit("Monthly salary ₹", java.math.BigDecimal.valueOf(term.monthly, 2).toPlainString(), 18, true)
        val from = edit("YYYY-MM", effective.toString(), 7)
        val reason = edit("Reason for correction (required)", "", 240)
        fun field(caption: String, view: View) = staffField(form, caption, view)
        if (!designationOnly) field("EMPLOYEE NAME", name)
        field("DESIGNATION", designation)
        if (!designationOnly) {
            field("DEPARTMENT", department)
            field("HOTEL / PROPERTY", FinanceUi.label(host, propertyLabel, 14f))
            field("DATE OF JOINING · YYYY-MM-DD", joined)
            field("MONTHLY SALARY · ₹", salary)
            field("NEW SALARY EFFECTIVE FROM · YYYY-MM", from)
        }
        field(if (designationOnly) "CHANGE REASON" else "WHY ARE YOU EDITING?", reason)
        if (!designationOnly) form.addView(label("Joining-date changes are checked against issued salary and confirmed leave. Issued payslips keep their recorded terms.", 12f, color = muted))
        val title = if (designationOnly) "Designation · ${employee.name}" else "Edit Staff · ${employee.name}"
        saveDialog(title, form, positiveLabel = if (designationOnly) "Save" else "Save Changes") {
            val evidence = reason.text.toString().trim()
            require(evidence.length >= 5) { "Enter a change reason (at least 5 characters)" }
            val fields = mapOf("employeeId" to employee.id, "revision" to employee.revision,
                "role" to designation.text.toString(), "reason" to evidence)
            if (designationOnly) peopleAction("EMPLOYEE_DESIGNATION", fields)
            else peopleAction("EDIT_STAFF", fields + mapOf("name" to name.text.toString(),
                "department" to department.selectedItem.toString(), "joined" to joined.text.toString(),
                "monthly" to PmsFinanceLedger.parseMoney(salary.text.toString()), "effective" to from.text.toString()))
        }
    }

    private fun employeeForm(e:PmsPerson?) {
        val form=staffForm()
        val name=edit("Employee name",e?.name.orEmpty(),120)
        val role=edit("Designation, e.g. Chef",e?.role.orEmpty(),80)
        val dept=spinner(FinanceGlobalCatalogDefaults.departments)
        val joined=dateField(LocalDate.now())
        val effective=edit("Effective month (YYYY-MM)",YearMonth.now().plusMonths(1).toString(),7)
        val last=e?.terms?.lastOrNull()
        val salary=edit("Monthly salary (₹)",last?.let{java.math.BigDecimal.valueOf(it.monthly,2).toPlainString()}.orEmpty(),18,true)
        val rest=edit("Monthly company leave credits",last?.rest?.toString()?:"4",2,true)
        val day=edit("Salary payment day next month (1–28)",last?.payDay?.toString()?:"7",2,true)
        if (e == null) {
            staffField(form, "STAFF NAME", name)
            staffField(form, "DESIGNATION", role)
            staffField(form, "DEPARTMENT", dept)
            staffField(form, "PROPERTY", FinanceUi.label(host, propertyLabel, 15f).apply { minHeight = dp(38) })
        }
        staffField(form, "MONTHLY AGREED SALARY", salary)
        if (e == null) staffField(form, "START DATE", joined) else staffField(form, "NEW SALARY EFFECTIVE FROM · YYYY-MM", effective)
        staffField(form, "MONTHLY DISCRETIONARY COMPANY LEAVE CREDITS", rest)
        staffField(form, "SALARY PAYMENT DAY", day)
        form.addView(FinanceUi.label(host,
            "Statutory weekly rest and earned leave are managed separately. Use Exit Review at departure.", 12f, color = muted))
        saveDialog(if(e==null)"New Employee" else "Revise salary terms",form){
            val terms=mapOf("monthly" to PmsFinanceLedger.parseMoney(salary.text.toString()),"rest" to rest.text.toString().toInt(),"payDay" to day.text.toString().toInt())
            if(e==null)peopleAction("ADD_EMPLOYEE",terms+mapOf("name" to name.text.toString(),"role" to role.text.toString(),"department" to dept.selectedItem.toString(),"joined" to joined.text.toString()))
            else peopleAction("EMPLOYEE_TERMS",terms+mapOf("employeeId" to e.id,"revision" to e.revision,"effective" to effective.text.toString()))
        }
    }
    private fun exitForm(e:PmsPerson){
        val f=col();val date=dateField(LocalDate.now());f.addView(label("Issued salary cannot be changed by recording departure.",13f));f.addView(date)
        saveDialog("Last working day",f){peopleAction("EMPLOYEE_EXIT",mapOf("employeeId" to e.id,"revision" to e.revision,"exit" to date.text.toString()))}
    }
    private fun exitReviewForm(e:PmsPerson,p:PmsPeopleSnapshot){
        val f = staffForm()
        val last = dateField(e.exit ?: LocalDate.now())
        val notice = spinner(listOf("Notice completed", "Notice not completed")).apply { setSelection(1) }
        val reason=edit("Mandatory exit / notice approval reference","",240)
        fun estimate():FinanceLeaveBankPolicy.ExitEstimate{
            val leaving=LocalDate.parse(last.text.toString())
            require(leaving>=e.joined&&leaving<=LocalDate.now()&&(e.exit==null||e.exit==leaving)){"Check last working day"}
            val person=e.copy(exit=leaving)
            val months=p.leaveMonths(person).filter{YearMonth.parse(it.period)<=YearMonth.from(leaving)}
            var m=YearMonth.from(e.joined);val missing=mutableListOf<YearMonth>()
            while(m<=YearMonth.from(leaving)){if(months.none{it.period==m.toString()})missing.add(m);m=m.plusMonths(1)}
            require(missing.isEmpty()){"Complete attendance: ${missing.joinToString()}"}
            return FinanceLeaveBankPolicy.exitPreview(FinanceLeaveBankPolicy.balance(months),notice.selectedItemPosition==0,e.term(YearMonth.from(leaving))!!.monthly,leaving)
        }
        staffField(f,"LAST WORKING DAY",last)
        staffField(f,"MANDATORY NOTICE STATUS",notice)
        staffField(f,"REASON / APPROVAL",reason)
        f.addView(FinanceUi.label(host,
            "Only discretionary company benefit can lapse under an approved notice policy. Statutory earned leave, final wages and other legal dues require separate review.",
            12f, color = FinanceUi.red))
        gap(f, 9)
        f.addView(FinanceUi.action(host, "Preview final settlement") {
            val message = runCatching {
                val review = estimate()
                "Notice completed: ${if (notice.selectedItemPosition == 0) "Yes" else "No"}\n" +
                    "Discretionary benefit days: ${review.companyBenefitDays}\n" +
                    "Benefit preview: ${money(review.companyBenefitPaise)}\n" +
                    "Unresolved days: ${review.unresolvedExtraDays}"
            }.getOrElse { it.message ?: "Review attendance" }
            AlertDialog.Builder(host).setTitle("Final Settlement Preview · ${e.name}")
                .setMessage(message).setPositiveButton("Close", null).show()
        })
        saveDialog("Exit Review · ${e.name}",f,positiveLabel="Approve Exit & Company Benefit"){
            val x=estimate()
            peopleAction("REVIEW_EXIT",mapOf("employeeId" to e.id,"revision" to e.revision,"exit" to last.text.toString(),"noticeCompleted" to (notice.selectedItemPosition==0),"reason" to reason.text.toString(),"expectedDays" to x.companyBenefitDays,"expectedAmount" to x.companyBenefitPaise))
        }
    }
    private fun advanceForm(e:PmsPerson){
        val f=staffForm();val amount=edit("Amount ₹","",18,true);val date=dateField(LocalDate.now());val method=spinner(PmsFinanceLedger.methods);val ref=edit("Bank/UTR reference (recommended)","",120)
        staffField(f,"ADVANCE AMOUNT",amount)
        staffField(f,"ACTUAL PAYMENT DATE",date)
        staffField(f,"METHOD",method)
        staffField(f,"REFERENCE",ref)
        f.addView(FinanceUi.label(host,"Advance belongs to its actual payment month and automatically reduces that month's issued salary.",12f,color=muted))
        saveDialog("Salary advance · ${e.name}",f,positiveLabel="Record"){
            peopleAction("ADVANCE",mapOf("employeeId" to e.id,"amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"date" to date.text.toString(),"method" to method.selectedItem.toString(),"reference" to ref.text.toString()))
        }
    }
    private fun bonusForm(e:PmsPerson){
        val f=staffForm();val date=dateField(minOf(LocalDate.now(),peopleMonth.atEndOfMonth()));val title=edit("Bonus description","Performance Bonus",120)
        val amount=edit("Bonus amount (₹)","",18,true);val reason=edit("Manager approval / reason","",240)
        staffField(f,"BONUS TYPE",title)
        staffField(f,"DATE IN THIS MONTH",date)
        staffField(f,"AMOUNT",amount)
        staffField(f,"MANAGER REASON",reason)
        saveDialog("Add Bonus · ${e.name}",f){peopleAction("ADD_BONUS",mapOf("employeeId" to e.id,"date" to date.text.toString(),"title" to title.text.toString(),"amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"reason" to reason.text.toString()))}
    }
    private fun voidBonusForm(b:PmsBonus){
        val f=col();val reason=edit("Detailed cancellation reason","",240);f.addView(reason)
        saveDialog("Cancel bonus · ${b.title}",f){peopleAction("VOID_BONUS",mapOf("bonusId" to b.id,"reason" to reason.text.toString()))}
    }
    private fun salaryForm(e:PmsPerson,t:PmsPersonTerm,issue:Boolean=false){
        val period=peopleMonth
        val draft=people?.salaryDrafts?.firstOrNull{it.sourceId==e.id&&it.period==period}
        val f=col();val absence=edit("Non-working days",draft?.absence?.toString()?:"0",2,true);val extra=edit("Additional approved paid days",draft?.extra?.toString()?:"0",2,true)
        val bonus=people?.bonuses.orEmpty().filter{it.sourceId==e.id&&it.period==period&&it.active}.sumOf{it.amount}
        val adjust=edit("Signed salary adjustment (₹)",java.math.BigDecimal.valueOf(draft?.adjustment?:bonus,2).toPlainString(),18);val reason=edit("Adjustment reason",draft?.reason?:if(bonus>0)"Approved recorded bonuses" else "",240)
        f.addView(label("Recorded bonuses · ${money(bonus)}",13f))
        val preview=label("",15f,true)
        fun calc()=FinancePayrollPolicy.calculate(period,t.monthly,e.joined,e.exit,absence.text.toString().toInt(),t.rest,extra.text.toString().toInt(),java.math.BigDecimal(adjust.text.toString()).movePointRight(2).longValueExact())
        f.addView(label("Company leave credits do not automatically reduce monthly salary.",13f))
        listOf(absence,extra,adjust,reason).forEach{f.addView(it)}
        f.addView(preview)
        fun update(){preview.text=runCatching{val c=calc();"Gross ${money(c.grossPayPaise)} · Unresolved days ${c.unpaidDays}\nEligible advances applied by server"}.getOrElse{"Check salary inputs"}}
        listOf(absence,extra,adjust).forEach{ v->v.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=update()
            override fun afterTextChanged(s:Editable?)=Unit
        })}
        update()
        if(issue)listOf(absence,extra,adjust,reason).forEach{it.isEnabled=false}
        saveDialog((if(issue)"Issue saved salary · " else "Save salary draft · ")+e.name,f){
            val c=calc()
            require((c.additionalApprovedPaidDays==0&&c.adjustmentPaise==0L)||reason.text.toString().isNotBlank()){"Reason required for extra paid days or salary adjustment"}
            peopleAction(if(issue)"ISSUE_SALARY" else "SAVE_SALARY_DRAFT",mapOf("draftRevision" to (draft?.revision?:0L),"employeeId" to e.id,"revision" to e.revision,"period" to period.toString(),"absence" to c.nonWorkingDays,"extra" to c.additionalApprovedPaidDays,"adjustment" to c.adjustmentPaise,"bonusTotal" to bonus,"reason" to reason.text.toString()))
        }
    }
    private fun linkContractVendor(contract: PmsContract) {
        val vendors = snapshot?.vendors.orEmpty()
        if (vendors.isEmpty()) return
        val form = col()
        val picker = spinner(listOf("Select verified vendor") + vendors.map { it.name })
        val evidence = edit("How was the original vendor verified?", "", 240)
        form.addView(label("Recorded contract: ${contract.name}", 15f, true))
        form.addView(label("Check the original agreement or invoice before selecting the vendor. Existing bills and payments keep their recorded names and amounts.", 13f))
        form.addView(picker)
        form.addView(evidence)
        saveDialog("Verify original vendor", form, positiveLabel = "Link vendor") {
            val vendor = vendors.getOrNull(picker.selectedItemPosition - 1) ?: error("Select the verified vendor")
            val reason = evidence.text.toString().trim()
            require(reason.length >= 3) { "Record the supporting evidence" }
            peopleAction("LINK_CONTRACT_VENDOR", mapOf("contractId" to contract.id,
                "revision" to contract.revision, "vendorId" to vendor.id, "reason" to reason))
        }
    }

    private fun contractForm(contract: PmsContract?) {
        if (contract != null && contract.vendorId == null) {
            linkContractVendor(contract)
            return
        }
        fun allowed(vendor: PmsVendor) = catalog.allowed(vendor).filter { (group, type) ->
            group.code != "HC01" && !catalog.config(type.code).stockable
        }
        val vendors = snapshot?.vendors.orEmpty().filter { !it.archived && allowed(it).isNotEmpty() }
        if (vendors.isEmpty()) {
            Toast.makeText(host, "Add a supplier or landlord in Vendors before setting up a recurring expense.", Toast.LENGTH_LONG).show()
            return
        }
        val existingVendor = vendors.indexOfFirst { it.id == contract?.vendorId }
        if (contract != null && existingVendor < 0) {
            Toast.makeText(host, "Restore the existing vendor before editing.", Toast.LENGTH_LONG).show()
            return
        }
        val form = col().apply { setPadding(dp(16), dp(12), dp(16), dp(10)) }
        val term = contract?.terms?.lastOrNull()
        val today = YearMonth.now()
        val latest = contract?.let { old -> people?.charges.orEmpty().filter { it.sourceId == old.id }.maxOfOrNull { it.period } }
        val start = if (latest == null) maxOf(today, contract?.terms?.first()?.effective ?: today)
            else maxOf(today.plusMonths(1), latest.plusMonths(1))
        val vendor = spinner(vendors.map { it.name }).apply { setSelection(existingVendor.coerceAtLeast(0)) }
        val category = spinner(emptyList())
        val type = spinner(emptyList())
        val dept = spinner(FinanceGlobalCatalogDefaults.departments)
        val amount = edit("Amount in rupees", term?.let { java.math.BigDecimal.valueOf(it.amount, 2).toPlainString() }.orEmpty(), 18, true)
        val effective = edit("YYYY-MM", start.toString(), 7)
        val day = edit("Day of month: 1–31", term?.day?.toString() ?: "5", 2, true)
        val reason = edit("Required: why is this contract changing?", "", 240)
        val modes = listOf("NONE", "LANDLORD_GST", "RCM")
        val tax = spinner(listOf("No tax declared", "Landlord GST", "Reverse charge (RCM)"))
            .apply { setSelection(modes.indexOf(term?.mode).coerceAtLeast(0)) }
        val statuses = listOf("UNKNOWN", "REGISTERED", "UNREGISTERED")
        val propertyGst = spinner(listOf("Property GST status: Unknown", "Property GST registered", "Property not GST registered"))
            .apply { setSelection(statuses.indexOf(term?.propertyGst).coerceAtLeast(0)) }
        val landlord = spinner(listOf("Landlord GST status: Unknown", "Landlord GST registered", "Landlord not GST registered"))
            .apply { setSelection(statuses.indexOf(term?.landlordStatus).coerceAtLeast(0)) }
        val rate = edit("Declared GST rate (%)",
            term?.let { java.math.BigDecimal.valueOf(it.rate.toLong(), 2).toPlainString() } ?: "18", 6, true)
        val taxPanel = col().apply {
            addView(label("Lease tax declaration", 14f, true))
            listOf(propertyGst, landlord, tax, rate).forEach { addView(it) }
        }
        val vendorsAt = { vendors.getOrNull(vendor.selectedItemPosition) }
        var categories = emptyList<com.example.bookingregister.finance.dev.SmartExpenseCategory>()
        var types = emptyList<com.example.bookingregister.finance.dev.SmartExpenseType>()
        fun refreshTax() {
            val lease = types.getOrNull(type.selectedItemPosition)?.code in setOf("HE0501", "HE0502", "HE0503")
            taxPanel.visibility = if (lease) View.VISIBLE else View.GONE
            if (!lease) {
                tax.setSelection(0)
                propertyGst.setSelection(0)
                landlord.setSelection(0)
            }
        }
        fun refreshTypes(preferred: String? = null) {
            val group = categories.getOrNull(category.selectedItemPosition)
            val options = vendorsAt()?.let(::allowed).orEmpty()
            types = options.filter { it.first.code == group?.code }.map { it.second }
            type.adapter = adapter(types.map { it.name })
            type.setSelection(types.indexOfFirst { it.code == preferred }.coerceAtLeast(0))
            refreshTax()
        }
        fun refreshCategories() {
            val chosen = vendorsAt()
            val preferred = contract?.typeCode?.takeIf { chosen?.id == contract.vendorId }
            val options = chosen?.let(::allowed).orEmpty()
            categories = options.map { it.first }.distinctBy { it.code }
            val preferredGroup = options.firstOrNull { it.second.code == preferred }?.first
            category.adapter = adapter(categories.map { it.name })
            category.setSelection(categories.indexOf(preferredGroup).coerceAtLeast(0))
            refreshTypes(preferred)
        }
        fun field(title: String, control: View) {
            form.addView(label(title, 12f, true, muted))
            form.addView(control)
        }
        form.addView(label(when {
            contract == null -> "Use this for agreed monthly commitments such as rent, Wi-Fi, software, maintenance contracts or equipment hire."
            latest == null -> "No bills have been issued yet. You can correct the agreement directly."
            else -> "Existing bills stay unchanged. Your edits will create a new version from the selected future month."
        }, 13f, color = muted))
        field("VENDOR / LANDLORD", vendor)
        field("EXPENSE CATEGORY", category)
        field("EXPENSE TYPE", type)
        field("FIXED MONTHLY AMOUNT (EXCLUDING SEPARATE TAX)", amount)
        field("DUE DAY EACH MONTH", day)
        field("FIRST / EFFECTIVE MONTH", effective)
        if (contract != null) field("DEPARTMENT", dept)
        else {
            val advanced = col().apply { visibility = View.GONE; addView(dept) }
            form.addView(button("Change department  ▾", false) {
                advanced.visibility = if (advanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            })
            form.addView(advanced)
        }
        form.addView(taxPanel)
        if (contract != null) field("CHANGE REASON", reason)
        refreshCategories()
        vendor.onItemSelectedListener = listener { refreshCategories() }
        category.onItemSelectedListener = listener {
            refreshTypes(types.getOrNull(type.selectedItemPosition)?.code)
        }
        type.onItemSelectedListener = listener {
            types.getOrNull(type.selectedItemPosition)?.let {
                val same = contract != null && it.code == contract.typeCode && vendorsAt()?.id == contract.vendorId
                val fallback = if (same) contract!!.department else catalog.config(it.code).department
                dept.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(fallback).coerceAtLeast(0))
            }
            refreshTax()
        }
        saveDialog(if (contract == null) "Add Recurring Expense" else "Edit Contract", form) {
            val chosen = vendorsAt() ?: error("Select vendor")
            val selected = types.getOrNull(type.selectedItemPosition) ?: error("Select expense type")
            val fields = mapOf("vendorId" to chosen.id, "typeCode" to selected.code,
                "department" to dept.selectedItem.toString(), "amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),
                "effective" to effective.text.toString(), "day" to day.text.toString().toInt(),
                "mode" to modes[tax.selectedItemPosition], "propertyGst" to statuses[propertyGst.selectedItemPosition],
                "landlordStatus" to statuses[landlord.selectedItemPosition],
                "rate" to FinanceLeaseTaxPolicy.rateBasisPoints(rate.text.toString()))
            if (contract == null) peopleAction("ADD_CONTRACT", fields)
            else {
                val why = reason.text.toString().trim()
                require(why.length >= 3) { "Enter a reason for the change" }
                peopleAction("EDIT_CONTRACT", fields + mapOf("contractId" to contract.id, "revision" to contract.revision, "reason" to why))
            }
        }
    }

    private fun contractEnd(contract: PmsContract) {
        val latest = people?.charges.orEmpty().filter { it.sourceId == contract.id }.maxOfOrNull { it.period }
        val now = YearMonth.now().plusMonths(1)
        val default = maxOf(now, latest?.plusMonths(1) ?: now, contract.terms.first().effective.plusMonths(1))
        val form = col()
        val month = edit("Stop generating from (YYYY-MM)", default.toString(), 7)
        val reason = edit("Mandatory reason", "", 240)
        form.addView(month)
        form.addView(reason)
        saveDialog("Stop recurring obligation?", form, positiveLabel = "Stop Schedule") {
            val last = YearMonth.parse(month.text.toString().trim()).minusMonths(1)
            val why = reason.text.toString().trim()
            require(why.length >= 3) { "Enter a reason for stopping the schedule" }
            peopleAction("CONTRACT_END", mapOf("contractId" to contract.id, "revision" to contract.revision,
                "lastMonth" to last.toString(), "reason" to why))
        }
    }

    private fun fixedIssue(c:PmsContract,t:PmsContractTerm){
        val period=peopleMonth;val f=col();val split=FinanceLeaseTaxPolicy.split(t.amount,t.mode,t.rate)
        f.addView(label("Payee ${money(split.landlordPaise)} · Government ${money(split.governmentPaise)}",16f,true))
        f.addView(label("Posting this contract creates one liability for ${period}. Do not create a second manual bill.",13f))
        saveDialog("Issue recurring expense",f){peopleAction("ISSUE_FIXED",mapOf("contractId" to c.id,"revision" to c.revision,"period" to period.toString()))}
    }
    private fun peoplePayment(c:PmsCharge,gov:Boolean){
        val f=col();val due=if(gov)c.governmentDue else c.due
        val amt=edit("Amount (₹)",java.math.BigDecimal.valueOf(due,2).toPlainString(),18,true);val date=dateField(LocalDate.now());val method=spinner(PmsFinanceLedger.methods);val ref=edit(if(c.isTax)"Required reference / remark" else "Reference","",120)
        listOf(amt,date,method,ref).forEach{f.addView(it)}
        saveDialog("Record payment",f){peopleAction("PAY",mapOf("chargeId" to c.id,"party" to if(gov)"GOVERNMENT" else "PAYEE","amount" to PmsFinanceLedger.parseMoney(amt.text.toString()),"date" to date.text.toString(),"method" to method.selectedItem.toString(),"reference" to ref.text.toString()))}
    }
    private fun personStatement(p:PmsPeopleSnapshot,id:String,name:String,from:LocalDate?=null,to:LocalDate?=null){
        val entries=PmsPeopleStatement.entries(p,id)
        val selected=entries.filter{(from==null||it.date>=from)&&(to==null||it.date<=to)}
        val opening=from?.let{start->entries.lastOrNull{it.date<start}?.balance}?:0L
        val range=if(from==null)"All dates" else "$from – $to"
        val f=col()
        val d=AlertDialog.Builder(host).setTitle(name+" · Statement").setView(ScrollView(host).apply{addView(f)}).setPositiveButton("Close",null).create()
        dialog=d
        f.addView(label(range,15f,true))
        f.addView(row().apply{
            addView(button("All dates",false){d.dismiss();personStatement(p,id,name)})
            addView(button("Custom",false){d.dismiss();chooseRange(from?:month.atDay(1),to?:LocalDate.now()){a,b->personStatement(p,id,name,a,b)}})
        })
        f.addView(label("Opening balance · ${money(opening)}",14f,true))
        val exportRows=listOf(PmsStatementExport.Row(from?.toString().orEmpty(),"Opening balance",0L,opening))+selected.map{PmsStatementExport.Row(it.date.toString(),it.description,it.amount,it.balance)}
        f.addView(row().apply{
            addView(button("PDF",false){PmsStatementExport.share(host,name+" · "+propertyLabel,range,exportRows,false)})
            addView(button("Excel",false){PmsStatementExport.share(host,name+" · "+propertyLabel,range,exportRows,true)})
        })
        for(e in selected){
            f.addView(label("${e.date.format(format)} · ${e.description}",13f,color=muted))
            f.addView(label("${money(e.amount)} · Balance ${money(e.balance)}",15f,true,if(e.amount<0)teal else ink))
            if(writable&&(e.paymentId!=null||e.advanceId!=null))f.addView(button("Correct recorded payment",false){
                d.dismiss();peopleReversal(id,e.paymentId,e.advanceId)
            })
        }
        if(selected.isEmpty())f.addView(label("No entries",14f,color=muted))
        f.addView(label("Closing balance · ${money(selected.lastOrNull()?.balance?:opening)}",16f,true))
        d.show()
    }
    private fun peopleReversal(sourceId:String,paymentId:String?,advanceId:String?){
        val f=col();val reason=edit("Specific reversal reason (8–240 characters)","",240)
        f.addView(label("Corrects the record only. The original payment remains in the statement. No bank refund or money transfer is made.",14f,color=muted));f.addView(reason)
        saveDialog("Reverse recorded payment",f){
            val why=reason.text.toString().trim();require(why.length in 8..240){"Provide a specific reason (8–240 characters)"}
            if(advanceId!=null)peopleAction("REVERSE_EMPLOYEE_ADVANCE",mapOf("employeeId" to sourceId,"advanceId" to advanceId,"reason" to why))
            else peopleAction("REVERSE_PEOPLE_PAYMENT",mapOf("sourceId" to sourceId,"paymentId" to requireNotNull(paymentId),"reason" to why))
        }
    }

    private fun reportRows(property:String,data:PmsLedgerSnapshot,p:PmsPeopleSnapshot,today:LocalDate):List<RecordedBill>{
        fun row(id:String,date:LocalDate,period:YearMonth,amount:Long,source:String,department:String,type:String):RecordedBill {
            val classification=catalog.expense.findType(type)
            return RecordedBill("$property:$id",date,period,amount,source,department,type,classification?.second?.name,classification?.first?.name,property)
        }
        return data.bills.filter{!it.date.isAfter(today)}.map{
            row("bill:${it.id}",it.date,YearMonth.from(it.date),it.amount,
                if(it.notes.startsWith("Purchase Order · "))"PO" else "MANUAL",it.department,it.typeCode)
        }+p.charges.filter{it.expenseAmount>0L&&!it.date.isAfter(today)}.map{
            row("charge:${it.id}",it.date,it.period,it.expenseAmount,if(it.kind in listOf("SALARY","EXIT_BENEFIT"))"PAYROLL" else "FIXED",it.department,it.typeCode)
        }
    }
    private fun loadConsolidated(){
        val loader=consolidated?:return
        consolidatedJob?.cancel()
        consolidatedData=null;consolidatedError=null;render()
        consolidatedJob=host.lifecycleScope.launch{
            try{
                val result=loader()
                if(isAttachedToWindow&&sessionValid()&&allReports)consolidatedData=result
            }catch(e:Exception){
                if(e is CancellationException)throw e
                consolidatedError="Consolidated accounts unavailable. Refresh and retry."
            }finally{if(isAttachedToWindow&&sessionValid()&&allReports)render()}
        }
    }
    private fun renderBusiness(data:PmsLedgerSnapshot,p:PmsPeopleSnapshot){
        if(bridgeMode){if(auditMode)renderAuditReview(data,p) else renderProfitBridge(data,p);return}
        if(consolidated!=null)innerHeader.addView(FinanceUi.action(host,if(allReports)"‹ Back to $propertyLabel" else "All properties"){
            allReports=!allReports
            if(allReports)loadConsolidated() else {consolidatedJob?.cancel();render()}
        },LinearLayout.LayoutParams(-1,-2).apply { marginStart=dp(14); marginEnd=dp(14) })
        val today=LocalDate.now()
        val property=reportSource.propertyNames.keys.single()
        val source:PmsReportSource
        val rows:List<RecordedBill>
        if(allReports){
            val combined=consolidatedData
            if(combined==null){
                views.addView(label(consolidatedError?:"Loading all active property accounts…",15f,color=muted))
                if(consolidatedError!=null)views.addView(button("Retry",false){loadConsolidated()})
                return
            }
            source=combined.first
            rows=combined.second.flatMap{(key,pair)->reportRows(key,pair.first,pair.second,today)}
            innerHeader.addView(FinanceUi.action(host,"Refresh consolidated report"){loadConsolidated()},
                LinearLayout.LayoutParams(-1,-2).apply { marginStart=dp(14); marginEnd=dp(14); topMargin=dp(5) })
        }else{
            source=reportSource
            rows=reportRows(property,data,p,today)
        }
        val ledger=RecordedLedger(rows,today,source.propertyNames)
        val report=ReportingScreen(host,ReportingScreen.Snapshot(emptyList(),emptyList(),source.propertyNames,
            recorded=ledger,pms=source,initialProperty=if(allReports)null else property))
        financeReportScreen = report
        scroll.visibility = View.GONE
        reportContent.visibility = View.VISIBLE
        reportContent.setPadding(dp(14), dp(4), dp(14), dp(12))
        report.renderInto(reportContent)
    }

    private fun loadProfitBridge(){
        bridgeJob?.cancel();bridgeAssignments=null;bridgeStock=null;bridgeStockError=null;bridgeError=null;auditEvidence=null;auditTax=null;bridgeLoading=true;render()
        val selected=bridgeMonth
        bridgeJob=host.lifecycleScope.launch{
            try{
                val auditStart=if(auditMode)PmsAuditEvidence.decode(store.purchase("AUDIT_REVIEW_LIST",null,mapOf("month" to selected.toString()))) else null
                val assignments=PmsBridgeAssignments.decode(store.purchase("BRIDGE_LIST",null,mapOf("month" to selected.toString())))
                if(!isAttachedToWindow||!sessionValid()||!bridgeMode||selected!=bridgeMonth)return@launch
                bridgeAssignments=assignments
                try{
                    val stock=PmsStockValuation.decode(store.purchase("VALUATION",null,mapOf("month" to selected.toString())))
                    if(isAttachedToWindow&&bridgeMode&&selected==bridgeMonth)bridgeStock=stock
                }catch(e:Exception){if(e is CancellationException)throw e;bridgeStockError=e.message?.take(150)?:"Stock valuation unavailable"}
                if(auditStart!=null&&auditMode){
                    val docs=PmsTaxDocument.decode(store.purchase("TAX_LIST",null,mapOf("month" to selected.toString())))
                    val fresh=PmsAuditEvidence.decode(store.purchase("AUDIT_REVIEW_LIST",null,mapOf("month" to selected.toString())))
                    check(fresh.token==auditStart.token){"Audit sources changed while loading; refresh"}
                    if(isAttachedToWindow&&bridgeMode&&auditMode&&selected==bridgeMonth){auditTax=docs;auditEvidence=fresh}
                }
            }catch(e:Exception){if(e is CancellationException)throw e;bridgeError=e.message?.take(150)?:"Cost allocations unavailable"}
            finally{if(isAttachedToWindow&&bridgeMode&&selected==bridgeMonth){bridgeLoading=false;render()}}
        }
    }
    private fun renderProfitBridge(data:PmsLedgerSnapshot,p:PmsPeopleSnapshot){
        val assignments=bridgeAssignments
        views.addView(card().apply{
            addView(button("‹ Business health",false){bridgeMode=false;bridgeJob?.cancel();render()})
            addView(label("Departmental profitability review",20f,true,teal))
            addView(label("Recorded-source review only. Not final profit, tax-adjusted accounts or certified COGS.",13f,color=muted))
            addView(monthSelector(bridgeMonth){bridgeMonth=it;loadProfitBridge()})
            if(bridgeLoading)addView(label("Loading cost and revenue evidence…",13f,color=muted))
            if(bridgeError!=null)addView(label(bridgeError.orEmpty(),13f,color=amber))
            if(!bridgeLoading)addView(button("Refresh",false){loadProfitBridge()})
        })
        if(assignments==null||bridgeLoading)return
        val property=reportSource.propertyNames.keys.single()
        val review=runCatching{
            PmsProfitBridge.review(bridgeMonth,data,p,reportSource.period(bridgeMonth.atDay(1),minOf(bridgeMonth.atEndOfMonth(),LocalDate.now()),property),
                purchaseOrders,bridgeStock,bridgeStockError,assignments.values,LocalDate.now())
        }.getOrElse{views.addView(label(it.message?:"Unable to build report",13f,color=amber));return}
        val r=review.result
        views.addView(card().apply{
            addView(label("PMS revenue · ${money(r.importedRevenuePaise)}",16f,true))
            addView(label("Allocated source costs · ${money(r.allocatedCostPaise)}",14f))
            addView(label("Excluded inventory purchase bills · ${money(r.excludedInventoryPurchasesPaise)} (${r.excludedInventoryPurchaseCount})",13f,color=muted))
            addView(label("Unallocated costs · ${money(r.unallocatedPaise)}",14f,true,if(r.unallocatedPaise>0)amber else teal))
            addView(label(review.stockReview,13f,color=muted));addView(label(review.payrollReview,13f,color=muted))
        })
        r.rows.forEach{row->views.addView(card().apply{
            addView(label(row.center.label,17f,true))
            addView(label("Revenue ${money(row.revenuePaise)} · Known allocated cost ${money(row.costPaise)}",14f))
            addView(label("Known-record difference (not profit) · ${money(row.recordedDifferencePaise)}",15f,true,if(r.possibleToInterpret)teal else amber))
        })}
        views.addView(card().apply{
            addView(label("Readiness · ${r.issues.size} unresolved source / allocation issues",15f,true,if(r.issues.isEmpty())teal else amber))
            r.issues.forEach{addView(label(it,12f,color=amber))}
            if(assignments.locked)addView(label("Period provisionally locked",13f,true,amber))
            addView(label("Allocate shared bills and stock consumption to Rooms, Kitchen and Services. Assignments do not post expenses.",13f,color=muted))
        })
        review.sources.forEach{source->
            val saved=assignments.values.firstOrNull{it.sourceKey==source.key}
            views.addView(card().apply{
                addView(label(source.title+" · "+money(source.amount),14f,true))
                addView(label(when{saved==null->"Source department: ${source.suggested?.label?:"Unassigned"}";saved.amountPaise!=source.amount->"Stale allocation — source amount changed";else->"Rooms ${saved.split.roomsBps/100.0}% · Kitchen ${saved.split.kitchenBps/100.0}% · Services ${saved.split.servicesBps/100.0}%"},12f,color=muted))
                if(writable&&!assignments.locked)addView(button("Review / allocate cost",false){bridgeAllocation(source,saved)})
            })
        }
    }
    private fun currentAuditReport():com.example.bookingregister.finance.domain.FinanceV24AuditPolicy.Report {
        return PmsAuditReview.report(bridgeMonth,requireNotNull(snapshot),requireNotNull(people),reportSource,reportSource.propertyNames.keys.single(),
            purchaseOrders,bridgeStock,requireNotNull(auditTax),requireNotNull(bridgeAssignments),requireNotNull(auditEvidence),LocalDate.now())
    }
    private fun renderAuditReview(data:PmsLedgerSnapshot,p:PmsPeopleSnapshot){
        views.addView(card().apply{
            addView(button("‹ Business health",false){bridgeMode=false;auditMode=false;bridgeJob?.cancel();render()})
            addView(label("Audit integrity review",20f,true,teal))
            addView(label("Final month close: DISABLED. Provisional source review only.",14f,true,amber))
            addView(monthSelector(bridgeMonth){bridgeMonth=it;loadProfitBridge()})
            if(bridgeLoading)addView(label("Loading evidence…",13f,color=muted))
            if(bridgeError!=null)addView(label(bridgeError.orEmpty(),13f,color=amber))
            if(!bridgeLoading)addView(button("Refresh",false){loadProfitBridge()})
        })
        val evidence=auditEvidence?:return
        val docs=auditTax?:return
        val assignments=bridgeAssignments?:return
        if(bridgeLoading)return
        val r=runCatching{PmsAuditReview.report(bridgeMonth,data,p,reportSource,reportSource.propertyNames.keys.single(),purchaseOrders,bridgeStock,docs,assignments,evidence,LocalDate.now())}
            .getOrElse{views.addView(label(it.message?:"Audit review unavailable",13f,color=amber));return}
        views.addView(card().apply{
            addView(label("${r.blockerCount} blocking exceptions · ${r.reviewCount} outstanding reviews",16f,true,if(r.blockerCount>0)red else amber))
            addView(label("Bills ${money(r.billGrossPaise)} · Outstanding ${money(r.billDuePaise)}",14f))
            addView(label("Issued salary (already included) ${money(r.salaryGrossPaise)}",13f))
            addView(label("Tax evidence payable ${money(r.taxEvidencePayablePaise)} · Open ${money(r.taxEvidenceOpenPaise)}",13f))
            addView(label("Potential tax credits (not verified/netted) ${money(r.potentialTaxCreditsPaise)}",13f))
            addView(label("Separate rent GST / RCM outstanding ${money(r.rentTaxOpenPaise)}",13f))
            addView(label("Stock consumption preview ${r.stockConsumedPaise?.let(::money)?:"WITHHELD — insufficient evidence"}",13f))
            addView(label("PMS revenue evidence ${money(r.revenueEvidencePaise)} · Coverage not certified",13f))
            addView(label("Provisional entry lock · "+if(r.provisionalLock)"Active" else "Not active",13f))
        })
        views.addView(card().apply{
            addView(label("Unresolved exceptions",16f,true))
            r.issues.forEach{addView(label("${it.severity} · ${it.code} — ${it.detail}",12f,color=if(it.severity.name=="BLOCKER")red else amber))}
        })
        views.addView(card().apply{
            val latest=evidence.receipts.firstOrNull()
            addView(label("Source fingerprint · ${r.fingerprint}",12f,color=muted))
            addView(label(when{latest==null->"No review recorded";latest.fingerprint==r.fingerprint&&latest.token==evidence.token->"Latest review matches source snapshot (not approval)";else->"REVIEW STALE: source records changed"},14f,true))
            evidence.receipts.take(10).forEach{addView(label("${it.reviewer} · ${it.blockers} blockers / ${it.reviews} reviews · ${it.note}",12f,color=muted))}
            addView(label("${evidence.receipts.size} review entries",12f,color=muted))
            if(writable)addView(button("Record reviewer and exception note",false){auditReviewForm(r,evidence)})
            addView(button("Share CA review summary",false){shareAuditReview(r,evidence)})
        })
    }
    private fun auditReviewForm(r:com.example.bookingregister.finance.domain.FinanceV24AuditPolicy.Report,evidence:PmsAuditEvidence){
        val f=col();val reviewer=edit("Reviewer name","",80);val note=edit("Reviewed exceptions and next actions","",500)
        f.addView(label("Human review only. Unresolved exceptions remain open.",13f,color=muted));f.addView(reviewer);f.addView(note)
        val id=UUID.randomUUID().toString()
        saveDialog("Record review — NOT month close",f){
            val name=reviewer.text.toString().trim();val comment=note.text.toString().trim()
            require(name.length in 2..80&&comment.length in 12..500){"Reviewer name 2–80 characters; note 12–500 characters"}
            require(currentAuditReport().fingerprint==r.fingerprint){"Sources changed; refresh and review"}
            val fields=mapOf("month" to r.month,"token" to evidence.token,"fingerprint" to r.fingerprint,"reviewer" to name,"note" to comment,"blockers" to r.blockerCount,"reviews" to r.reviewCount)
            val op:suspend ()->Unit={store.purchase("AUDIT_RECORD",id,fields);if(isAttachedToWindow&&auditMode)loadProfitBridge()}
            op
        }
    }
    private fun shareAuditReview(r:com.example.bookingregister.finance.domain.FinanceV24AuditPolicy.Report,evidence:PmsAuditEvidence){
        host.lifecycleScope.launch{
            try{
                val fresh=PmsAuditEvidence.decode(store.purchase("AUDIT_REVIEW_LIST",null,mapOf("month" to r.month)))
                check(fresh.token==evidence.token&&currentAuditReport().fingerprint==r.fingerprint){"Sources changed; refresh before sharing"}
                if(!isAttachedToWindow||!sessionValid()||!auditMode)return@launch
                val content=buildString{
                    appendLine("FINANCE AUDIT EXCEPTION SUMMARY · ${r.month} · $propertyLabel")
                    appendLine("NOT FINAL CLOSED / NOT CERTIFIED / NOT A STATUTORY RETURN")
                    appendLine("Fingerprint (drift check only): ${r.fingerprint}")
                    appendLine("Open blockers: ${r.blockerCount}; reviews: ${r.reviewCount}")
                    appendLine("Bills: ${money(r.billGrossPaise)}; dues: ${money(r.billDuePaise)}; salary included: ${money(r.salaryGrossPaise)}")
                    appendLine("Tax evidence payable: ${money(r.taxEvidencePayablePaise)}; open: ${money(r.taxEvidenceOpenPaise)}")
                    appendLine("Potential credits (not verified/netted): ${money(r.potentialTaxCreditsPaise)}; separate rent taxes open: ${money(r.rentTaxOpenPaise)}")
                    appendLine("Unposted stock consumption: ${r.stockConsumedPaise?.let(::money)?:"UNAVAILABLE"}")
                    appendLine("PMS revenue evidence: ${money(r.revenueEvidencePaise)}; entry locked: ${r.provisionalLock}")
                    r.issues.forEach{appendLine("${it.severity} | ${it.code} | ${it.detail}")}
                    fresh.receipts.firstOrNull()?.let{appendLine("Latest reviewer: ${it.reviewer}; source matches: ${it.fingerprint==r.fingerprint&&it.token==fresh.token}; note: ${it.note}")}
                    appendLine("Not bank reconciliation, source invoices, audited accounts or GST filing.")
                }
                val send=Intent(Intent.ACTION_SEND).apply{type="text/plain";putExtra(Intent.EXTRA_SUBJECT,"Finance audit exceptions · ${r.month}");putExtra(Intent.EXTRA_TEXT,content)}
                host.startActivity(Intent.createChooser(send,"Share CA review summary"))
            }catch(e:Exception){if(e is CancellationException)throw e;Toast.makeText(host,e.message?:"Review unavailable",Toast.LENGTH_LONG).show()}
        }
    }

    private fun bridgeAllocation(source:PmsProfitBridge.Source,saved:com.example.bookingregister.finance.domain.FinanceV23ProfitBridgePolicy.Assignment?){
        val policy=com.example.bookingregister.finance.domain.FinanceV23ProfitBridgePolicy
        val defaults=saved?.split?:source.suggested?.let(policy::single)
        val f=col()
        fun percentField(hint:String,bps:Int)=edit(hint,java.math.BigDecimal.valueOf(bps.toLong(),2).toPlainString(),6,true)
        val rooms=percentField("Rooms %",defaults?.roomsBps?:0);val kitchen=percentField("Kitchen %",defaults?.kitchenBps?:0);val services=percentField("Services %",defaults?.servicesBps?:0)
        val reason=edit("Allocation basis / reason","",240)
        f.addView(label(source.title+" · "+money(source.amount),15f,true))
        listOf(rooms,kitchen,services,reason).forEach{f.addView(it)}
        val id=UUID.randomUUID().toString()
        saveDialog("Allocate cost",f){
            fun bps(e:EditText)=e.text.toString().trim().toBigDecimal().movePointRight(2).intValueExact()
            val split=com.example.bookingregister.finance.domain.FinanceV23ProfitBridgePolicy.Split(bps(rooms),bps(kitchen),bps(services))
            val why=reason.text.toString().trim();require(why.length in 8..240){"Provide allocation basis of 8–240 characters"}
            val fields=mapOf("month" to bridgeMonth.toString(),"sourceKey" to source.key,"amountPaise" to source.amount,"roomsBps" to split.roomsBps,"kitchenBps" to split.kitchenBps,"servicesBps" to split.servicesBps,"reason" to why)
            val op:suspend ()->Unit={store.purchase("BRIDGE_SAVE",id,fields);if(isAttachedToWindow&&bridgeMode)loadProfitBridge()}
            op
        }
    }

    private fun currentFinancialStart(): Int = LocalDate.now().let { if (it.monthValue >= 4) it.year else it.year - 1 }

    private fun range(): Pair<LocalDate, LocalDate> = when (periodMode) {
        "FY" -> {
            LocalDate.of(financialStart,4,1) to LocalDate.of(financialStart+1,3,31)
        }
        "Custom" -> customFrom to customTo
        else -> month.atDay(1) to month.atEndOfMonth()
    }
    private var activityMode="All"

    private fun renderActivityControls() {
        views.addView(row().apply {
            addView(FinanceUi.label(host, "◷  Recent Activity", 19f, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(FinanceUi.label(host, if (allActivity) "Show less  ›" else "View All  ›", 12f, true, FinanceUi.green).apply {
                setPadding(dp(4), dp(8), dp(3), dp(8))
                isFocusable = true
                setOnClickListener { allActivity = !allActivity; render() }
            })
        })
        views.addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(row().apply {
                listOf("All", "Bills", "Payments", "Advances", "Revenue").forEachIndexed { index, mode ->
                    val selected = activityMode == mode
                    val fill = if (selected) FinanceUi.green else FinanceUi.mint
                    addView(FinanceUi.label(host, mode, 12f, true, if (selected) Color.WHITE else FinanceUi.green).apply {
                        isSingleLine = true
                        gravity = Gravity.CENTER
                        setPadding(dp(13), dp(9), dp(13), dp(9))
                        background = FinanceUi.shape(host, fill, fill, 18)
                        isFocusable = true
                        setOnClickListener { activityMode = mode; allActivity = false; render() }
                    }, LinearLayout.LayoutParams(-2, dp(40)).apply { if (index != 0) marginStart = dp(6) })
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(12) })
    }
    private var allActivity=false
    private fun renderExpenses(data: PmsLedgerSnapshot) {
        if(taxMode){renderTaxEvidence();return}
        if (duesOnly) { renderLifetimeDues(data); return }
        val period = PmsExpensePeriodPicker.Selection(periodMode, month, financialStart, customFrom, customTo)
        PmsExpensePeriodPicker(host) { dialog = it }.render(views, period) {
            if (sessionValid() && section == "Expenses") {
                periodMode = it.mode
                month = it.month
                financialStart = it.financialStart
                customFrom = it.from
                customTo = it.to
                render()
            }
        }
        val controls = card()
        val (from, to) = range()
        val selected = data.bills.filter { it.date in from..to && !it.date.isAfter(LocalDate.now()) }
        val accounts=people
        val selectedCharges=accounts?.charges.orEmpty().filter{!it.isTax&&!it.date.isAfter(LocalDate.now())&&
            (if(periodMode=="Custom")it.date in from..to else it.period in YearMonth.from(from)..YearMonth.from(to))}
        val taxCharges=accounts?.charges.orEmpty().filter{it.period in YearMonth.from(from)..YearMonth.from(to)}
        val legacy=selectedCharges.any{it.legacyBundledTax}
        val totals = FinanceActivityPolicy.totals(selected.map { it.amount to it.paid }+selectedCharges.map{it.amount to it.paid})
        val taxDue = taxCharges.fold(0L) { sum, charge ->
            Math.addExact(Math.addExact(sum, charge.governmentDue), if (charge.isTax) charge.due else 0L)
        }
        val staffDue = selectedCharges.filter { it.kind == "SALARY" || it.kind == "EXIT_BENEFIT" }
            .fold(0L) { sum, charge -> Math.addExact(sum, charge.due) }
        val advanceDate = minOf(to, LocalDate.now())
        val staffAdvances = accounts?.employeeAdvancesAsOf(advanceDate)
        val available = PmsFinanceLedger.availableVendorAdvances(data, advanceDate)
        if (accounts == null) views.addView(label("Supplier totals only until property accounts load.", 12f, color = red))
        if (legacy) views.addView(label("Earlier staging landlord GST was bundled with rent. Those records require reconciliation.", 12f, color = amber))
        views.addView(PmsExpenseSummary(host).render(
            period.label,
            PmsExpenseSummary.Amounts(totals.billed, totals.paid, Math.subtractExact(totals.due, staffDue), staffDue, taxDue),
            PmsExpenseSummary.Advances(advanceDate, available.fold(0L) { sum, advance -> Math.addExact(sum, advance.available) },
                staffAdvances?.fold(0L) { sum, advance -> Math.addExact(sum, advance.available) }),
            pending = data.bills.count { it.stockPending },
            onDues = { duesOnly = true; loadPeople(); render() },
            onPending = ::showPendingStockTasks,
            onAdvances = { showExpenseAdvances(data, accounts, advanceDate, available, staffAdvances) }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(21) })
        if (writable && periodMode == "Month" && month < YearMonth.now()) {
            controls.addView(button("Provisional period controls", false) { periodReview(month) })
        }
        val pendingInvoices=purchaseOrders.orEmpty().filter{it.status=="PENDING_INVOICE"}
        if(pendingInvoices.isNotEmpty())controls.addView(button("Pending invoices · ${pendingInvoices.size}",false){
            val f=col()
            for(order in pendingInvoices){
                f.addView(label("${order.number} · ${order.vendorName}",15f,true))
                f.addView(label("Goods received · invoice not yet posted",12f,color=muted))
                if(writable)f.addView(button("Add invoice",false){dialog?.dismiss();invoiceForm(order)})
            }
            dialog=AlertDialog.Builder(host).setTitle("Pending purchase invoices").setView(ScrollView(host).apply{addView(f)}).setPositiveButton("Close",null).create().also{it.show()}
        })
        if (controls.childCount > 0) views.addView(controls)
        run {
            renderActivityControls()
            if(activityMode=="Revenue"){
                val end=minOf(to,LocalDate.now())
                val facts=reportSource.period(from,end,null)
                views.addView(card().apply{
                    addView(label("Recorded revenue · Booking Register",18f,true))
                    addView(label("Read-only sales, not cash receipts. GST excluded.",12f,color=muted))
                    listOf("Room sales" to facts.roomSales,"Food sales" to facts.foodSales,"Other services" to facts.otherSales,"Total revenue" to facts.totalRevenue).forEach{(name,amount)->
                        addView(row().apply{addView(label(name,14f),LinearLayout.LayoutParams(0,-2,1f));addView(label(amount?.let(::money)?:"—",15f,true,teal))})
                    }
                    if(facts.totalRevenue==null)addView(label("Some revenue records are unavailable for this period.",12f,color=muted))
                })
                return
            }
            if(activityMode!="Bills"){
                val activity = runCatching { PmsFinanceActivity.entries(data, accounts, from, to, LocalDate.now()) }
                    .getOrElse {
                        views.addView(label(it.message ?: "Payments are still syncing", 13f, color = muted))
                        views.addView(button("Refresh Finance", false, ::loadPeople))
                        return
                    }
                val events=activity.filter{e->
                    when (activityMode) {
                        "Payments" -> e.kind in listOf("PAYMENT", "REVERSAL", "ADJUSTMENT")
                        "Advances" -> e.kind in listOf("ADVANCE", "ADJUSTMENT", "REVERSAL")
                        else -> e.kind != "BILL" || expenseStatus == "All" ||
                            data.bills.any { it.id == e.billId && matchesExpenseStatus(it.amount, it.due) } ||
                            accounts?.charges.orEmpty().any { it.id == e.chargeId && matchesExpenseStatus(it.amount, it.due) }
                    }
                }
                for(e in if(allActivity)events else events.take(6))views.addView(card().apply{
                    val sign=if(e.kind in listOf("PAYMENT","ADVANCE","ADJUSTMENT"))"−" else "+"
                    val tint=if(e.kind=="PAYMENT")teal else if(e.kind=="ADVANCE")amber else ink
                    addView(row().apply{
                        addView(label(when(e.kind){"PAYMENT"->"↘";"ADVANCE","ADJUSTMENT"->"↔";else->"▤"},22f,true,tint).apply{minimumWidth=dp(30)})
                        addView(col().apply{setPadding(0,0,0,0);addView(label(e.title,15f,true));addView(label("${e.detail} · ${e.date.format(format)}",12f,color=muted))},LinearLayout.LayoutParams(0,-2,1f))
                        addView(label(sign+money(e.amount)+"  ›",14f,true,tint))
                    })
                    val details=col().apply{
                    addView(label(e.title,18f,true));addView(label("${e.date.format(format)} · ${e.detail} · "+sign+money(e.amount),14f))

                    if(e.kind=="ADJUSTMENT")addView(label("No new cash payment",12f,color=muted))
                    val bill=data.bills.firstOrNull{it.id==e.billId}
                    val charge=accounts?.charges?.firstOrNull{it.id==e.chargeId}
                    if(bill!=null){
                        addView(label("Bill due ${money(bill.due)}",13f,true))
                        if(writable&&bill.due>0)addView(button("Record payment",false){dialog?.dismiss();paymentForm(bill)})
                        if(writable&&bill.stockPending)addView(button("Enter received quantities",false){dialog?.dismiss();directStockForm(bill)})
                        if(writable&&e.kind=="BILL"&&!bill.notes.startsWith("Purchase Order · "))addView(button("Correct manual expense",false){dialog?.dismiss();manualCorrection(bill)})
                    }
                    if(charge!=null&&writable&&charge.due>0)addView(button("Record payment",false){dialog?.dismiss();peoplePayment(charge,false)})
                    if (writable && e.id.startsWith("payment:")) {
                        val id = e.id.removePrefix("payment:")
                        val payment = data.payments.firstOrNull {
                            (it.groupId ?: it.id) == id && it.advanceId == null && it.reversedOn == null
                        }
                        val vendor = data.vendors.firstOrNull { it.id == payment?.vendorId }
                        if (vendor != null) addView(button("Correct recorded payment", false) {
                            dialog?.dismiss()
                            reverseVendorPayment(vendor, id, false)
                        })
                    }
                    if (writable && e.id.startsWith("vendor-batch:")) {
                        val paymentId = e.id.removePrefix("vendor-batch:")
                        val payment = PmsVendorAccountProjection.cash(data, accounts)
                            .firstOrNull { it.vendorBatch && it.id == paymentId && it.reversedOn == null }
                        val vendor = data.vendors.firstOrNull { it.id == payment?.vendorId }
                        if (vendor != null) addView(button("Correct recorded payment", false) {
                            dialog?.dismiss()
                            reverseVendorPayment(vendor, paymentId, false)
                        })
                    }
                    if (writable && e.id.startsWith("advance:")) {
                        val id = e.id.removePrefix("advance:")
                        val advance = data.advances.firstOrNull { it.id == id && it.reversedOn == null && it.allocated == 0L }
                        val vendor = data.vendors.firstOrNull { it.id == advance?.vendorId }
                        if (vendor != null) addView(button("Correct recorded advance", false) {
                            dialog?.dismiss()
                            reverseVendorPayment(vendor, id, true)
                        })
                    }
                    if(writable&&e.id.startsWith("people-payment:")){
                        val pid=e.id.removePrefix("people-payment:")
                        val payment=accounts?.payments?.firstOrNull{(it.groupId?:it.id)==pid&&it.reversedOn==null}
                        if(payment!=null)addView(button("Correct recorded payment",false){dialog?.dismiss();peopleReversal(payment.sourceId,pid,null)})
                    }
                    if(writable&&e.id.startsWith("employee-advance:")){
                        val aid=e.id.removePrefix("employee-advance:")
                        val advance=accounts?.advances?.firstOrNull{it.id==aid&&it.reversedOn==null&&it.available==it.amount}
                        if(advance!=null)addView(button("Correct recorded advance",false){dialog?.dismiss();peopleReversal(advance.sourceId,null,aid)})
                    }
                    }
                    setOnClickListener{
                        (details.parent as? ViewGroup)?.removeView(details)
                        dialog=AlertDialog.Builder(host).setTitle("Activity details").setView(ScrollView(host).apply{addView(details)}).setPositiveButton("Close",null).create().also{it.show()}
                    }
                })
                if (events.isEmpty()) views.addView(FinanceUi.card(host).apply {
                    background = FinanceUi.shape(host, stroke = FinanceUi.referenceEdge, radius = 18)
                    elevation = dp(2).toFloat()
                    setPadding(dp(12), dp(15), dp(12), dp(15))
                    addView(FinanceUi.label(host, "No transactions in this period.", 13f, color = muted))
                })
                if(!allActivity&&events.size>6)views.addView(button("View all ${events.size} activities",false){allActivity=true;render()})
                return
            }
        }
        val displayedBills = selected.filter { matchesExpenseStatus(it.amount, it.due) }
        val displayedCharges = selectedCharges.filter { matchesExpenseStatus(it.amount, it.due) }
        if (displayedBills.isEmpty() && displayedCharges.isEmpty()) views.addView(card().apply { addView(label("No expenses in this period",14f,color=muted)) })
        for (bill in displayedBills.sortedWith(compareByDescending<PmsBill> { it.date }.thenBy { it.id })) {
            views.addView(card().apply {
                val title = if(bill.notes.startsWith("Purchase Order · "))bill.notes.split(" · ").take(2).joinToString(" · ") else catalog.expense.findType(bill.typeCode)?.second?.name ?: bill.typeCode
                val heading = row()
                heading.addView(label(title,16f,true), LinearLayout.LayoutParams(0,-2,1f))
                heading.addView(label(money(bill.amount),17f,true))
                addView(heading)
                addView(label("${bill.vendorName} · ${bill.date.format(format)}",13f,color=muted))
                addView(label("${bill.department} · ${if(bill.gstBill) "GST bill" else "Non-GST bill"}",12f,color=muted))
                addView(label(when {
                    bill.due == 0L -> "Paid"
                    bill.paid == 0L -> "Due ${money(bill.due)}"
                    else -> "Part paid · Due ${money(bill.due)}"
                },14f,true, if(bill.due==0L) teal else red))
                if (bill.stockPending) {
                    addView(label("Stock pending",13f,true,amber))
                    if(writable)addView(button("Enter received quantities",false){directStockForm(bill)})
                }
                if (bill.notes.isNotBlank()) addView(label(bill.notes,13f,color=muted))
                if (writable && bill.due > 0L) addView(button("Record payment",false) { paymentForm(bill) })
                if(writable&&!bill.notes.startsWith("Purchase Order · ")){
                    setOnLongClickListener{manualCorrection(bill);true}
                    addView(button("Correct manual expense",false){manualCorrection(bill)})
                }
            })
        }
        run {
            for(c in displayedCharges.sortedByDescending{it.date})views.addView(card().apply{
                addView(label(c.name+" · "+c.kind,16f,true));addView(label("${c.date.format(format)} · ${money(c.amount)}",14f))
                addView(label("Due ${money(c.due)}",14f,true,if(c.due>0)red else teal))
                if(writable&&c.due>0)addView(button("Record payment",false){peoplePayment(c,false)})
            })
            for(c in taxCharges.filter{it.isTax||it.government>0}.sortedByDescending{it.period})views.addView(card().apply{
                addView(label(c.name+" · "+c.taxMode,16f,true));addView(label("${c.period} · Tax outstanding ${money(c.governmentDue+if(c.isTax)c.due else 0L)}",14f))
                if(writable&&c.isTax&&c.due>0)addView(button("Record landlord GST payment",false){peoplePayment(c,false)})
                if(writable&&c.governmentDue>0)addView(button("Record RCM payment",false){peoplePayment(c,true)})
            })
        }
    }

    private fun periodReview(period:YearMonth){
        if(!sessionValid()||writeJob?.isActive==true)return
        host.lifecycleScope.launch{
            try{
                val result=store.people("PERIOD_REVIEW",null,mapOf("period" to period.toString())) as? Map<*,*> ?: error("Review unavailable")
                if(!isAttachedToWindow||!sessionValid())return@launch
                val locked=result["locked"] as Boolean
                val fingerprint=result["fingerprint"] as String
                val f=col();val reason=edit("Reason (at least 8 characters)","",240)
                f.addView(label("$period · "+if(locked)"Provisionally locked" else "Open",17f,true))
                f.addView(label("${result["records"]} recorded financial entries · Review fingerprint ${fingerprint.take(12)}",13f))
                f.addView(label("This protects manual expenses and dated payments only. It does not close booking revenue, purchase orders, stock, payroll or statutory books.",13f))
                f.addView(reason)
                saveDialog(if(locked)"Reopen month" else "Provisionally lock month",f){peopleAction("SET_PERIOD_LOCK",mapOf("period" to period.toString(),"locked" to !locked,"fingerprint" to fingerprint,"reason" to reason.text.toString()))}
            }catch(ex:Exception){
                if(ex is CancellationException)throw ex
                Toast.makeText(host,ex.message?:"Review unavailable",Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Lifetime due, not restricted by the expense page period. */
    private fun loadTaxEvidence(){
        taxJob?.cancel();taxLoading=true;taxError=null;taxDocs=null;taxHistory=null;render()
        val selectedMonth=taxMonth;val selected=taxSelected
        taxJob=host.lifecycleScope.launch{
            try{
                val docs=PmsTaxDocument.decode(store.purchase("TAX_LIST",null,mapOf("month" to selectedMonth.toString())))
                if(!isAttachedToWindow||!sessionValid()||!taxMode||selectedMonth!=taxMonth)return@launch
                taxDocs=docs
                if(selected!=null){
                    taxSelected=docs.firstOrNull{it.id==selected.id}
                    if(taxSelected!=null)taxHistory=PmsTaxHistory.decode(store.purchase("TAX_HISTORY",null,mapOf("entryId" to selected.id)))
                }
            }catch(e:Exception){if(e is CancellationException)throw e;taxError=e.message?.take(160)?:"Tax evidence unavailable"}
            finally{if(isAttachedToWindow&&taxMode&&selectedMonth==taxMonth){taxLoading=false;render()}}
        }
    }
    private fun renderTaxEvidence(){
        val selected=taxSelected
        views.addView(card().apply{
            addView(button(if(selected==null)"‹ Expenses" else "‹ Tax documents",false){
                if(selected==null){taxMode=false;taxJob?.cancel();render()}
                else{taxSelected=null;loadTaxEvidence()}
            })
            addView(label("Tax evidence register",20f,true,teal))
            addView(label("User-declared supporting evidence only. Not statutory tax computation, ITC claim or filing. Do not re-enter rent GST / RCM.",13f,color=muted))
            if(selected==null)addView(monthSelector(taxMonth){taxMonth=it;loadTaxEvidence()})
            if(taxError!=null)addView(label(taxError.orEmpty(),13f,color=amber))
            if(taxLoading)addView(label("Loading documents…",13f,color=muted))
            if(!taxLoading)addView(button("Refresh",false){loadTaxEvidence()})
            if(writable&&selected==null)addView(button("Record tax document"){taxInput()})
        })
        if(selected!=null){
            views.addView(card().apply{
                addView(label(selected.documentRef+" · "+selected.kind.display,16f,true))
                addView(label("Declared ${money(selected.amount)} · Settled ${money(selected.paid)}",14f))
                taxHistory?.settlements?.forEach{p->
                    addView(label("${p.date} · ${money(p.amount)} · ${p.method} · ${p.reference}"+if(p.voided)" [VOIDED]" else "",13f))
                    if(writable&&!p.voided)addView(button("Void settlement",false){taxCorrection(selected,p)})
                }
                taxHistory?.audit?.forEach{addView(label(it,12f,color=muted))}
            })
            return
        }
        val docs=taxDocs?:return
        val active=docs.filterNot{it.cancelled}
        views.addView(label("${active.size} active documents · Declared ${money(active.sumOf{it.amount})} · Settlement evidence ${money(active.sumOf{it.paid})}",13f,true))
        if(docs.isEmpty())views.addView(label("No documents recorded for $taxMonth",14f,color=muted))
        docs.forEach{d->views.addView(card().apply{
            addView(label(d.kind.display+if(d.cancelled)" [CANCELLED]" else "",15f,true))
            addView(label("${d.property} · ${d.documentRef} · ${d.date.format(format)}",13f,color=muted))
            addView(label("${d.party} · Declared ${money(d.amount)}",14f))
            if(d.kind.payable)addView(label("Recorded settled ${money(d.paid)} · Open ${money(d.open)}",14f,true))
            if(d.gstin.isNotBlank()||d.section.isNotBlank())addView(label(listOf(d.gstin,d.section).filter{it.isNotBlank()}.joinToString(" · "),12f,color=muted))
            if(d.note.isNotBlank())addView(label(d.note,12f,color=muted))
            addView(button("Payments & change history",false){taxSelected=d;loadTaxEvidence()})
            if(writable&&!d.cancelled){
                if(d.kind.payable&&d.open>0)addView(button("Record settlement",false){taxSettle(d)})
                addView(button("Cancel incorrect document",false){taxCorrection(d,null)})
            }
        })}
    }
    private fun taxAction(action:String,fields:Map<String,Any?>):suspend ()->Unit{
        val id=UUID.randomUUID().toString()
        return {store.purchase(action,id,fields);if(isAttachedToWindow&&taxMode)loadTaxEvidence()}
    }
    private fun taxInput(){
        val f=col();val kinds=com.example.bookingregister.finance.domain.FinanceV21TaxEvidencePolicy.Kind.values()
        val kind=spinner(kinds.map{it.display});val party=edit("Customer, supplier or OTA","",100);val ref=edit("Invoice / document reference","",100)
        val date=dateField(minOf(taxMonth.atEndOfMonth(),LocalDate.now()));val amount=edit("Tax amount ₹","",18,true)
        val gstin=edit("Counterparty GSTIN (optional)","",15);val sec=edit("TDS / TCS section","",30);val note=edit("Notes (optional)","",500)
        f.addView(label(propertyLabel,16f,true));listOf(kind,party,ref,date,amount,gstin,sec,note).forEach{f.addView(it)}
        saveDialog("Record tax evidence",f){
            val p=com.example.bookingregister.finance.domain.FinanceV21TaxEvidencePolicy
            val i=com.example.bookingregister.finance.domain.FinanceV21TaxEvidencePolicy.Input(kinds[kind.selectedItemPosition],propertyLabel,date.text.toString(),ref.text.toString(),party.text.toString(),p.rupeesToPaise(amount.text.toString()),gstin.text.toString(),sec.text.toString(),note.text.toString())
            require(p.validate(i)==taxMonth.toString()){"Choose a document date in the selected month"}
            taxAction("TAX_ADD",mapOf("kind" to i.kind.name,"propertyLabel" to i.property,"date" to i.date,"documentRef" to i.documentRef,"party" to i.party,"amountPaise" to i.amountPaise,"gstin" to i.gstin,"section" to i.section,"note" to i.note))
        }
    }
    private fun taxSettle(d:PmsTaxDocument){
        val f=col();val amt=edit("Amount ₹","",18,true);val date=dateField(LocalDate.now());val method=edit("Method","Bank",40);val ref=edit("Bank / challan reference","",100)
        f.addView(label("Outstanding ${money(d.open)}",16f,true));listOf(amt,date,method,ref).forEach{f.addView(it)}
        saveDialog("Record declared settlement",f){
            val p=com.example.bookingregister.finance.domain.FinanceV21TaxEvidencePolicy
            val value=p.rupeesToPaise(amt.text.toString());p.requireSettlement(d.kind,d.amount,d.paid,value)
            require(method.text.toString().trim().length>=2&&ref.text.toString().trim().length>=3){"Payment method and reference required"}
            taxAction("TAX_SETTLE",mapOf("entryId" to d.id,"amountPaise" to value,"date" to date.text.toString(),"method" to method.text.toString(),"reference" to ref.text.toString()))
        }
    }
    private fun taxCorrection(d:PmsTaxDocument,p:PmsTaxSettlement?){
        val f=col();val reason=edit("Correction reason (8–240 characters)","",240)
        f.addView(reason)
        saveDialog(if(p==null)"Cancel tax evidence" else "Void recorded settlement",f){
            val why=reason.text.toString().trim();com.example.bookingregister.finance.domain.FinanceV21TaxEvidencePolicy.requireCorrectionReason(why)
            if(p==null){require(d.paid==0L){"Void recorded settlements before cancelling evidence"};taxAction("TAX_CANCEL",mapOf("entryId" to d.id,"reason" to why))}
            else taxAction("TAX_VOID",mapOf("entryId" to d.id,"settlementId" to p.id,"reason" to why))
        }
    }
    private fun showExpenseAdvances(
        data: PmsLedgerSnapshot, accounts: PmsPeopleSnapshot?, date: LocalDate,
        available: List<PmsVendorAdvance>, staffAdvances: List<PmsAdvance>?
    ) {
        if (!sessionValid()) return
        val detail = col()
        detail.addView(label("Available on ${date.format(format)}", 16f, true))
        available.groupBy { it.vendorId }.forEach { (id, rows) ->
            val name = data.vendors.firstOrNull { it.id == id }?.name
                ?: data.bills.firstOrNull { it.vendorId == id }?.vendorName ?: "Vendor"
            val value = rows.fold(0L) { sum, advance -> Math.addExact(sum, advance.available) }
            detail.addView(FinanceUi.action(host, "$name · ${money(value)}  ›") {
                if (sessionValid()) {
                    dialog?.dismiss()
                    navigate("Vendors")
                    statementVendor = id
                    render()
                }
            })
        }
        if (staffAdvances == null) detail.addView(label("Staff advance balances unavailable", 13f, color = muted))
        else staffAdvances.groupBy { it.sourceId }.forEach { (id, staff) ->
            val value = staff.fold(0L) { sum, advance -> Math.addExact(sum, advance.available) }
            val employee = accounts?.employees.orEmpty().firstOrNull { it.id == id }
            val name = employee?.name ?: staff.first().name
            if (employee == null) detail.addView(label("$name · ${money(value)}", 14f))
            else detail.addView(FinanceUi.action(host, "$name · ${money(value)}  ›") {
                if (sessionValid()) {
                    dialog?.dismiss()
                    openEmployeeProfile(employee, tab = 1)
                }
            })
        }
        if (available.isEmpty() && staffAdvances?.isEmpty() == true) {
            detail.addView(label("No outstanding advance balances.", 14f))
        }
        dialog = AlertDialog.Builder(host).setTitle("Advance paid")
            .setView(ScrollView(host).apply { addView(detail) }).setPositiveButton("Close", null).show()
    }

    private fun renderLifetimeDues(data: PmsLedgerSnapshot) {
        val today = LocalDate.now()
        val accounts = people
        if (accounts == null) {
            views.addView(card().apply {
                addView(label("Full outstanding unavailable until accounts load", 14f, true, red))
                addView(label(if (peopleLoading) "Loading property accounts…" else peopleError ?: "Accounts not loaded", 13f, color = muted))
                if (!peopleLoading) addView(button("Retry", false, ::loadPeople))
            })
            return
        }
        val masters = data.vendors.associateBy { it.id }
        if (!vendorAccountsReady(data, accounts)) return
        val open = data.bills.filter { it.due > 0L && it.date <= today }
        val (assigned, unassigned) = open.partition { it.vendorId.isNotBlank() && it.vendorId != RANDOM_PURCHASE }
        val recurringByVendor = PmsVendorAccountProjection.recurringBills(accounts)
        val vendorIds = assigned.map { it.vendorId }.toSet() + recurringByVendor.keys
        val vendors = vendorIds.mapNotNull { id ->
            val vendor = masters[id]
            val bills = vendorOpenBills(data, accounts, id, today)
            val name = vendor?.name ?: assigned.firstOrNull { it.vendorId == id }?.vendorName
                ?: recurringByVendor[id]?.firstOrNull()?.name ?: return@mapNotNull null
            if (bills.isEmpty()) return@mapNotNull null
            PmsPayeeDuesScreen.Payee(name, staff = false, bills,
                if (writable && vendor != null) ({ vendorPaymentForm(id, name) }) else null)
        }
        val charges = accounts.charges.filter { it.date <= today }
        val linked = PmsVendorAccountProjection.linkedContracts(accounts)
        val scheduled = charges.filter { !it.isTax && it.due > 0L && it.sourceId !in linked }.groupBy { it.sourceId }.map { (id, bills) ->
            val name = bills.first().name
            PmsPayeeDuesScreen.Payee(name, bills.first().kind in setOf("SALARY", "EXIT_BENEFIT"), bills.map {
                val title = catalog.expense.findType(it.typeCode)?.second?.name ?: it.kind
                PmsPayeeDuesScreen.Bill(it.id, title, it.period, it.date, it.dueDate, it.due)
            }, if (writable) ({ peoplePayeeForm(id, name) }) else null)
        }
        val tax = charges.filter { (it.isTax && it.due > 0L) || it.governmentDue > 0L }
        val taxDue = tax.fold(0L) { sum, taxBill ->
            Math.addExact(Math.addExact(sum, taxBill.governmentDue), if (taxBill.isTax) taxBill.due else 0L)
        }
        val unassignedDue = unassigned.fold(0L) { sum, bill -> Math.addExact(sum, bill.due) }
        PmsPayeeDuesScreen(host).render(views, vendors + scheduled, unassignedDue, tax.size, taxDue) {
            openDuesTax(tax)
        }
    }

    private fun openDuesTax(obligations: List<PmsCharge>) {
        val details = col()
        obligations.sortedWith(compareBy<PmsCharge> { it.name }.thenBy { it.date }).forEach { charge ->
            details.addView(card().apply {
                addView(label(charge.name + if (charge.isTax) " · ${charge.taxMode}" else "", 16f, true))
                addView(label("${charge.period} · ${charge.kind} · Due ${money(charge.due)}", 14f))
                if (charge.governmentDue > 0L) addView(label("Government due ${money(charge.governmentDue)}", 14f))
                if (writable && charge.isTax && charge.due > 0L) addView(button("Record landlord GST payment") {
                    dialog?.dismiss()
                    peoplePayment(charge, false)
                })
                if (writable && charge.governmentDue > 0L) addView(button("Record government payment", false) {
                    dialog?.dismiss()
                    peoplePayment(charge, true)
                })
            })
        }
        dialog = AlertDialog.Builder(host).setTitle("Rent GST / RCM")
            .setView(ScrollView(host).apply { addView(details) })
            .setPositiveButton("Close", null).show()
    }

    private fun vendorBillTitle(bill: PmsBill): String =
        if (bill.notes.startsWith("Purchase Order · ")) bill.notes.split(" · ").take(2).joinToString(" · ")
        else catalog.expense.findType(bill.typeCode)?.second?.name ?: bill.typeCode

    private fun peoplePayeeForm(id: String, name: String) {
        if (!writable || !sessionValid()) return
        payeePaymentDialog.show(name, openBills = {
            people?.charges.orEmpty().filter {
                it.sourceId == id && !it.isTax && it.due > 0L && it.date <= LocalDate.now()
            }.map {
                val title = catalog.expense.findType(it.typeCode)?.second?.name ?: it.kind
                PmsPayeeDuesScreen.Bill(it.id, title, it.period, it.date, it.dueDate, it.due)
            }
        }) { operation, payment ->
            store.people("PAY_PEOPLE", operation, paymentFields(payment) + ("sourceId" to id))
            loadPeople()
        }
    }

    private fun vendorPaymentForm(vendorId: String, name: String) {
        if (!writable || !sessionValid()) return
        val current = snapshot ?: return
        val currentPeople = people ?: return
        if (runCatching { PmsVendorAccountProjection.cash(current, currentPeople) }.isFailure) {
            Toast.makeText(host, "One or more payments are still syncing. Refresh Finance.", Toast.LENGTH_LONG).show()
            return
        }
        payeePaymentDialog.show(name, openBills = {
            val ledger = checkNotNull(snapshot) { "Refresh Finance" }
            val accounts = checkNotNull(people) { "Refresh property accounts" }
            vendorOpenBills(ledger, accounts, vendorId, LocalDate.now())
        }) { operation, payment ->
            store.purchase("PAY_VENDOR_ACCOUNT", operation, paymentFields(payment) + ("vendorId" to vendorId))
            loadPeople()
        }
    }

    private fun vendorOpenBills(
        ledger: PmsLedgerSnapshot, people: PmsPeopleSnapshot, vendorId: String, today: LocalDate
    ): List<PmsPayeeDuesScreen.Bill> {
        val direct = ledger.bills.filter { it.vendorId == vendorId && it.due > 0L && it.date <= today }.map {
            PmsPayeeDuesScreen.Bill(it.id, vendorBillTitle(it), YearMonth.from(it.date), it.date, it.date, it.due)
        }
        val recurring = PmsVendorAccountProjection.recurringBills(people)[vendorId].orEmpty()
            .filter { it.due > 0L && it.date <= today }.map {
                PmsPayeeDuesScreen.Bill(PmsVendorAccountProjection.recurringBillId(it.id), recurringBillTitle(it),
                    it.period, it.date, it.dueDate, it.due)
            }
        return direct + recurring
    }

    private fun recurringBillTitle(charge: PmsCharge): String =
        catalog.expense.findType(charge.typeCode)?.second?.name ?: charge.typeCode

    private fun vendorAccountsReady(ledger: PmsLedgerSnapshot, accounts: PmsPeopleSnapshot?): Boolean {
        if (accounts != null && runCatching { PmsVendorAccountProjection.cash(ledger, accounts) }.isSuccess) return true
        views.addView(label(if (peopleLoading) "Loading property accounts…" else "Vendor balances need a refresh", 13f, color = muted))
        if (!peopleLoading) views.addView(button("Refresh Finance", false, ::loadPeople))
        return false
    }

    private fun paymentFields(payment: PmsPayeePaymentDialog.Payment): Map<String, Any?> = mapOf(
        "date" to payment.date.toString(),
        "amount" to payment.amount,
        "method" to payment.method,
        "reference" to payment.reference,
        "allocations" to payment.allocations.map { mapOf("billId" to it.billId, "amountPaise" to it.amountPaise) }
    )

    private fun renderVendors(data: PmsLedgerSnapshot) {
        if (!vendorAccountsReady(data, people)) return
        val accounts = PmsVendorStatement.accounts(data, LocalDate.now(), people, ::recurringBillTitle, ::vendorBillTitle)
        PmsVendorDirectory(
            activity = host,
            accounts = accounts,
            activeContracts = people?.contracts?.count { it.lastMonth == null },
            writable = writable,
            selectedVendor = statementVendor,
            onOpen = { id ->
                statementVendor = id
                scroll.scrollTo(0, 0)
                render()
            },
            onAdd = { vendorForm(null) },
            onEdit = { id -> data.vendors.firstOrNull { it.id == id }?.let(::vendorForm) },
            onRecurringContracts = { navigate("Fixed costs") },
            onPay = { id -> data.vendors.firstOrNull { it.id == id }?.let { vendorPaymentForm(id, it.name) } },
            onRecordAdvance = { id -> data.vendors.firstOrNull { it.id == id }?.let(::vendorAdvanceForm) },
            onAllocateAdvance = ::allocateVendorAdvanceForm,
            onShare = { statement ->
                if (sessionValid()) {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, statement)
                    }
                    host.startActivity(Intent.createChooser(share, "Share vendor ledger"))
                }
            },
            onDownload = { name, csv ->
                val launcher = vendorCsvLauncher
                if (sessionValid() && launcher != null && vendorCsvContents == null) {
                    vendorCsvContents = csv
                    runCatching { launcher.launch(name) }.onFailure {
                        vendorCsvContents = null
                        Toast.makeText(host, "Download failed", Toast.LENGTH_LONG).show()
                    }
                }
            }
        ).render(LinearLayout(host).apply {
            orientation = VERTICAL
            views.addView(this, LinearLayout.LayoutParams(-1, -2))
        })
    }

    private fun reverseVendorPayment(vendor:PmsVendor,id:String,isAdvance:Boolean){
        val f=col();val reason=edit("Specific reversal reason (8+ characters)","",240)
        f.addView(label("Correct an erroneous recorded entry. This does not transfer or refund money. The original entry and its reversal remain in the statement.",14f));f.addView(reason)
        val op=UUID.randomUUID().toString()
        saveDialog("Reverse recorded ${if(isAdvance)"advance" else "payment"}",f){
            val fields=mapOf("vendorId" to vendor.id,"paymentId" to id,"isAdvance" to isAdvance,"reason" to reason.text.toString())
            val task:suspend ()->Unit={store.purchase("REVERSE_VENDOR_PAYMENT",op,fields);loadPeople()}
            task
        }
    }
    private fun vendorAdvanceForm(vendor:PmsVendor) {
        val f=col();val amount=edit("Advance amount (₹)","",18,true);val date=dateField(LocalDate.now())
        val methods=listOf("Bank","UPI","Cash","Other");val method=spinner(methods);val ref=edit("Transaction reference","",240)
        f.addView(label(vendor.name,16f,true))
        listOf(amount,date,method,ref).forEach{f.addView(it)}
        val op=UUID.randomUUID().toString()
        saveDialog("Vendor advance",f){
            val a=PmsFinanceLedger.parseMoney(amount.text.toString());val day=LocalDate.parse(date.text.toString())
            require(!day.isAfter(LocalDate.now()))
            val m=methods[method.selectedItemPosition].let{if(it=="Bank")"Bank transfer" else it};val reference=ref.text.toString().trim()
            val task:suspend ()->Unit={store.purchase("VENDOR_ADVANCE",op,mapOf("vendorId" to vendor.id,"amount" to a,"date" to day.toString(),"method" to m,"reference" to reference))}
            task
        }
    }

    private fun allocateVendorAdvanceForm(advance:PmsVendorAdvance) {
        val ledger = snapshot ?: return
        val accounts = people
        if (!vendorAccountsReady(ledger, accounts) || accounts == null) return
        val today = LocalDate.now()
        val bills = vendorOpenBills(ledger, accounts, advance.vendorId, today).filter { it.dueDate <= today }
            .sortedWith(compareBy<PmsPayeeDuesScreen.Bill> { it.dueDate }.thenBy { it.id })
        if(bills.isEmpty()){Toast.makeText(host,"This vendor has no unpaid bill",Toast.LENGTH_SHORT).show();return}
        dialog = AlertDialog.Builder(host).setTitle("Apply ${money(advance.available)} advance")
            .setItems(bills.map{"${it.title} · ${it.dueDate} · Due ${money(it.due)}"}.toTypedArray()){_,index->
                val bill=bills[index];val limit=minOf(advance.available,bill.due);val f=col()
                val amount=edit("Amount to adjust (₹)",java.math.BigDecimal.valueOf(limit,2).stripTrailingZeros().toPlainString(),18,true)
                f.addView(amount);f.addView(label("Uses an existing advance; no new cash payment will be recorded.",13f,color=muted))
                val op=UUID.randomUUID().toString()
                saveDialog("Allocate to bill",f){
                    val a=PmsFinanceLedger.parseMoney(amount.text.toString());FinanceActivityPolicy.validateSettlement(a,limit)
                    val chargeId = PmsVendorAccountProjection.recurringChargeId(bill.id)
                    val task: suspend () -> Unit = {
                        val fields = mapOf("advanceId" to advance.id, "amount" to a)
                        if (chargeId == null) store.purchase("ALLOCATE_VENDOR_ADVANCE", op, fields + ("billId" to bill.id))
                        else {
                            store.purchase("ALLOCATE_RECURRING_ADVANCE", op, fields + ("chargeId" to chargeId))
                            loadPeople()
                        }
                    }
                    task
                }
            }.setNegativeButton("Cancel",null).show()
    }

    private fun vendorForm(existing:PmsVendor?) {
        val form = col().apply { setPadding(dp(16), dp(12), dp(16), dp(20)) }
        val name = edit("Vendor / landlord legal name", existing?.name.orEmpty(), 120)
        val phone = edit("Phone (optional)", existing?.phone.orEmpty(), 40).apply { inputType = InputType.TYPE_CLASS_PHONE }
        val reason = edit("Reason for updating vendor", "", 240)
        val selected = existing?.typeCodes.orEmpty().toMutableSet()
        val formInk = 0xFF1E2C40.toInt()
        form.addView(FinanceUi.label(host, "VENDOR NAME", 12f, true, formInk)); form.addView(name)
        form.addView(FinanceUi.label(host, "CONTACT NUMBER", 12f, true, formInk)); form.addView(phone)
        gap(form, 12)
        form.addView(FinanceUi.label(host, "SERVICES / EXPENSE CLASSIFICATIONS", 13f, true, formInk))
        form.addView(FinanceUi.label(host, "Select multiple categories, then tick the expense types this vendor normally provides.", 12f, color = formInk))
        gap(form, 8)
        catalog.types.groupBy({ it.first }, { it.second }).forEach { (category, types) ->
            val selectedHere = types.any { it.code in selected }
            val toggle = CheckBox(host).apply { text = category.name; isChecked = selectedHere; textSize = 13f }
            form.addView(toggle)
            val fields = col().apply {
                setPadding(dp(20), 0, 0, dp(5))
                visibility = if (selectedHere) View.VISIBLE else View.GONE
            }
            val boxes = types.map { type ->
                CheckBox(host).apply {
                    text = type.name
                    textSize = 12.5f
                    isChecked = type.code in selected
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected.add(type.code) else selected.remove(type.code)
                    }
                    fields.addView(this)
                }
            }
            toggle.setOnCheckedChangeListener { _, checked ->
                fields.visibility = if (checked) View.VISIBLE else View.GONE
                if (!checked) boxes.forEach { it.isChecked = false }
            }
            form.addView(fields)
        }
        if (existing != null) {
            gap(form, 8)
            form.addView(FinanceUi.label(host, "CHANGE REASON", 12f, true, formInk))
            form.addView(reason)
        }
        gap(form, 8)
        form.addView(FinanceUi.label(host,
            "Catalog-linked groups are added automatically for item-based expense types.", 11f, color = formInk))
        val id = existing?.id ?: UUID.randomUUID().toString()
        val archiveAction = existing?.let { vendor ->
            val caption = if (vendor.archived) "Restore" else "Archive"
            caption to { archiveVendor(vendor) }
        }
        saveDialog(if (existing == null) "New Vendor" else "Edit Vendor", form, neutralAction = archiveAction) {
            val vendorName = name.text.toString().trim()
            val vendorPhone = phone.text.toString().trim()
            val types = selected.toSet()
            val why = reason.text.toString().trim()
            require(vendorName.isNotBlank()) { "Vendor name is required" }
            require(types.isNotEmpty()) { "Choose at least one expense type" }
            require(types.all { catalog.expense.findType(it) != null }) { "An expense type is no longer present in Global Catalog" }
            require(existing == null || why.length >= 5) { "Enter a reason for change" }
            val operation: suspend () -> Unit = {
                store.saveVendor(id, existing, vendorName, vendorPhone, types, existing?.archived == true, why)
            }
            operation
        }
    }

    private fun archiveVendor(vendor: PmsVendor) {
        val archiving = !vendor.archived
        val action = if (archiving) "Archive" else "Restore"
        val form = col()
        form.addView(label("Existing bills and payments are preserved. Stop active recurring agreements before archiving.", 13f))
        val reason = edit("Mandatory reason", "", 240)
        form.addView(reason)
        val operationId = UUID.randomUUID().toString()
        saveDialog("$action ${vendor.name}", form, action) {
            val why = reason.text.toString().trim()
            require(why.length >= 5) { "Enter a reason for change" }
            val operation: suspend () -> Unit = {
                store.purchase("SET_VENDOR_ARCHIVED", operationId, mapOf(
                    "vendorId" to vendor.id, "revision" to vendor.revision, "archived" to archiving, "reason" to why
                ))
            }
            operation
        }
    }

    private fun expenseForm(data: PmsLedgerSnapshot, existing: PmsBill? = null) {
        val editor = PmsExpenseEditor(host, catalog, data, existing,
            onPropertyCategories = ::expenseVisibility,
            onVendorCategories = ::vendorForm)
        val operationId = UUID.randomUUID().toString()
        val billId = existing?.id ?: operationId
        val entryDialog = saveDialog(if (existing == null) "Add Expense" else "Edit Expense", editor.form,
            positiveLabel = if (existing == null) "Save Expense" else "Save Changes") {
            val (record, reason) = editor.bill(billId)
            val operation: suspend () -> Unit = if (existing == null) {
                {
                    store.createBill(operationId, record)
                    if (record.stockPending && sessionValid()) directStockForm(record)
                }
            } else {
                {
                    store.purchase("EDIT_MANUAL_BILL", operationId, mapOf(
                        "billId" to existing.id, "revision" to existing.revision, "reason" to reason,
                        "amount" to record.amount, "openingPaid" to record.openingPaid, "date" to record.date.toString(),
                        "gst" to record.gstBill, "notes" to record.notes, "vendorId" to record.vendorId,
                        "typeCode" to record.typeCode, "department" to record.department
                    ))
                }
            }
            operation
        } ?: return
        expenseEntryDialog = entryDialog
        expenseEditor = editor
        entryDialog.setOnDismissListener {
            if (expenseEntryDialog === entryDialog) {
                expenseEntryDialog = null
                expenseEditor = null
            }
        }
    }

    private fun manualCorrection(bill: PmsBill) {
        val data = snapshot ?: return
        val events = data.payments.filter { it.billId == bill.id }
        if (bill.paid != bill.openingPaid || events.any { it.reversedOn == null } ||
            bill.stockTracked && !bill.stockPending) {
            dialog = AlertDialog.Builder(host).setTitle("Expense correction protected")
                .setMessage("Correct recorded payments or confirmed stock through the ledger first.")
                .setPositiveButton("Close", null).show()
            return
        }
        if (bill.paid > 0 || events.isNotEmpty()) {
            expenseForm(data, bill)
            return
        }
        dialog = AlertDialog.Builder(host).setTitle("Expense correction")
            .setItems(arrayOf("Edit Expense", "Discard erroneous unpaid bill")) { _, selected ->
                if (selected == 0) expenseForm(data, bill) else discardExpense(bill)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun discardExpense(bill: PmsBill) {
        val form = col()
        val reason = edit("Correction reason", "", 240)
        form.addView(label(vendorBillTitle(bill), 15f, true))
        form.addView(reason)
        val operationId = UUID.randomUUID().toString()
        saveDialog("Discard erroneous unpaid bill", form, positiveLabel = "Discard") {
            val evidence = reason.text.toString().trim()
            require(evidence.length >= 3) { "Enter a reason for discarding" }
            val save: suspend () -> Unit = {
                store.purchase("DISCARD_MANUAL_BILL", operationId, mapOf("billId" to bill.id,
                    "revision" to bill.revision, "reason" to evidence))
            }
            save
        }
    }

    private fun paymentForm(bill:PmsBill) {
        val form=col()
        val amount=edit("Payment amount (₹)", "",18,true)
        val date=dateField(LocalDate.now())
        val method=spinner(PmsFinanceLedger.methods)
        val ref=edit("Reference (optional)","",240)
        form.addView(label("Due ${money(bill.due)}",18f,true,red))
        form.addView(amount); form.addView(date); form.addView(method); form.addView(ref)
        val id=UUID.randomUUID().toString()
        saveDialog("Payment · ${bill.vendorName}",form) {
            val a=PmsFinanceLedger.parseMoney(amount.text.toString())
            val d=LocalDate.parse(date.text.toString())
            FinanceActivityPolicy.validateSettlement(a, bill.due)
            require(d in bill.date..LocalDate.now()) { "Check payment date" }
            val m=PmsFinanceLedger.methods[method.selectedItemPosition]
            val r=ref.text.toString().trim()
            val operation: suspend () -> Unit = { store.payBill(id,bill.id,a,d,m,r) }
            operation
        }
    }

    // Purchasing stays within the Finance footer host.
    private fun renderPurchases(data:PmsLedgerSnapshot) {
        if (!orderFilterOpen) {
            if (writable) views.addView(FinanceUi.action(host, "+  Create New Order", primary = true) { orderForm(data) },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            views.addView(FinanceUi.action(host, "▦  Monthly Stock") {
                purchaseMode = "Stock"
                stockMonth = YearMonth.now()
                loadStock()
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })
        }
        val orders=purchaseOrders
        if(orders==null){
            views.addView(label(if(purchaseError)"Purchasing sync unavailable" else "Syncing orders…",14f,color=muted))
            if(purchaseError)views.addView(button("Retry",false){retry()})
            return
        }
        val statuses=listOf("Pending delivery" to "PENDING_DELIVERY","Pending invoice" to "PENDING_INVOICE","Short delivery" to "SHORT_DELIVERY","Drafts" to "DRAFT","Delivered" to "DELIVERED","Cancelled" to "CANCELLED")
        if(!orderFilterOpen){
            views.addView(FinanceUi.label(host, "Orders to complete", 17f, true))
            val waiting = orders.count { it.status in listOf("PENDING_DELIVERY", "PENDING_INVOICE", "SHORT_DELIVERY") }
            views.addView(FinanceUi.label(host, "$waiting orders need attention", 13f, color = muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(10) })
            fun tile(title: String, filter: String, status: String, fill: Int, tint: Int, subtitle: String) = FinanceUi.card(host).apply {
                background = FinanceUi.shape(host, fill, fill)
                minimumHeight = dp(116)
                addView(row().apply {
                    addView(FinanceUi.label(host, orders.count { it.status == status }.toString(), 28f, true, tint),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    addView(FinanceUi.label(host, "›", 24f, true, tint))
                })
                addView(FinanceUi.label(host, title, 15f, true))
                addView(FinanceUi.label(host, subtitle, 12f, color = muted))
                isFocusable = true
                setOnClickListener { orderFilter = filter; orderFilterOpen = true; scroll.scrollTo(0, 0); render() }
            }
            fun pair(first: View, second: View) {
                views.addView(row().apply {
                    addView(first, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(5) })
                    addView(second, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(5) })
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
            pair(
                tile("Pending Delivery", "Pending delivery", "PENDING_DELIVERY", Color.rgb(232, 242, 255), Color.rgb(24, 92, 168), "Awaiting goods"),
                tile("Pending Invoice", "Pending invoice", "PENDING_INVOICE", Color.rgb(255, 246, 223), Color.rgb(148, 93, 0), "Awaiting bill")
            )
            pair(
                tile("Short Delivery", "Short delivery", "SHORT_DELIVERY", Color.rgb(255, 237, 237), Color.rgb(191, 38, 48), "Missing items"),
                tile("Drafts", "Drafts", "DRAFT", FinanceUi.surface, muted, "Not yet placed")
            )
            views.addView(FinanceUi.label(host, "Order history", 17f, true),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
            views.addView(tile("Delivered", "Delivered", "DELIVERED", FinanceUi.mint, FinanceUi.green, "Completed orders & bill references"))
            views.addView(button("Cancelled orders · ${orders.count{it.status=="CANCELLED"}}",false){orderFilter="Cancelled";orderFilterOpen=true;render()})
            return
        }
        val (title, subtitle, emptyMessage) = when (orderFilter) {
            "Drafts" -> Triple("Draft Orders", "Continue a saved order", "No saved drafts.")
            "Pending delivery" -> Triple("Pending Delivery", "Orders awaiting delivery", "No orders are awaiting delivery.")
            "Short delivery" -> Triple("Short Delivery", "Orders with missing items", "No orders currently have missing items.")
            "Pending invoice" -> Triple("Pending Invoice", "Goods received · Awaiting bill", "No orders are waiting for invoices.")
            "Delivered" -> Triple("Delivered", "Completed orders and bills", "No delivered orders yet.")
            else -> Triple("Cancelled Orders", "Order history", "No cancelled orders.")
        }
        innerHeader.setPadding(dp(14), dp(8), dp(14), 0)
        innerHeader.addView(row().apply {
            addView(financeTabLabel("‹", 28f, ink, true).apply {
                contentDescription = "Back"
                setOnClickListener { orderFilterOpen = false; scroll.scrollTo(0,0); render() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(LinearLayout(host).apply {
                orientation = VERTICAL
                addView(FinanceUi.label(host, title, 21f, true))
                addView(FinanceUi.label(host, subtitle, 12f, color = muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        gap(innerHeader, 8)
        views.setPadding(dp(17), dp(5), dp(17), dp(24))
        val selected=orders.filter { it.status==statuses.firstOrNull { s->s.first==orderFilter }?.second }
        if (selected.isEmpty()) views.addView(FinanceUi.card(host).apply {
            addView(FinanceUi.label(host, emptyMessage, 14f, color = muted))
        })
        selected.forEach { order ->
            val (status, color, tint) = when (order.status) {
                "DRAFT" -> Triple("Continue draft", muted, FinanceUi.surface)
                "PENDING_DELIVERY" -> Triple("Receive delivery", FinanceUi.blue, 0xFFE8F2FF.toInt())
                "SHORT_DELIVERY" -> Triple("${order.lines.count { it.outstanding > 0 }} missing items", FinanceUi.red, 0xFFFFEDED.toInt())
                "PENDING_INVOICE" -> Triple("Goods received · Record invoice", FinanceUi.amber, 0xFFFFF6DF.toInt())
                "DELIVERED" -> Triple(order.invoiceAmount?.let(::money) ?: "Delivered", teal, FinanceUi.mint)
                else -> Triple("Cancelled", muted, FinanceUi.surface)
            }
            views.addView(FinanceUi.card(host).apply {
                addView(row().apply {
                    addView(FinanceUi.label(host, order.number, 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(FinanceUi.label(host, "›", 24f, true, teal))
                })
                addView(FinanceUi.label(host, order.vendorName, 15f, true))
                addView(FinanceUi.label(host, "${order.date.format(format)} · ${order.lines.size} items", 12f, color = muted))
                gap(this, 8)
                addView(FinanceUi.label(host, status, 12f, true, color).apply {
                    background = FinanceUi.shape(host, tint, tint, 8)
                    setPadding(dp(8), dp(5), dp(8), dp(5))
                }, LinearLayout.LayoutParams(-2, -2))
                isFocusable = true
                setOnClickListener {
                    when {
                        writable && order.status == "DRAFT" -> orderForm(data, order)
                        writable && order.status in listOf("PENDING_DELIVERY", "SHORT_DELIVERY") -> receiveForm(order)
                        writable && order.status == "PENDING_INVOICE" -> invoiceForm(order)
                        else -> orderDetails(order)
                    }
                }
                addView(staffLink("View / share") { orderDetails(order) })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun orderDetails(order:PmsPurchaseOrder){
        val body=col()
        body.addView(label(order.vendorName,18f,true))
        order.lines.forEach { line ->
            body.addView(label("${line.name} · ${PmsQuantity.format(line.quantity)} ${line.unit}",15f,true))
            body.addView(label("${line.department} · Received ${PmsQuantity.format(line.received)} · Outstanding ${PmsQuantity.format(line.outstanding)} · Unavailable ${PmsQuantity.format(line.unavailable)}",12f,color=muted))
        }
        if(order.status=="SHORT_DELIVERY")body.addView(button("Share remaining quantities",false){shareShortage(order)})
        body.addView(button("Delivery & invoice history",false){orderDeliveryHistory(order)})
        val scroll=ScrollView(host).apply { addView(body) }
        val d=AlertDialog.Builder(host).setTitle(order.number).setView(scroll).setNegativeButton("Close",null)
            .setPositiveButton("Share"){_,_->
                val text=buildString{
                    append("${order.number} · $propertyLabel\n${order.vendorName}\n")
                    order.lines.forEach{append("${it.name} — ${PmsQuantity.format(it.quantity)} ${it.unit}\n")}
                }
                host.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type="text/plain";putExtra(Intent.EXTRA_TEXT,text) },"Share order"))
            }.create()
        dialog=d;d.show()
    }

    private fun shareShortage(order:PmsPurchaseOrder){
        val message=buildString{
            append("${order.number} · $propertyLabel\n${order.vendorName}\nOutstanding quantities:\n")
            order.lines.filter{it.outstanding>0}.forEach{append("${it.name} — ${PmsQuantity.format(it.outstanding)} ${it.unit}\n")}
        }
        host.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply{this.type="text/plain";putExtra(Intent.EXTRA_TEXT,message)},"Share outstanding quantities"))
    }
    private fun orderDeliveryHistory(order:PmsPurchaseOrder){
        host.lifecycleScope.launch{
            try{
                val data=PmsPurchaseDecode.map(store.purchase("ORDER_HISTORY",null,mapOf("orderId" to order.id)))
                if(!isAttachedToWindow||!sessionValid())return@launch
                val f=col()
                val rows=(data["updates"] as? List<*>).orEmpty()
                if(rows.isEmpty())f.addView(label("No detailed delivery updates recorded for this order.",13f))
                rows.forEach{raw->
                    val r=PmsPurchaseDecode.map(raw)
                    f.addView(label("${r["date"]} · ${r["status"]}",14f,true,teal))
                    val inv=r["invoice"] as? Map<*,*>
                    if(inv!=null)f.addView(label((if(r["status"]=="DELIVERED")"Final invoice" else "Provisional invoice · not posted")+" · "+money((inv["amount"] as Number).toLong()),13f))
                    (r["received"] as? List<*>).orEmpty().forEach{line->
                        val l=PmsPurchaseDecode.map(line)
                        f.addView(label("${l["name"]} · ${PmsQuantity.format((l["quantity"] as Number).toLong())} ${l["unit"]}",12f))
                    }
                }
                dialog?.dismiss()
                dialog=AlertDialog.Builder(host).setTitle("Delivery history · ${order.number}").setView(ScrollView(host).apply{addView(f)}).setPositiveButton("Close",null).create().also{it.show()}
            }catch(e:Exception){if(e is CancellationException)throw e;Toast.makeText(host,e.message?:"Delivery history unavailable",Toast.LENGTH_LONG).show()}
        }
    }

    private data class RowFields(val item:HotelPurchaseItem,val unit:Spinner,val dept:Spinner,val qty:EditText,val view:LinearLayout)
    private inner class ItemPicker(private val initialOpening:Boolean=false) {
        val root=col()
        private val pickerGroups=catalog.allGroups.map{it.first}
        private val group=spinner(listOf("All groups")+pickerGroups.map{it.name})
        private val query=edit("Search items · adrak, chinni, doodh","",80)
        private val results=col()
        private val chosen=col()
        private var type:String?=null
        private var items:List<HotelPurchaseItem> = emptyList()
        private val rows=mutableListOf<RowFields>()
        init{
            root.addView(label("Items",16f,true))
            root.addView(group);root.addView(query);root.addView(results);root.addView(chosen)
            group.onItemSelectedListener=listener{showResults()}
            query.addTextChangedListener(object:TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=showResults()
                override fun afterTextChanged(s:Editable?)=Unit
            })
            if(initialOpening)setType(null,true)
        }
        fun setType(value:String?,enabled:Boolean,snapshotGroups:Set<String>?=null){
            type=value;rows.clear();chosen.removeAllViews();items=if(enabled)catalog.physicalItems(value,snapshotGroups).map{if(snapshotGroups!=null)it.copy(active=true) else it} else emptyList()
            showResults()
        }
        private fun showResults(){
            results.removeAllViews()
            val q=query.text.toString()
            val groupId=pickerGroups.getOrNull(group.selectedItemPosition-1)?.id
            val matches=if(q.isBlank()) items.filter{groupId==null||it.categoryId==groupId}
                else FinanceOrderItemSearch.displayedItems(items,groupId,q)
            val available=matches.filter{ item -> initialOpening||rows.none { it.item.id==item.id } }
            available.take(12).forEach { item ->
                results.addView(button("+ ${FinanceOrderItemSearch.displayName(item)}",false){addItem(item)})
            }
            if(available.size>12)results.addView(label("Search to narrow ${available.size} items",12f,color=muted))
        }
        private fun addItem(item:HotelPurchaseItem){
            if(rows.size>=200)return
            val wrapper=card()
            val title=row()
            title.addView(label(item.name,15f,true),LinearLayout.LayoutParams(0,-2,1f))
            val remove=button("Remove",false){}
            title.addView(remove);wrapper.addView(title)
            val default=if(initialOpening)catalog.unit(item) else catalog.purchaseUnit(item)
            val unitOptions=FinancePurchaseUnitPolicy.options(catalog.unit(item),default)
            val unit=spinner(unitOptions)
            val defaultOwner=PmsStockDepartment.owner(item.categoryId,item.id)
            val choices=listOf("Choose stock department")+stockOwners
            val dept=spinner(choices).apply{setSelection((defaultOwner?.let{choices.indexOf(it)} ?: 0).coerceAtLeast(0))}
            val qty=edit("Quantity","",18,true)
            wrapper.addView(qty);wrapper.addView(unit);wrapper.addView(dept)
            val fields=RowFields(item,unit,dept,qty,wrapper)
            rows.add(fields);chosen.addView(wrapper)
            remove.setOnClickListener{rows.remove(fields);chosen.removeView(wrapper);showResults()}
            showResults()
        }
        fun values(allowEmpty:Boolean=false):List<Map<String,Any?>> {
            require(allowEmpty||rows.isNotEmpty()){"Add at least one item"}
            return rows.map{
                require(it.dept.selectedItemPosition>0){"Choose department for ${it.item.name}"}
                val qty=PmsQuantity.parse(it.qty.text.toString(),decimals=if(initialOpening)6 else 3)
                mapOf("itemId" to it.item.id,"unit" to it.unit.selectedItem.toString(),
                    "department" to stockOwners[it.dept.selectedItemPosition-1],"quantity" to qty)
            }
        }
    }
    private fun fullItemFlow(header:LinearLayout,itemsFor:()->List<HotelPurchaseItem>,
                             groupsFor:()->List<HotelPurchaseCategory>,reviewLabel:String,confirmLabel:String,
                             reviewContext:()->String,initialLines: List<PmsPurchaseLine> = emptyList(),
                             supplier: Spinner? = null,
                             vendorName: String = "",
                             backToStock: (() -> Unit)? = null,
                             orderNumber: String? = null,
                             prepareDraft: ((List<Map<String, Any?>>) -> (suspend () -> Unit))? = null,
                             prepare:(List<Map<String,Any?>>)->(suspend ()->Unit)){
        if(!writable||!sessionValid())return
        itemDialog?.dismiss()
        val d=Dialog(host, android.R.style.Theme_Material_Light_NoActionBar)
        itemDialog=d
        val purchaseOrder = prepareDraft != null
        val quantities=linkedMapOf<String,Double>();val units=linkedMapOf<String,String>();val departments=linkedMapOf<String,String>()
        initialLines.forEach { line ->
            quantities[line.itemId] = line.quantity / 1_000_000.0
            units[line.itemId] = line.unit
            departments[line.itemId] = line.department
        }
        var group:String?=null;var query=""
        val outer=LinearLayout(host).apply { orientation=VERTICAL; setBackgroundColor(Color.WHITE) }
        ViewCompat.setOnApplyWindowInsetsListener(outer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(dp(10) + bars.left, dp(8) + bars.top, dp(10) + bars.right, dp(6) + maxOf(bars.bottom, keyboard.bottom))
            insets
        }
        val page=LinearLayout(host).apply{orientation=VERTICAL}
        val pickerHeader = LinearLayout(host).apply {
            orientation = VERTICAL
            addView(row().apply {
                addView(financeTabLabel("‹", 30f, ink, false).apply {
                    contentDescription = if (purchaseOrder) "Back to pending orders" else "Back to stock confirmation"
                    setOnClickListener { d.dismiss(); backToStock?.invoke() }
                }, LinearLayout.LayoutParams(dp(38), dp(48)))
                if (supplier != null) {
                    addView(supplier, LinearLayout.LayoutParams(0, dp(45), 1f))
                } else {
                    addView(FinanceUi.label(host, vendorName, 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(financeTabLabel("×", 22f, ink, true).apply {
                        contentDescription = "Close"
                        setOnClickListener { d.dismiss() }
                    }, LinearLayout.LayoutParams(dp(45), dp(48)))
                }
            })
            addView(header)
        }
        outer.addView(pickerHeader)
        outer.addView(page,LinearLayout.LayoutParams(-1,0,1f))
        lateinit var picker:()->Unit
        var returnToItems: (() -> Unit)? = null
        fun review(){
            val chosen=FinanceSharedItemSelectionPolicy.selectedLines(itemsFor(),quantities,units)
            if (chosen.isEmpty()) {
                Toast.makeText(host, "Add at least one item", Toast.LENGTH_SHORT).show()
                return
            }
            page.removeAllViews();pickerHeader.visibility=View.GONE
            if (purchaseOrder) {
                page.addView(row().apply {
                    addView(financeTabLabel("‹", 28f, ink, true).apply {
                        contentDescription = "Back"
                        setOnClickListener { returnToItems?.invoke() }
                    }, LinearLayout.LayoutParams(dp(48), dp(48)))
                    addView(LinearLayout(host).apply {
                        orientation = VERTICAL
                        addView(FinanceUi.label(host, reviewLabel, 21f, true))
                        addView(FinanceUi.label(host, "Check items and quantities", 12f, color = muted))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                })
                gap(page, 8)
            } else {
                page.addView(button("‹  Back to items", false) { returnToItems?.invoke() }, LinearLayout.LayoutParams(-1, dp(46)))
                gap(page, 8)
                page.addView(FinanceUi.label(host, reviewLabel, 20f, true))
                page.addView(FinanceUi.label(host, "Already purchased · only received quantities enter stock", 12f, color = muted).apply {
                    setPadding(dp(4), dp(3), dp(4), dp(8))
                })
                page.addView(FinanceUi.label(host, reviewContext(), 13f, true))
                gap(page, 10)
            }
            val list = LinearLayout(host).apply {
                orientation = VERTICAL
                if (purchaseOrder) setPadding(dp(3), dp(5), dp(3), dp(24))
            }
            page.addView(ScrollView(host).apply { isFillViewport = true; addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
            if (purchaseOrder) {
                list.addView(FinanceUi.card(host).apply {
                    addView(FinanceUi.label(host, "Supplier", 12f, color = muted))
                    addView(FinanceUi.label(host, reviewContext(), 17f, true))
                    orderNumber?.let { addView(FinanceUi.label(host, it, 13f, true, teal)) }
                })
                gap(list, 9)
            }
            val entries = LinearLayout(host).apply { orientation = VERTICAL }
            list.addView(entries)
            data class ReviewLine(val item: HotelPurchaseItem, val quantity: EditText)
            val owners=mutableListOf<ReviewLine>()
            val total=FinanceUi.label(host, "Total Items: ${chosen.size}",16f,true)
            fun counter(symbol: String, description: String, change: () -> Unit) =
                financeTabLabel(symbol, 18f, teal, true).apply {
                    contentDescription = description
                    isFocusable = true
                    background = FinanceUi.shape(host, FinanceUi.mint, FinanceUi.mint, 10)
                    setOnClickListener { change() }
                }
            chosen.forEach{(item,q)->
                val wrapper=LinearLayout(host).apply { orientation=VERTICAL }
                val quantity=edit("Quantity",java.math.BigDecimal.valueOf(q).stripTrailingZeros().toPlainString(),18,true).apply{gravity=Gravity.CENTER;setSelectAllOnFocus(true)}
                units[item.id] = item.unit
                val unit = FinanceUi.label(host, "", 12f, true, teal).apply {
                    minimumHeight = dp(28)
                    isFocusable = true
                    fun display(value: String) {
                        text = "$value ▾"
                        contentDescription = "Purchase unit: $value. Change unit"
                    }
                    display(item.unit)
                    setOnClickListener { anchor ->
                        PopupMenu(host, anchor).apply {
                            FinancePurchaseUnitPolicy.options(catalog.unit(item), units.getValue(item.id)).forEach { value ->
                                menu.add(value).setOnMenuItemClickListener { units[item.id] = value; display(value); true }
                            }
                        }.show()
                    }
                }
                PmsStockDepartment.owner(item.categoryId,item.id)?.let { departments.putIfAbsent(item.id, it) }
                val dept = FinanceUi.label(host, "", 12f, true, teal).apply {
                    minimumHeight = dp(28)
                    isFocusable = true
                    fun display(value: String?) {
                        text = (value ?: "Choose stock department") + " ▾"
                        contentDescription = "Stock department for ${item.name}: ${value ?: "not selected"}"
                    }
                    display(departments[item.id])
                    setOnClickListener { anchor ->
                        PopupMenu(host, anchor).apply {
                            stockOwners.forEach { owner ->
                                menu.add(owner).setOnMenuItemClickListener { departments[item.id] = owner; display(owner); true }
                            }
                        }.show()
                    }
                }
                val fields=ReviewLine(item,quantity)
                owners.add(fields)
                wrapper.addView(row().apply{
                    addView(LinearLayout(host).apply {
                        orientation = VERTICAL
                        addView(FinanceUi.label(host,item.name,14f,true))
                        addView(unit)
                        addView(dept)
                    },LinearLayout.LayoutParams(0,-2,1f))
                    fun change(delta:Int){
                        val n=(quantity.text.toString().toBigDecimalOrNull()?:java.math.BigDecimal.ZERO).add(java.math.BigDecimal.valueOf(delta.toLong())).max(java.math.BigDecimal.ZERO)
                        quantity.setText(n.stripTrailingZeros().toPlainString())
                    }
                    addView(counter("−", "Decrease ${item.name} quantity") { change(-1) }, LinearLayout.LayoutParams(dp(38), dp(42)))
                    addView(quantity,LinearLayout.LayoutParams(dp(58),-2))
                    addView(counter("+", "Increase ${item.name} quantity") { change(1) }, LinearLayout.LayoutParams(dp(38), dp(42)))
                    addView(counter("×", "Remove ${item.name}") {
                        owners.remove(fields);entries.removeView(wrapper);quantities.remove(item.id);units.remove(item.id);departments.remove(item.id)
                        total.text="Total Items: ${owners.size}"
                    }, LinearLayout.LayoutParams(dp(38), dp(42)).apply { marginStart = dp(4) })
                })
                rule(wrapper)
                entries.addView(wrapper)
            }
            val actions = if (purchaseOrder) list else page
            if (purchaseOrder) { gap(actions, 12); actions.addView(total); gap(actions, 12) }
            returnToItems = {
                try {
                    owners.forEach { field ->
                        val value=PmsQuantity.parse(field.quantity.text.toString(),allowZero=true)
                        if(value==0L){quantities.remove(field.item.id);units.remove(field.item.id);departments.remove(field.item.id)}
                        else {
                            quantities[field.item.id]=value/1_000_000.0
                        }
                    }
                    picker()
                }catch(e:Exception){Toast.makeText(host,e.message?:"Check quantities",Toast.LENGTH_LONG).show()}
            }
            fun addSaveAction(caption: String, primary: Boolean, build: (List<Map<String,Any?>>) -> (suspend () -> Unit)) {
                actions.addView(FinanceUi.action(host, caption, primary) {
                    try {
                    val lines=owners.mapNotNull{field->
                        val qty=PmsQuantity.parse(field.quantity.text.toString(),allowZero=true,decimals=3)
                        if(qty==0L)null else {
                            val owner = departments[field.item.id]?.takeIf { it in stockOwners }
                                ?: error("Choose department for ${field.item.name}")
                            mapOf("itemId" to field.item.id,"unit" to units.getValue(field.item.id),"department" to owner,"quantity" to qty)
                        }
                    }
                    require(lines.isNotEmpty()){"Add at least one item"}
                    val task=build(lines)
                    val confirm=col().apply{addView(label("Confirm ${lines.size} items for $propertyLabel",16f,true))}
                    saveDialog(caption, confirm, positiveLabel = caption) { {task();d.dismiss()} }
                    } catch (e: Exception) {
                        Toast.makeText(host, e.message ?: "Check quantities", Toast.LENGTH_LONG).show()
                    }
                })
            }
            fun addMore(caption: String) = actions.addView(FinanceUi.action(host, caption) { returnToItems?.invoke() })
            if (prepareDraft != null) {
                addSaveAction(confirmLabel, true, prepare)
                gap(actions, 8)
                addSaveAction("Save Draft", false, prepareDraft)
                gap(actions, 8)
                addMore("+ Add More Items")
            } else {
                gap(actions, 10)
                addMore("Add More Items")
                gap(actions, 8)
                addSaveAction(confirmLabel, true, prepare)
            }
        }
        picker={
            returnToItems = null
            page.removeAllViews();pickerHeader.visibility=View.VISIBLE
            FinanceSharedItemPicker(host).render(page,groupsFor(),itemsFor(),quantities,units,group,query,
                "$reviewLabel  →",{g,q->group=g;query=q},preferredUnit={catalog.purchaseUnit(it)},onReview={review()})
        }
        // Replace selections when the supplier or expense type changes.
        header.tag={quantities.clear();units.clear();departments.clear();group=null;query="";picker()}
        d.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && returnToItems != null) {
                returnToItems?.invoke(); true
            } else false
        }
        d.setContentView(outer);d.show();d.window?.setLayout(-1,-1)
        d.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, outer).apply {
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = true
            }
        }
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        ViewCompat.requestApplyInsets(outer)
        d.setOnDismissListener{if(itemDialog===d)itemDialog=null}
        picker()
        if (orderNumber != null) review()
    }
    private fun orderForm(data:PmsLedgerSnapshot, draft: PmsPurchaseOrder? = null){
        val vendors=data.vendors.filter{v->!v.archived&&catalog.allowed(v).any{catalog.config(it.second.code).groupIds.isNotEmpty()}}
        if(vendors.isEmpty()){Toast.makeText(host,"Add a vendor with purchase expense types first",Toast.LENGTH_LONG).show();return}
        val header=col()
        val vendorIndex = vendors.indexOfFirst { it.id == draft?.vendorId }
        if (draft != null && vendorIndex < 0) {
            Toast.makeText(host, "Restore the draft vendor and expense type before continuing.", Toast.LENGTH_LONG).show()
            return
        }
        val initialVendor = vendorIndex.coerceAtLeast(0)
        val vendor=spinner(vendors.map{it.name}).apply { setSelection(initialVendor) }
        val type=spinner(listOf("Select expense type"))
        val department=spinner(FinanceGlobalCatalogDefaults.departments)
        val date=dateField(draft?.date ?: LocalDate.now())
        var types=catalog.allowed(vendors[initialVendor]).filter{catalog.config(it.second.code).groupIds.isNotEmpty()}
        type.adapter=adapter(types.map{it.second.name})
        val initialType = types.indexOfFirst { it.second.code == draft?.typeCode }
        if (draft != null && initialType < 0) {
            Toast.makeText(host, "The draft's expense type is no longer available for this vendor.", Toast.LENGTH_LONG).show()
            return
        }
        type.setSelection(initialType.coerceAtLeast(0))
        val selectedDepartment = draft?.department ?: types.getOrNull(initialType.coerceAtLeast(0))?.let { catalog.config(it.second.code).department }
        department.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(selectedDepartment).coerceAtLeast(0))
        val orderOptions = LinearLayout(host).apply {
            orientation = VERTICAL
            visibility = View.GONE
            addView(type)
            addView(row().apply {
                addView(department, LinearLayout.LayoutParams(0, -2, 1f))
                addView(date, LinearLayout.LayoutParams(0, -2, 1f))
            })
        }
        header.addView(FinanceUi.label(host, "Order details  ▾", 12f, true, teal).apply {
            setPadding(dp(4), dp(4), dp(4), dp(8))
            isFocusable = true
            setOnClickListener {
                orderOptions.visibility = if (orderOptions.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        })
        header.addView(orderOptions)
        val id=UUID.randomUUID().toString()
        val draftOperation = UUID.randomUUID().toString()
        val chosenType={types.getOrNull(type.selectedItemPosition)?.second?.code}
        fun fields(lines: List<Map<String, Any?>>): Map<String, Any?> {
            val v=vendors[vendor.selectedItemPosition];val t=chosenType()?:error("Select expense type")
            val payload = mapOf("vendorId" to v.id, "typeCode" to t, "department" to department.selectedItem.toString(),
                "date" to date.text.toString(), "lines" to lines)
            return if (draft == null) payload else payload + mapOf("draftId" to draft.id, "revision" to draft.revision)
        }
        fullItemFlow(header,
            {chosenType()?.let{catalog.physicalItems(it).map{item->item.copy(unit=catalog.unit(item))}}.orEmpty()},{catalog.groups},
            "Review Order","Place Order & Share",{vendors[vendor.selectedItemPosition].name},
            initialLines = draft?.lines.orEmpty(),
            supplier = vendor,
            orderNumber = draft?.number,
            prepareDraft = { lines ->
                val payload = fields(lines)
                val save: suspend () -> Unit = {
                    store.purchase("SAVE_ORDER_DRAFT", draftOperation, payload)
                    orderFilter = "Drafts"
                    orderFilterOpen = true
                    render()
                    Toast.makeText(host, "Draft saved", Toast.LENGTH_SHORT).show()
                }
                save
            }) { lines ->
            val v = vendors[vendor.selectedItemPosition]
            val t = chosenType() ?: error("Select expense type")
            val fields = fields(lines)
            val task:suspend ()->Unit={
                val result=store.purchase("PLACE",id,fields) as? Map<*,*>
                orderFilter="Pending delivery";orderFilterOpen=true;render()
                val number=(result?.get("serial") as? Number)?.toLong()?.let{"PO-"+it.toString().padStart(4,'0')}
                if(number!=null&&sessionValid())runCatching{
                    val names=catalog.physicalItems(t).associateBy{it.id}
                    val message=buildString{
                        appendLine("$number · ${v.name}");appendLine(propertyLabel)
                        lines.forEach{line->appendLine("${names[line["itemId"].toString()]?.name?:line["itemId"]} · ${PmsQuantity.format(line["quantity"] as Long)} ${line["unit"]}")}
                    }
                    host.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply{this.type="text/plain";putExtra(Intent.EXTRA_TEXT,message)},"Share purchase order"))
                }
            }
            task
        }
        var vPos=vendor.selectedItemPosition;var tPos=type.selectedItemPosition
        vendor.onItemSelectedListener=listener{
            if(vendor.selectedItemPosition!=vPos){
                vPos=vendor.selectedItemPosition
                types=catalog.allowed(vendors[vPos]).filter{catalog.config(it.second.code).groupIds.isNotEmpty()}
                type.adapter=adapter(types.map{it.second.name});tPos=0;type.setSelection(0)
                (header.tag as? Function0<*>)?.invoke()
            }
        }
        type.onItemSelectedListener=listener{
            if (type.selectedItemPosition != tPos) {
                chosenType()?.let { department.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(catalog.config(it).department).coerceAtLeast(0)) }
                tPos = type.selectedItemPosition
                (header.tag as? Function0<*>)?.invoke()
            }
        }
    }
    private inner class InvoiceFields(private val required:Boolean=false){
        val root=LinearLayout(host).apply { orientation=VERTICAL }
        private val received=CheckBox(host).apply { text="Vendor invoice received"; isChecked=required }
        private val amount=edit("Enter actual invoice amount","",18,true).apply {
            textSize = 19f
            background = FinanceUi.shape(host, FinanceUi.surface, radius = 16)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        private val gst=spinner(listOf("GST bill received?","Yes","No"))
        private val date=dateField(LocalDate.now())
        private val note=edit("Invoice reference (optional)","",240)
        private val verified=CheckBox(host).apply{text="I checked the amount against the vendor invoice"}
        init{
            if (!required) root.addView(received)
            val fields = LinearLayout(host).apply {
                orientation = VERTICAL
                addView(FinanceUi.label(host, "Actual vendor invoice amount (₹)", 14f, true))
                addView(amount, LinearLayout.LayoutParams(-1, dp(52)))
                addView(gst)
                addView(date)
                addView(note)
                addView(verified)
                visibility = if (required) View.VISIBLE else View.GONE
            }
            root.addView(fields)
            if (!required) root.addView(FinanceUi.label(host,
                "No invoice? Leave unchecked. Goods receipts and their dates are saved regardless.", 11f, color = muted))
            received.setOnCheckedChangeListener { _, enabled -> fields.visibility = if (enabled) View.VISIBLE else View.GONE }
        }
        fun value():Map<String,Any>?{
            if(!received.isChecked)return null
            require(gst.selectedItemPosition>0){"Select GST bill status"}
            if(required)require(verified.isChecked){"Confirm the invoice amount was checked"}
            return mapOf("amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"gst" to (gst.selectedItemPosition==1),
                "date" to date.text.toString(),"note" to note.text.toString().trim(),"verified" to verified.isChecked)
        }
    }
    private fun receiveForm(order:PmsPurchaseOrder){
        val form=col().apply { setPadding(dp(16), dp(12), dp(16), dp(20)) }
        val date=dateField(LocalDate.now())
        form.addView(FinanceUi.label(host, "${order.vendorName}   ·   ${order.number}", 13f, color = muted))
        form.addView(FinanceUi.label(host, order.date.format(format), 12f, color = muted))
        gap(form, 14)
        val first=order.status=="PENDING_DELIVERY"
        fun actionText(complete: Boolean) = if (complete) "Mark Delivered & Close" else "Save Short Delivery"
        var receiptDialog: AlertDialog? = null
        val receiving = PmsPurchaseReceivingForm(host, order) { complete ->
            receiptDialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.text = actionText(complete)
        }
        form.addView(receiving.view)
        gap(form, 14)
        form.addView(FinanceUi.label(host, "ACTUAL RECEIPT DATE", 12f, true, muted))
        form.addView(date)
        val invoice=InvoiceFields()
        form.addView(invoice.root)
        val id=UUID.randomUUID().toString()
        receiptDialog = saveDialog(if (first) "Receive Goods" else "Short Delivery", form,
            positiveLabel = actionText(receiving.complete()), negativeLabel = "Back") {
            val lines=receiving.values()
            val inv=invoice.value()
            if(receiving.complete()&&inv!=null)require(inv["verified"]==true){"Confirm the invoice amount was checked"}
            val fields=mapOf("orderId" to order.id,"revision" to order.revision,"date" to date.text.toString(),"lines" to lines,"invoice" to inv)
            val op:suspend ()->Unit={
                val result=PmsPurchaseDecode.map(store.purchase("RECEIVE",id,fields))
                orderFilter=when(result["status"]){"DELIVERED"->"Delivered";"PENDING_INVOICE"->"Pending invoice";"CANCELLED"->"Cancelled";else->"Short delivery"}
                if(isAttachedToWindow&&section=="Purchase")render()
            }
            op
        }
        receiptDialog?.window?.setLayout(-1, -1)
    }
    private fun invoiceForm(order:PmsPurchaseOrder){
        val invoice=InvoiceFields(true);val id=UUID.randomUUID().toString()
        val form = col().apply {
            setPadding(dp(18), dp(12), dp(18), dp(12))
            addView(FinanceUi.label(host, order.vendorName, 16f, true))
            gap(this, 6)
            addView(FinanceUi.label(host, "Goods received · ${order.number}", 12f, color = muted))
            gap(this, 14)
            addView(invoice.root)
        }
        saveDialog("Invoice Received",form,positiveLabel="Record Invoice & Close"){
            val fields=mapOf("orderId" to order.id,"revision" to order.revision,"invoice" to requireNotNull(invoice.value()))
            val op:suspend ()->Unit={store.purchase("INVOICE",id,fields);orderFilter="Delivered";if(isAttachedToWindow)render()}
            op
        }
    }
    private fun showPendingStockTasks() {
        if (!sessionValid()) return
        val bills = snapshot?.bills.orEmpty().filter { it.stockPending }.sortedByDescending { it.date }
        if (bills.isEmpty()) {
            Toast.makeText(host, "No active stock tasks found", Toast.LENGTH_LONG).show()
            return
        }
        val list = LinearLayout(host).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val pendingStock = AlertDialog.Builder(host).setTitle("Pending stock quantities (${bills.size})")
            .setView(ScrollView(host).apply { addView(list) }).setNegativeButton("Close", null).create()
        list.addView(FinanceUi.label(host, "All periods · Select a bill to enter quantities", 13f, color = FinanceUi.muted))
        for (bill in bills) {
            list.addView(FinanceUi.card(host).apply {
                addView(FinanceUi.label(host, vendorBillTitle(bill), 15f, true))
                addView(FinanceUi.label(host, money(bill.amount), 19f, true))
                addView(FinanceUi.label(host, bill.date.toString(), 12f, color = FinanceUi.muted))
                if (writable) addView(FinanceUi.action(host, "Enter quantities  ›") {
                    pendingStock.dismiss()
                    if (sessionValid()) {
                        val current = snapshot?.bills?.firstOrNull { it.id == bill.id && it.stockPending }
                        if (current != null) directStockForm(current)
                        else Toast.makeText(host, "This stock task has changed. Refresh Finance.", Toast.LENGTH_LONG).show()
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        dialog = pendingStock
        pendingStock.show()
    }

    private fun directStockForm(bill:PmsBill){
        val form=col().apply{
            setPadding(dp(18), dp(14), dp(18), dp(14))
            addView(FinanceUi.label(host,catalog.expense.findType(bill.typeCode)?.second?.name?:bill.typeCode,19f,true))
            gap(this,5)
            addView(FinanceUi.label(host,bill.vendorName+" · "+money(bill.amount),14f,color=muted))
            gap(this,11)
            addView(FinanceUi.label(host,"Confirm what physically arrived. Saving the expense alone does not increase stock.",14f,color=muted))
            gap(this,15)
        }
        fun choice(title:String,description:String,action:()->Unit){
            form.addView(LinearLayout(host).apply{
                orientation=VERTICAL
                background=FinanceUi.shape(host, radius=14)
                setPadding(dp(14),dp(15),dp(14),dp(14))
                addView(FinanceUi.label(host,title,16f,true));gap(this,5)
                addView(FinanceUi.label(host,description,12f,color=muted))
                isFocusable=true
                setOnClickListener{dialog?.dismiss();action()}
            })
            gap(form,9)
        }
        choice("1  Enter Items Now","Record each item and received quantity. Creates one direct stock receipt."){directStockEntry(bill)}
        choice("2  Complete Later","Keep this expense in the Stock Pending list until quantities are confirmed."){
            Toast.makeText(host,"Saved to Stock Pending",Toast.LENGTH_SHORT).show()
        }
        choice("3  Attach Received Purchase Order","Link a matching delivered order and retain its original stock receipt."){
            showDeliveredOrderPicker(bill)
        }
        dialog=AlertDialog.Builder(host).setTitle("Stock confirmation").setView(ScrollView(host).apply{addView(form)}).setNegativeButton("Close",null).create().also{it.show()}
    }

    private fun showDeliveredOrderPicker(bill: PmsBill) {
        if (!writable || !sessionValid()) return
        val orders = purchaseOrders
        val reason = when {
            bill.vendorId == RANDOM_PURCHASE || snapshot?.vendors?.none { it.id == bill.vendorId } != false ->
                "Select the same registered vendor used on the delivered Purchase Order."
            orders == null -> "Purchase orders are not synced. Refresh Finance."
            else -> null
        }
        val matches = orders.orEmpty().filter { order ->
            order.status == "DELIVERED" && order.linkedManualBillId == null && order.vendorId == bill.vendorId &&
                order.invoiceAmount == bill.amount && order.lines.any { it.received > 0 }
        }.sortedWith(compareByDescending<PmsPurchaseOrder> { it.date }.thenBy { it.id })
        if (reason != null || matches.isEmpty()) {
            dialog = AlertDialog.Builder(host).setTitle("No matching delivered Purchase Orders")
                .setMessage(reason ?: "No unlinked delivered order from this vendor has a final bill of ${money(bill.amount)}.")
                .setPositiveButton("OK", null).show()
            return
        }
        var picked = -1
        val picker = AlertDialog.Builder(host)
            .setTitle("Delivered PO · ${matches.size} matching ${money(bill.amount)}")
            .setSingleChoiceItems(matches.map { "PO: ${it.number}\n${it.vendorName}  |  ${money(bill.amount)}" }.toTypedArray(), -1) { _, position ->
                picked = position
            }
            .setNegativeButton("Cancel", null).setPositiveButton("Review selected PO", null).create()
        picker.setOnShowListener {
            picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val order = matches.getOrNull(picked)
                if (order == null) {
                    Toast.makeText(host, "Select the correct Purchase Order first", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                picker.dismiss()
                val form = col()
                form.addView(label("Vendor: ${order.vendorName}\nOrder no: ${order.number}\nFinal bill: ${money(bill.amount)}\nExpense: ${money(bill.amount)}", 14f))
                form.addView(label("Attach this order to the expense? The existing receipt stays in stock and the manual bill remains in the payable register.", 14f))
                val operation = UUID.randomUUID().toString()
                saveDialog("Confirm Purchase Order", form, positiveLabel = "Attach") {
                    val fields = mapOf("billId" to bill.id, "billRevision" to bill.revision,
                        "orderId" to order.id, "orderRevision" to order.revision)
                    val save: suspend () -> Unit = {
                        store.purchase("LINK_DELIVERED_ORDER", operation, fields)
                        Toast.makeText(host, "Selected Purchase Order linked. Stock receipts are unchanged.", Toast.LENGTH_LONG).show()
                    }
                    save
                }
            }
        }
        dialog = picker
        picker.show()
    }

    private fun directStockEntry(bill:PmsBill){
        var receivedOn = bill.date
        val header=LinearLayout(host).apply { orientation = VERTICAL }
        header.addView(financeTabLabel("Received date: $receivedOn  ▾", 14f, ink, true).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            background = FinanceUi.shape(host, 0xFFF7F7FB.toInt(), 0xFFF7F7FB.toInt(), 7)
            setOnClickListener {
                pickDate(receivedOn) { date -> receivedOn = date; text = "Received date: $date  ▾" }
            }
        }, LinearLayout.LayoutParams(-1, dp(44)))
        gap(header, 7)
        val id=UUID.randomUUID().toString()
        val items=catalog.physicalItems(bill.typeCode,bill.stockGroups).map{it.copy(active=true,unit=catalog.unit(it))}
        fullItemFlow(header,{items},{catalog.allGroups.map{it.first}},"Review Received Items","Confirm Received Stock",
            { "Received: $receivedOn" }, vendorName = bill.vendorName, backToStock = { directStockForm(bill) }) { lines ->
            val fields=mapOf("billId" to bill.id,"date" to receivedOn.toString(),"lines" to lines)
            val task:suspend ()->Unit={store.purchase("DIRECT_STOCK",id,fields)}
            task
        }
    }

    private fun loadStock(){
        stockJob?.cancel();stockPreview=null;stockCost=null;stockCostError=null;stockError=null;stockLoading=true;countTexts.clear();stockDept="All departments"
        stockDraftDirty = false
        stockDraftSubmission = null
        render()
        val selected=stockMonth
        stockJob=host.lifecycleScope.launch {
            try {
                val preview=PmsPurchaseDecode.preview(store.purchase("PREVIEW",null,mapOf("month" to selected.toString())))
                if(!sessionValid()||!isAttachedToWindow||selected!=stockMonth)return@launch
                stockPreview=preview
                preview.rows.forEach{r->r.closing?.let{countTexts[r.key]=PmsQuantity.format(it)}}
                if(showStockCost&&preview.closed){
                    try{
                        val cost=PmsStockValuation.decode(store.purchase("VALUATION",null,mapOf("month" to selected.toString())))
                        if(sessionValid()&&selected==stockMonth&&isAttachedToWindow)stockCost=cost
                    }catch(e:Exception){if(e is CancellationException)throw e;stockCostError=e.message?.take(160) ?: "Cost evidence unavailable"}
                }
            }catch(e:Exception){
                if(e is CancellationException)throw e
                stockError=e.message?.take(160) ?: "Stock unavailable"
            }finally {
                if(selected==stockMonth&&isAttachedToWindow){stockLoading=false;if(section=="Purchase"&&purchaseMode=="Stock")render()}
            }
        }
    }
    private fun renderStock(){
        innerHeader.setPadding(dp(12), dp(8), dp(12), 0)
        innerFooter.setPadding(dp(17), 0, dp(17), dp(8))
        stockStatus = null
        val p = stockPreview
        val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
        innerHeader.addView(row().apply {
            addView(financeTabLabel("‹", 30f, ink, true).apply {
                contentDescription = "Back to inventory"
                setOnClickListener { leaveMonthlyStock() }
            }, LinearLayout.LayoutParams(dp(43), dp(53)))
            addView(LinearLayout(host).apply {
                orientation = VERTICAL
                addView(FinanceUi.label(host, "Monthly Stock", 22f, true))
                addView(FinanceUi.label(host, "Count stock by department", 12f, color = muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(financeTabLabel("⋮", 25f, ink, true).apply {
                contentDescription = "Stock Ledger actions"
                setOnClickListener { anchor ->
                    PopupMenu(host, anchor).apply {
                        if (writable && p?.canAmendOpening == true) menu.add("Opening stock").setOnMenuItemClickListener {
                            afterStockDraftSaved { amendOpening(p) }; true
                        }
                        if (p?.closed == true) menu.add("Closing stock").setOnMenuItemClickListener {
                            showApprovedStock(p); true
                        }
                        if (writable && p?.canAmendClosing == true) menu.add("Correct approved closing").setOnMenuItemClickListener {
                            amendClosing(p); true
                        }
                        if (p?.closed == true) menu.add(if (showStockCost) "Physical quantities" else "Stock cost evidence").setOnMenuItemClickListener {
                            showStockCost = !showStockCost
                            if (showStockCost) loadStock() else render()
                            true
                        }
                        menu.add("Refresh").setOnMenuItemClickListener { refreshMonthlyStock(); true }
                    }.show()
                }
            }, LinearLayout.LayoutParams(dp(43), dp(53)))
        })
        innerHeader.addView(row().apply {
            setPadding(0, dp(12), 0, dp(9))
            addView(financeTabLabel("‹", 24f, teal, true).apply {
                contentDescription = "Previous month"
                setOnClickListener { changeStockMonth(stockMonth.minusMonths(1)) }
            }, LinearLayout.LayoutParams(dp(45), dp(46)))
            addView(financeTabLabel(stockMonth.format(monthFormat), 16f, ink, true).apply {
                setOnClickListener {
                    pickDate(stockMonth.atDay(1)) { changeStockMonth(YearMonth.from(it)) }
                }
            }, LinearLayout.LayoutParams(0, dp(46), 1f))
            addView(financeTabLabel("›", 24f, teal, true).apply {
                contentDescription = "Next month"
                setOnClickListener { changeStockMonth(stockMonth.plusMonths(1)) }
            }, LinearLayout.LayoutParams(dp(45), dp(46)))
        })
        if(p==null){
            views.addView(card().apply {addView(label(if(stockLoading)"Loading stock…" else stockError ?: "Load monthly stock",14f,color=muted))
                if(!stockLoading)addView(button("Load"){loadStock()})})
            return
        }
        stockStatus=FinanceUi.label(host, when {
            p.closed -> p.approvedByName.takeIf { it.isNotBlank() }?.let { "APPROVED · $it" } ?: "APPROVED"
            stockRevision!=null&&stockRevision!=p.revision->"Stock changed · Refresh before saving"
            stockDraftDirty -> "Draft counts waiting to save"
            p.openingReady -> stockDraftStatus()
            !p.initialSet->"Set initial opening stock"
            else->"Close ${p.expected} first"
        }, 12f, true, if (p.closed) teal else muted).apply { setPadding(dp(6), dp(5), dp(6), dp(10)) }
        stockStatus?.setOnClickListener { if (stockDraftDirty) saveStockDraft() }
        innerHeader.addView(stockStatus)
        if (p.pending > 0) innerHeader.addView(FinanceUi.label(host,
            "${p.pending} expenses need stock quantities. Complete Stock Pending in Expenses before final approval.",
            12f, true, FinanceUi.amber))
        when {
            writable && !p.initialSet -> {
                innerHeader.addView(FinanceUi.label(host,
                    "First month? Enter actual stock on the first day of ${stockMonth.format(monthFormat)}.", 12f, color = muted))
                innerHeader.addView(FinanceUi.action(host, "Set opening stock", true) { initialForm(p) })
            }
            p.closed -> innerHeader.addView(FinanceUi.action(host, "View approved count ›") { showApprovedStock(p) })
            p.expected.isNotBlank() && p.expected != stockMonth.toString() -> {
                val required = YearMonth.parse(p.expected)
                innerHeader.addView(FinanceUi.action(host, "Close ${required.format(monthFormat)} first ›") { changeStockMonth(required) })
            }
            p.canCount && writable -> innerHeader.addView(FinanceUi.action(host, "Review & close · ${stockMonth.format(monthFormat)}", true) {
                if (p.pending > 0) Toast.makeText(host, "Complete stock pending expenses first", Toast.LENGTH_LONG).show()
                else afterStockDraftSaved { closeStockMonth() }
            })
            p.openingReady -> innerHeader.addView(FinanceUi.label(host,
                "Closing opens on ${stockMonth.atEndOfMonth().format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))}.",
                12f, color = muted))
        }
        if(p.closed&&showStockCost){renderStockCost();return}
        val stockItems = catalog.items.associateBy { it.id }
        fun itemOwner(line: PmsStockRow) = p.ownerOverrides[line.itemId]?.takeIf { it in stockOwners }
            ?: HotelStockDepartmentPolicy.department(stockItems[line.itemId]?.categoryId, line.itemId)
        val departments = listOf(HotelStockDepartmentPolicy.ALL) + HotelStockDepartmentPolicy.order
        val filter = spinner(departments).apply {
            contentDescription = "Choose department"
            setSelection(departments.indexOf(stockDept).coerceAtLeast(0))
        }
        val search = edit("Search stock item", stockSearch, 100).apply {
            background = FinanceUi.shape(host, FinanceUi.surface, FinanceUi.referenceEdge, 10)
        }
        innerHeader.addView(filter, LinearLayout.LayoutParams(-1, dp(48)))
        innerHeader.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(11) })
        val list = LinearLayout(host).apply { orientation = VERTICAL }
        val changeOwner: ((PmsStockRow) -> Unit)? = if (writable && !p.closed) { line ->
            afterStockDraftSaved { changeStockOwner(line, itemOwner(line)) }
        } else null
        val table = PmsMonthlyStockTable(host, p, !p.closed && p.canCount && writable, countTexts,
            owner = ::itemOwner, matchesName = { line, query ->
                line.name.contains(query, ignoreCase = true) ||
                    stockItems[line.itemId]?.synonyms.orEmpty().any { it.contains(query, ignoreCase = true) }
            }, onOwnerChanged = changeOwner) { key, value ->
            countTexts[key] = value
            stockDraftDirty = true
            stockStatus?.text = "Saving draft counts…"
            saveStockDraft()
        }
        innerHeader.addView(table.header())
        views.addView(list)
        fun drawRows() = table.render(list, stockDept, stockSearch)
        filter.onItemSelectedListener = listener {
            val chosen = departments.getOrNull(filter.selectedItemPosition) ?: return@listener
            if (stockDept != chosen) {
                stockDept = chosen
                drawRows()
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                stockSearch = s.toString()
                drawRows()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        drawRows()
        if (!p.closed && writable) innerFooter.addView(FinanceUi.label(host,
            "Type in Close. Blank = not counted; 0 = none left. Drafts auto-save. Tap item name to change department.",
            11f, color = muted).apply { setPadding(0, dp(12), 0, dp(4)) })
    }

    private fun showApprovedStock(preview: PmsStockPreview) {
        val content = col().apply { setPadding(dp(16), dp(8), dp(16), dp(16)) }
        if (preview.approvedByName.isNotBlank()) content.addView(label("Approved by ${preview.approvedByName}", 14f, true))
        preview.rows.forEach { line ->
            simpleLine(content, line.name, line.closing?.let { "${PmsQuantity.format(it)} ${line.unit}" } ?: "—")
        }
        dialog = AlertDialog.Builder(host).setTitle("Approved closing stock · ${preview.month}")
            .setView(ScrollView(host).apply { addView(content) }).setNegativeButton("Close", null).show()
    }
    private fun renderStockCost(){
        val cost=stockCost
        views.addView(card().apply{
            addView(label("Stock cost review",20f,true,teal))
            addView(label("Review only · Periodic weighted average. Manual documentary cost evidence is not a posted expense or certified COGS.",13f,color=muted))
            if(cost==null){addView(label(if(stockLoading)"Loading cost evidence…" else stockCostError ?: "Cost evidence unavailable",13f,color=amber));return@apply}
            if(cost.blocked)addView(label("Receipts changed after stock approval. Reconcile stock before valuation.",13f,true,amber))
            if(cost.locked)addView(label("Period provisionally locked",13f,true,amber))
            val totals=cost.totals()
            if(totals!=null){
                addView(label("Opening ${money(totals.openingPaise)} · Receipts ${money(totals.receivedPaise)}",14f))
                addView(label("Closing ${money(totals.closingPaise)} · Indicative consumption ${money(totals.consumedPaise)}",15f,true,teal))
            }else addView(label("Monetary total withheld · Missing/stale evidence or changed receipts",13f,true,amber))
        })
        cost?.lines?.forEach{line->
            val q=line.quantity
            views.addView(card().apply{
                addView(label("${q.name} · ${q.unit}",15f,true))
                addView(label("Opening ${q.opening} + Received ${q.received} − Closing ${q.closing}",13f,color=muted))
                val v=line.value(cost.fingerprint)
                addView(label(if(v!=null)"Consumed ${v.consumedQuantity} · ${money(v.consumedValuePaise)}" else if(line.evidence!=null)"Stale cost evidence — review again" else "Missing cost and invoice evidence",14f,true,if(v!=null)teal else amber))
                if(writable&&!cost.blocked&&!cost.locked)addView(button(if(line.evidence==null)"Enter cost" else "Review cost",false){stockCostForm(cost,line)})
            })
        }
    }
    private fun stockCostForm(cost:PmsStockValuation,line:PmsStockCostLine){
        val p=com.example.bookingregister.finance.domain.FinanceV22StockCostPolicy
        val q=line.quantity;val old=line.evidence;val form=col()
        fun rate(v:Long?)=v?.let{java.math.BigDecimal.valueOf(it,2).toPlainString()}.orEmpty()
        val opening=edit("Opening unit cost ₹",rate(old?.openingUnitPaise),22,true)
        val receipt=edit("Receipt unit cost ₹",rate(old?.receivedUnitPaise),22,true)
        val openingRef=edit("Opening supporting reference",old?.openingReference.orEmpty(),160)
        val receiptRef=edit("Purchase invoice / reference",old?.receivedReference.orEmpty(),160)
        val reason=edit("Evidence / correction reason","",240)
        form.addView(label("${q.name} · ${q.unit}",16f,true))
        if(q.opening>0){form.addView(opening);form.addView(openingRef)}
        if(q.received>0){form.addView(receipt);form.addView(receiptRef)}
        form.addView(reason)
        val id=UUID.randomUUID().toString()
        saveDialog("Stock cost evidence",form){
            val evidence=com.example.bookingregister.finance.domain.FinanceV22StockCostPolicy.Evidence(if(q.opening>0)p.rupeesToPaise(opening.text.toString()) else null,if(q.received>0)p.rupeesToPaise(receipt.text.toString()) else null,openingRef.text.toString().trim(),receiptRef.text.toString().trim())
            p.value(q,evidence)
            val why=reason.text.toString().trim();require(why.length in 8..240){"Enter evidence/correction reason of 8–240 characters"}
            val fields=mapOf("month" to cost.month,"fingerprint" to cost.fingerprint,"itemId" to q.itemId,"reason" to why,"evidence" to mapOf("openingUnitPaise" to evidence.openingUnitPaise,"receivedUnitPaise" to evidence.receivedUnitPaise,"openingReference" to evidence.openingReference,"receivedReference" to evidence.receivedReference))
            val op:suspend ()->Unit={store.purchase("SAVE_COST",id,fields);if(isAttachedToWindow)loadStock()}
            op
        }
    }
    private fun initialForm(p:PmsStockPreview){
        val form=col();val picker=ItemPicker(true)
        form.addView(label("Opening stock · ${p.month}",18f,true))
        if(p.firstMonth.isNotBlank())form.addView(label("First recorded activity · ${p.firstMonth}",13f,color=muted))
        form.addView(label("Add existing stock, or leave empty only if beginning with zero.",13f,color=muted))
        form.addView(picker.root)
        val id=UUID.randomUUID().toString()
        saveDialog("Set initial opening",form){
            val fields=mapOf("month" to p.month.toString(),"lines" to picker.values(true))
            val op:suspend ()->Unit={store.purchase("INITIAL",id,fields);if(isAttachedToWindow)loadStock()}
            op
        }
    }
    private fun amendOpening(p:PmsStockPreview){
        val form=col();val picker=ItemPicker(true);val reason=edit("Correction reason","",240)
        form.addView(label("Replace the complete initial opening. Include every existing item and its corrected quantity.",14f,color=muted))
        p.rows.filter{it.opening>0}.forEach{form.addView(label("${it.name} · ${PmsQuantity.format(it.opening)} ${it.unit}",13f))}
        form.addView(picker.root);form.addView(reason)
        val id=UUID.randomUUID().toString()
        saveDialog("Edit opening",form){
            val why=reason.text.toString().trim();require(why.length>=5){"Enter a meaningful correction reason"}
            val fields=mapOf("month" to p.month.toString(),"revision" to p.revision,"lines" to picker.values(true),"reason" to why)
            val op:suspend ()->Unit={store.purchase("AMEND_OPENING",id,fields);if(isAttachedToWindow)loadStock()}
            op
        }
    }
    private fun amendClosing(p:PmsStockPreview){
        val form=col();val manager=edit("Approving manager","",120);val reason=edit("Correction reason","",240)
        val inputs=p.rows.map{r->
            form.addView(label("${r.name} · ${r.unit} · Available ${PmsQuantity.format(r.opening+r.received)}",13f))
            r to edit("Closing quantity",r.closing?.let(PmsQuantity::format).orEmpty(),22,true).also{form.addView(it)}
        }
        form.addView(manager);form.addView(reason)
        val id=UUID.randomUUID().toString()
        saveDialog("Correct closing",form){
            val why=reason.text.toString().trim();val approver=manager.text.toString().trim()
            require(why.length>=5&&approver.isNotBlank()){"Enter approving manager and correction reason"}
            val counts=inputs.map{(r,e)->val q=PmsQuantity.parse(e.text.toString(),true,6);require(q<=r.opening+r.received){"Closing exceeds available: ${r.name}"};mapOf("key" to r.key,"quantity" to q)}
            val fields=mapOf("month" to p.month.toString(),"revision" to p.revision,"counts" to counts,"reason" to why,"manager" to approver)
            val op:suspend ()->Unit={store.purchase("AMEND_CLOSING",id,fields);if(isAttachedToWindow)loadStock()}
            op
        }
    }
    private fun changeStockMonth(target: YearMonth) {
        val first = stockPreview?.takeIf { it.initialSet }?.firstMonth?.takeIf { it.isNotBlank() }?.let(YearMonth::parse)
        if (target > YearMonth.now() || target < (first ?: YearMonth.of(2020, 1))) return
        afterStockDraftSaved {
            stockMonth = target
            loadStock()
        }
    }

    private fun leaveMonthlyStock() = afterStockDraftSaved {
        purchaseMode = "Orders"
        stockJob?.cancel()
        scroll.scrollTo(0, 0)
        render()
    }

    private fun refreshMonthlyStock() {
        if (!stockDraftDirty || stockDraftJob?.isActive == true) {
            afterStockDraftSaved(::loadStock)
            return
        }
        dialog = AlertDialog.Builder(host).setTitle("Reload saved counts?")
            .setMessage("Edits that have not saved will be discarded.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reload") { _, _ -> loadStock() }.show()
    }

    private fun stockDraftStatus(): String {
        val saved = countTexts.values.count { it.isNotBlank() }
        return if (saved == 0) "Opening stock ready · Month open" else "$saved draft counts saved · Month open"
    }

    private fun changeStockOwner(line: PmsStockRow, currentOwner: String) {
        val preview = stockPreview ?: return
        val form = col()
        val owners = spinner(stockOwners).apply { setSelection(stockOwners.indexOf(currentOwner).coerceAtLeast(0)) }
        form.addView(owners)
        val id = UUID.randomUUID().toString()
        saveDialog("Department for ${line.name}", form) {
            val chosen = stockOwners[owners.selectedItemPosition]
            val operation: suspend () -> Unit = {
                store.purchase("SET_STOCK_OWNER", id, mapOf("month" to preview.month.toString(), "itemId" to line.itemId,
                    "owner" to chosen, "expectedOwner" to preview.ownerOverrides[line.itemId].orEmpty()))
                if (isAttachedToWindow && sessionValid() && stockMonth == preview.month) loadStock()
            }
            operation
        }
    }

    private fun afterStockDraftSaved(action: () -> Unit) {
        if (!stockDraftDirty && stockDraftJob?.isActive != true) {
            action()
        } else {
            stockDraftContinuation = action
            saveStockDraft()
        }
    }

    private fun stockCountFields(preview: PmsStockPreview, closing: Boolean): Map<String, Any> {
        require(stockRevision == null || stockRevision == preview.revision) { "Stock changed. Refresh before saving." }
        val counts = preview.rows.mapNotNull { row ->
            val raw = countTexts[row.key].orEmpty()
            if (raw.isBlank()) {
                require(!closing) { "Count ${row.name}, including zero" }
                null
            } else {
                val amount = PmsQuantity.parse(raw, true, 6)
                require(amount <= Math.addExact(row.opening, row.received)) { "${row.name}: closing exceeds available" }
                mapOf("key" to row.key, "quantity" to amount)
            }
        }
        return mapOf("month" to preview.month.toString(), "revision" to preview.revision,
            "draftRevision" to preview.draftRevision, "counts" to counts)
    }

    private fun saveStockDraft() {
        if (stockDraftJob?.isActive == true || !stockDraftDirty || !sessionValid()) return
        stockDraftJob = host.lifecycleScope.launch {
            var saved = false
            try {
                do {
                    delay(300)
                    val preview = stockPreview ?: return@launch
                    if (!isAttachedToWindow || !sessionValid() || !preview.canCount || preview.closed) return@launch
                    val submission = stockDraftSubmission ?: StockDraftSubmission(UUID.randomUUID().toString(),
                        stockCountFields(preview, closing = false), countTexts.toMap()).also { stockDraftSubmission = it }
                    verifyWrite()
                    store.purchase("SAVE_DRAFT", submission.operationId, submission.fields)
                    if (!isAttachedToWindow || !sessionValid() || stockPreview !== preview) return@launch
                    stockPreview = preview.copy(draftRevision = preview.draftRevision + 1)
                    stockDraftSubmission = null
                    stockDraftDirty = countTexts != submission.input
                } while (stockDraftDirty)
                stockStatus?.text = stockDraftStatus()
                saved = true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                stockStatus?.text = "Draft not saved · Tap to retry"
                Toast.makeText(host, error.message?.take(160) ?: "Stock count could not be saved", Toast.LENGTH_LONG).show()
            } finally {
                val action = stockDraftContinuation
                stockDraftContinuation = null
                stockDraftJob = null
                if (saved && isAttachedToWindow && sessionValid()) action?.invoke()
            }
        }
    }

    private fun closeStockMonth() {
        val preview = stockPreview ?: return
        if (writeJob?.isActive == true || !sessionValid()) return
        val fields = try {
            stockCountFields(preview, closing = true)
        } catch (error: Exception) {
            Toast.makeText(host, error.message ?: "Check quantities", Toast.LENGTH_LONG).show()
            return
        }
        val operationId = UUID.randomUUID().toString()
        val empty = preview.rows.count { PmsQuantity.parse(countTexts.getValue(it.key), true, 6) == 0L }
        val details = col().apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(FinanceUi.label(host, "${preview.rows.size} stock lines counted · $empty empty.", 14f, true))
            addView(FinanceUi.label(host, "Confirm all deliveries through the last day of the month have been recorded. Remaining stock carries into next month.", 13f, color = muted))
        }
        val manager = edit("Manager name", "", 120).apply { setSingleLine() }
        details.addView(manager)
        saveDialog("Approve month-end count", details, positiveLabel = "Approve & Close", negativeLabel = "Back") {
            val name = manager.text.toString().trim()
            require(name.isNotBlank()) { "Enter the manager name" }
            val task: suspend () -> Unit = {
                store.purchase("CLOSE", operationId, fields + ("manager" to name))
                if (isAttachedToWindow && section == "Purchase" && purchaseMode == "Stock" && stockMonth == preview.month) loadStock()
            }
            task
        }
    }

    private fun accountingRuleHistory(){
        if(!sessionValid())return
        host.lifecycleScope.launch{
            try{
                val result=PmsPurchaseDecode.map(store.purchase("RULE_LIST",null,emptyMap()))
                if(!isAttachedToWindow||!sessionValid())return@launch
                val content=col()
                content.addView(label("Pending CA proposals only. No rule is approved or applied; no tax rates are bundled.",13f,true,amber))
                val rows=(result["proposals"] as? List<*>).orEmpty()
                if(rows.isEmpty())content.addView(label("No proposals submitted yet.",13f))
                rows.forEach{raw->
                    val r=PmsPurchaseDecode.map(raw)
                    content.addView(label("${r["typeCode"]} · ${r["ruleKind"]} · v${r["revisionNumber"]}",15f,true,teal))
                    content.addView(label("${r["status"]} · From ${r["effectiveFrom"]}",12f))
                    content.addView(label("Proposed: ${r["proposedValue"]} → ${r["proposedGroup"]}",13f))
                    content.addView(label("Source: ${r["sourceReference"]}",12f))
                    content.addView(label("Reason: ${r["reason"]}",12f))
                }
                val builder=AlertDialog.Builder(host).setTitle("Accounting Standards & Tax Rules")
                    .setView(ScrollView(host).apply{addView(content)}).setNegativeButton("Close",null)
                if(writable)builder.setPositiveButton("New proposal"){_,_->accountingRuleForm()}
                dialog=builder.create().also{it.show()}
            }catch(e:Exception){if(e is CancellationException)throw e;Toast.makeText(host,e.message?:"Proposal history unavailable",Toast.LENGTH_LONG).show()}
        }
    }
    private fun accountingRuleForm(){
        val f=col();val entries=catalog.expense.allTypes
        val type=spinner(entries.map{"${it.first.name} · ${it.second.name}"})
        val kind=spinner(listOf("CA ledger mapping","GST/TDS policy note"))
        val hint=label("",12f,color=muted)
        type.onItemSelectedListener=listener{hint.text="Master mapping hint: ${entries[type.selectedItemPosition].second.accountingHint} (unverified seed)"}
        val proposed=edit("Proposed ledger / policy note","",160)
        val group=edit("Proposed statutory group / tax domain","",100)
        val effective=edit("Effective from (YYYY-MM-DD)",LocalDate.now().toString(),10).apply{
            isFocusable=false;isClickable=true
            setOnClickListener{
                val d=LocalDate.parse(text.toString())
                DatePickerDialog(host,{_,y,m,day->setText(LocalDate.of(y,m+1,day).toString())},d.year,d.monthValue-1,d.dayOfMonth).show()
            }
        }
        val source=edit("CA reference / notification","",240)
        val reason=edit("Reason","",240)
        listOf<View>(type,kind,hint,proposed,group,effective,source,reason,label("Pending review only. Nothing will be applied to accounts.",13f,true,amber)).forEach{f.addView(it)}
        val id=UUID.randomUUID().toString()
        saveDialog("Save pending proposal",f){
            val selected=entries[type.selectedItemPosition].second
            val p=FinanceDemoAccountingRuleProposal(id,selected.code,if(kind.selectedItemPosition==0)FinanceDemoAccountingRulePolicy.LEDGER else FinanceDemoAccountingRulePolicy.TAX,0,selected.accountingHint,proposed.text.toString().trim(),group.text.toString().trim(),effective.text.toString(),source.text.toString().trim(),reason.text.toString().trim(),FinanceDemoAccountingRulePolicy.PENDING,System.currentTimeMillis())
            FinanceDemoAccountingRulePolicy.validate(p)
            val fields=mapOf("typeCode" to p.typeCode,"ruleKind" to p.ruleKind,"previousMappingHint" to p.previousMappingHint,"proposedValue" to p.proposedValue,"proposedGroup" to p.proposedGroup,"effectiveFrom" to p.effectiveFrom,"sourceReference" to p.sourceReference,"reason" to p.reason,"status" to p.status)
            val task:suspend ()->Unit={store.purchase("RULE_SUBMIT",id,fields);Toast.makeText(host,"Proposal saved; not approved or applied",Toast.LENGTH_LONG).show()}
            task
        }
    }

    private fun loadCatalogDefaults(){
        if(!isAttachedToWindow||!sessionValid())return
        catalogJob?.cancel()
        catalogJob=host.lifecycleScope.launch{
            try{
                val raw=store.purchase("CATALOG_DEFAULTS",null,emptyMap())
                if(!isAttachedToWindow||!sessionValid())return@launch
                val visibility=store.purchase("VISIBILITY_LIST",null,emptyMap())
                if(!isAttachedToWindow||!sessionValid())return@launch
                catalog.loadDefaults(raw);catalog.loadVisibility(visibility);catalogDefaultsReady=true;catalogDefaultsError=null
                expenseEditor?.refreshCategories()
            }catch(e:Exception){if(e is CancellationException)throw e;catalogDefaultsError=e.message?.take(120)?: "Catalog preferences unavailable"}
            if(isAttachedToWindow&&section=="Catalog")render()
        }
    }
    private fun catalogPreference(kind:String,key:String,name:String,options:List<String>,current:String){
        val revision=catalog.preferenceRevision(kind,key)
        val f=col()
        f.addView(label(name,16f,true))
        f.addView(label("Shared across all properties. Existing bills and receipts are unchanged.",13f,color=muted))
        val choice=spinner(options)
        choice.setSelection(options.indexOf(current).coerceAtLeast(0))
        val reason=edit("Reason for change","",240)
        f.addView(choice);f.addView(reason)
        val id=UUID.randomUUID().toString()
        saveDialog("Edit catalog default",f){
            require(reason.text.toString().trim().length>=3){"Enter a reason for change"}
            val fields=mapOf("kind" to kind,"key" to key,"value" to options[choice.selectedItemPosition],"revision" to revision,"reason" to reason.text.toString())
            val task:suspend ()->Unit={store.purchase("CATALOG_DEFAULT_SAVE",id,fields);loadCatalogDefaults()}
            task
        }
    }

    private fun expenseVisibility(){
        val list=catalog.expense.categories.filter{it.code!="HC01"}
        dialog=AlertDialog.Builder(host).setTitle("Expense visibility · $propertyLabel")
            .setItems(list.map{it.name}.toTypedArray()){_,index->
                val c=list[index];val f=col()
                val enabled=CheckBox(host).apply{text="Show ${c.name}";isChecked=catalog.categoryVisible(c)}
                f.addView(enabled)
                val checks=c.types.map{t->t.code to CheckBox(host).apply{text=t.name;isChecked=catalog.typeSetting(c,t)?:t.enabledByDefault;f.addView(this)}}
                val initial=checks.associate{it.first to it.second.isChecked}
                val revision=catalog.visibilityRevision(c.code)
                val id=UUID.randomUUID().toString()
                saveDialog("Expense visibility",f){
                    val settings=c.types.mapNotNull{t->
                        val checked=checks.first{it.first==t.code}.second.isChecked
                        val previous=catalog.typeSetting(c,t)
                        if(checked!=initial[t.code]||previous!=null)t.code to checked else null
                    }.toMap()
                    val fields=mapOf("category" to c.code,"visible" to enabled.isChecked,"types" to settings,"revision" to revision)
                    val task:suspend ()->Unit={store.purchase("VISIBILITY_SAVE",id,fields);loadCatalogDefaults()}
                    task
                }
            }.setNegativeButton("Close",null).create().also{it.show()}
    }

    private fun saveCatalogRecord(title:String,kind:String,key:String,f:LinearLayout,reason:EditText,value:()->Any){
        val revision=catalog.preferenceRevision(kind,key)
        val id=UUID.randomUUID().toString()
        f.addView(reason)
        saveDialog(title,f){
            val why=reason.text.toString().trim();require(why.length>=3){"Enter a reason for change"}
            val fields=mapOf("kind" to kind,"key" to key,"value" to value(),"revision" to revision,"reason" to why)
            val task:suspend ()->Unit={store.purchase("CATALOG_DEFAULT_SAVE",id,fields);loadCatalogDefaults()}
            task
        }
    }
    private fun editCatalogType(code:String){
        val c=catalog.config(code);val f=col()
        val tracked=CheckBox(host).apply{text="Track physical stock";isChecked=c.stockable}
        f.addView(tracked);f.addView(label("Linked item groups",14f,true))
        val checks=catalog.groups.map{g->g.id to CheckBox(host).apply{text=g.name;isChecked=g.id in c.groupIds;f.addView(this)}}
        saveCatalogRecord("Expense type settings","TYPE",code,f,edit("Reason","",240)){
            val selected=checks.filter{it.second.isChecked}.map{it.first}
            require(!tracked.isChecked||selected.isNotEmpty()){"Select at least one group"}
            mapOf("stockable" to tracked.isChecked,"groups" to selected)
        }
    }
    private fun editCatalogGroup(existing:HotelPurchaseCategory?,active:Boolean=true){
        val f=col();val name=edit("Group name",existing?.name.orEmpty(),120)
        val enabled=CheckBox(host).apply{text="Active (uncheck to archive)";isChecked=active}
        f.addView(name);f.addView(enabled)
        saveCatalogRecord("Item group","GROUP",existing?.id?:"custom_"+UUID.randomUUID(),f,edit("Reason","",240)){
            mapOf("name" to name.text.toString().trim(),"active" to enabled.isChecked)
        }
    }
    private fun editCatalogItem(existing:HotelPurchaseItem?,initialGroup:String?){
        val f=col();val groups=catalog.allGroups.filter{it.second||it.first.id==existing?.categoryId}.map{it.first}
        if(groups.isEmpty())return
        val name=edit("Item name",existing?.name.orEmpty(),120)
        val group=spinner(groups.map{it.name});group.setSelection(groups.indexOfFirst{it.id==(existing?.categoryId?:initialGroup)}.coerceAtLeast(0))
        val units=FinancePurchaseUnitPolicy.units
        val unit=spinner(units);unit.setSelection(units.indexOf(existing?.let(catalog::unit)?:"piece").coerceAtLeast(0))
        val locked=existing?.let(catalog::itemLocked)==true
        name.isEnabled=!locked;unit.isEnabled=!locked;group.isEnabled=!locked
        if(locked)f.addView(label("Seeded or previously used item: name, group and stock unit protected.",12f,color=muted))
        val aliases=edit("Alternative names (comma separated)",existing?.synonyms?.joinToString(", ").orEmpty(),500)
        val enabled=CheckBox(host).apply{text="Active (uncheck to archive)";isChecked=existing?.active?:true}
        listOf<View>(name,group,unit,aliases,enabled).forEach{f.addView(it)}
        saveCatalogRecord("Catalogue item","ITEM",existing?.id?:"custom_"+UUID.randomUUID(),f,edit("Reason","",240)){
            mapOf("name" to name.text.toString().trim(),"group" to groups[group.selectedItemPosition].id,"stockUnit" to units[unit.selectedItemPosition],"aliases" to aliases.text.toString().split(",").map{it.trim()}.filter{it.isNotEmpty()}.distinct(),"active" to enabled.isChecked)
        }
    }

    private var catalogFinding: FinanceQualityIssue? = null

    private fun showCatalogQuality() {
        val groups = catalog.groups.map { FinanceQualityGroup(it.id, it.name) }
        val items = catalog.items.map {
            FinanceQualityItem(it.id, it.categoryId, it.name, catalog.unit(it), it.active)
        }
        val types = catalog.expense.allTypes.map { (_, type) ->
            val config = catalog.config(type.code)
            FinanceQualityType(type.code, type.name, config.stockable, config.groupIds)
        }
        itemDialog = FinanceCatalogQualityScreen(host).show(
            groups.size, items.count { it.active }, types.size, types.count { it.stockable },
            FinanceCatalogQualityRules.inspect(groups, items, types)
        ) { issue ->
            if (sessionValid() && section == "Catalog") {
                catalogFinding = issue
                render()
            }
        }
    }

    private fun renderCatalog() {
        val card=card()
        val mode=spinner(listOf("Expense categories & types","Purchase items","Item groups"))
        val query=edit("Search catalog", "",80)
        val catalogGroups=catalog.allGroups
        val groups=spinner(catalogGroups.map{it.first.name+(if(it.second)"" else " · Archived")})
        catalogFinding?.let { finding ->
            val item = catalog.items.firstOrNull { it.id == finding.itemId }
            val groupIndex = catalogGroups.indexOfFirst { it.first.id == (item?.categoryId ?: finding.groupId) }
            val type = finding.typeCode?.let { catalog.expense.findType(it)?.second }
            when {
                item != null && groupIndex >= 0 -> {
                    mode.setSelection(1)
                    groups.setSelection(groupIndex)
                    query.setText(item.name)
                }
                type != null -> query.setText(type.name)
                groupIndex >= 0 -> {
                    mode.setSelection(2)
                    query.setText(catalogGroups[groupIndex].first.name)
                }
            }
            catalogFinding = null
        }
        val results=col()
        card.addView(label("Global catalog",19f,true))
        card.addView(label("Shared expense and item master for all properties.",13f,color=muted))
        if(catalogDefaultsError!=null)card.addView(label(catalogDefaultsError.orEmpty(),12f,color=amber))
        if(!catalogDefaultsReady||catalogDefaultsError!=null)card.addView(button("Refresh shared defaults",false){loadCatalogDefaults()})
        card.addView(button("Accounting Standards & Tax Rules",false){accountingRuleHistory()})
        if (catalogDefaultsReady) card.addView(button("Catalog quality review", false, ::showCatalogQuality))
        if(writable&&catalogDefaultsReady)card.addView(button("Expense visibility · $propertyLabel",false){expenseVisibility()})
        card.addView(mode); card.addView(groups); card.addView(query); card.addView(results)
        views.addView(card)
        fun update() {
            results.removeAllViews()
            val text=query.text.toString()
            groups.visibility=if(mode.selectedItemPosition==1) View.VISIBLE else View.GONE
            if(mode.selectedItemPosition==2){
                if(writable&&catalogDefaultsReady)results.addView(button("+ Add item group"){editCatalogGroup(null)})
                catalogGroups.filter{it.first.name.contains(text,true)}.forEach{(g,active)->
                    val title=g.name+(if(active)"" else " · Archived")
                    if(writable&&catalogDefaultsReady)results.addView(button(title,false){editCatalogGroup(g,active)})else results.addView(label(title,14f))
                }
            }else if(mode.selectedItemPosition==1) {
                val group=catalogGroups.getOrNull(groups.selectedItemPosition)?.first?.id ?: return
                if(writable&&catalogDefaultsReady)results.addView(button("+ Add item"){editCatalogItem(null,group)})
                catalog.items.filter{it.categoryId==group&&(text.isBlank()||it.name.contains(text,true)||it.synonyms.any{a->a.contains(text,true)})}.forEach { item ->
                    val summary="${FinanceOrderItemSearch.displayName(item)} · Stock ${catalog.unit(item)} · Purchase ${catalog.purchaseUnit(item)}"+(if(item.active)"" else " · Archived")
                    if(writable&&catalogDefaultsReady)results.addView(button(summary,false){
                        val f=col()
                        f.addView(button("Edit / archive / restore item",false){dialog?.dismiss();editCatalogItem(item,group)})
                        f.addView(button("Edit purchase unit",false){dialog?.dismiss();catalogPreference("PURCHASE_UNIT",item.id,item.name,FinancePurchaseUnitPolicy.options(catalog.unit(item),catalog.purchaseUnit(item)),catalog.purchaseUnit(item))})
                        dialog=AlertDialog.Builder(host).setTitle(item.name).setView(f).setPositiveButton("Close",null).create().also{it.show()}
                    })else results.addView(label(summary,14f))
                }
            } else {
                val rows=if(text.trim().length>=3) catalog.search.search(text,40).suggestions.map { it.category to it.type }
                else catalog.expense.allTypes.filter { text.isBlank() || it.second.name.contains(text,true) }
                rows.groupBy { it.first }.forEach { (category, types) ->
                    results.addView(label("${category.code} · ${category.name}",15f,true,teal))
                    types.forEach { (_,type) ->
                        val config=catalog.config(type.code)
                        val summary=type.name+" · "+config.department+(if(config.stockable)" · Stock required" else "")
                        val row=label(summary,14f)
                        row.setOnClickListener{
                            val f=col()
                            f.addView(label("${type.code} · ${type.name}",17f,true))
                            f.addView(label("Default department: ${config.department}",14f))
                            f.addView(label(if(config.stockable)"Stock quantity required" else "Stock quantity not required",13f))
                            f.addView(label("Linked physical item groups",14f,true))
                            catalog.allGroups.map{it.first}.filter{it.id in config.groupIds}.forEach{group->f.addView(label(group.name,13f))}
                            if(writable&&catalogDefaultsReady&&category.code!="HC01")f.addView(button("Edit stock tracking / linked groups",false){dialog?.dismiss();editCatalogType(type.code)})
                            if(writable&&catalogDefaultsReady&&category.code!="HC01")f.addView(button("Edit default department",false){
                                dialog?.dismiss();catalogPreference("DEPARTMENT",type.code,type.name,FinanceGlobalCatalogDefaults.departments,config.department)
                            })
                            dialog=AlertDialog.Builder(host).setTitle("Expense type settings").setView(ScrollView(host).apply{addView(f)}).setPositiveButton("Close",null).create().also{it.show()}
                        }
                        results.addView(row)
                    }
                }
            }
        }
        mode.onItemSelectedListener=listener { update() }; groups.onItemSelectedListener=listener { update() }
        query.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=update()
            override fun afterTextChanged(s:Editable?)=Unit
        })
        update()
    }

    private fun saveDialog(title:String,form:LinearLayout,positiveLabel:String="Save",negativeLabel:String="Cancel",
                           neutralAction: Pair<String, () -> Unit>? = null, prepare:()->(suspend ()->Unit)): AlertDialog? {
        if(!writable || !sessionValid() || snapshot==null) return null
        val scroll=ScrollView(host).apply { addView(form,FrameLayout.LayoutParams(-1,-2)); clipToPadding=false }
        val builder=AlertDialog.Builder(host).setTitle(title).setView(scroll).setNegativeButton(negativeLabel,null).setPositiveButton(positiveLabel,null)
        neutralAction?.let { (caption, action) -> builder.setNeutralButton(caption) { _, _ -> action() } }
        val d = builder.create()
        dialog=d
        var operation:(suspend ()->Unit)?=null
        d.setOnShowListener {
            d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val save=d.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                if(writeJob?.isActive==true || !sessionValid()) return@setOnClickListener
                val task=try { operation ?: prepare().also { operation=it } } catch(e:Exception) {
                    Toast.makeText(host,e.message ?: "Check fields",Toast.LENGTH_SHORT).show(); return@setOnClickListener
                }
                fun freeze(view:View) {
                    view.isEnabled=false
                    if(view is ViewGroup) for(i in 0 until view.childCount)freeze(view.getChildAt(i))
                }
                freeze(form)
                save.isEnabled=false; d.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=false; d.setCancelable(false)
                d.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = false
                writeJob=host.lifecycleScope.launch {
                    try { verifyWrite(); task(); d.dismiss() }
                    catch(e:Exception) {
                        if(e is CancellationException)throw e
                        if(d.isShowing) {
                            Toast.makeText(host,(e.message ?: "Not confirmed. Retry or refresh.").take(160),Toast.LENGTH_LONG).show()
                            save.isEnabled=true; d.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=true; d.setCancelable(true)
                            d.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = true
                        }
                    }
                }
            }
        }
        d.show()
        return d
    }
    private fun chooseRange(start:LocalDate,end:LocalDate,onRange:(LocalDate,LocalDate)->Unit) {
        pickDate(start) { from -> pickDate(end.coerceAtLeast(from)) { to ->
            if(to>=from)onRange(from,to) else Toast.makeText(host,"End date must follow start date",Toast.LENGTH_SHORT).show()
        } }
    }
    private fun pickDate(date:LocalDate,onDate:(LocalDate)->Unit) {
        DatePickerDialog(host,{ _,y,m,d -> onDate(LocalDate.of(y,m+1,d)) },date.year,date.monthValue-1,date.dayOfMonth)
            .apply { datePicker.maxDate=System.currentTimeMillis() }.show()
    }
    private fun dateField(date:LocalDate)=edit("Date",date.toString(),10).apply {
        isFocusable=false; isClickable=true
        setOnClickListener { pickDate(LocalDate.parse(text.toString())) { setText(it.toString()) } }
    }
    private fun listener(action:()->Unit)=object:AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent:AdapterView<*>?)=Unit
        override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long)=action()
    }
    private fun adapter(values:List<String>)=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,values)
    private fun spinner(values:List<String>)=Spinner(host).apply { this.adapter=this@PmsFinanceWorkspace.adapter(values); minimumHeight=dp(48) }
    private fun edit(hintText:String,value:String,max:Int,number:Boolean=false)=EditText(host).apply {
        hint=hintText; setText(value); isSingleLine=true
        filters=arrayOf(android.text.InputFilter.LengthFilter(max))
        if(number)inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        setPadding(dp(8),dp(8),dp(8),dp(8))
    }
    private fun col()=LinearLayout(host).apply { orientation=VERTICAL; setPadding(dp(8),dp(6),dp(8),dp(6)) }
    private fun row()=LinearLayout(host).apply { orientation=HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    private fun label(value:String,size:Float,bold:Boolean=false,color:Int=ink)=TextView(host).apply {
        text=value; textSize=size; setTextColor(color); setPadding(0,dp(5),0,dp(5))
        if(bold)setTypeface(null,Typeface.BOLD)
    }
    private fun card()=col().apply {
        setPadding(dp(12),dp(10),dp(12),dp(10))
        background=GradientDrawable().apply { setColor(Color.WHITE); cornerRadius=dp(14).toFloat();setStroke(dp(1),Color.parseColor("#E3E6EA")) }
        layoutParams=LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) }
    }
    private fun button(value:String,selected:Boolean=true,action:()->Unit)=MaterialButton(host).apply {
        text=value; isAllCaps=false; cornerRadius=dp(10)
        backgroundTintList=ColorStateList.valueOf(if(selected)teal else Color.parseColor("#E8F7EC"))
        setTextColor(if(selected)Color.WHITE else teal)
        setOnClickListener { action() }
    }
    private fun money(paise:Long)=PmsFinanceLedger.money(paise)
    private fun dp(value:Int)=(value*resources.displayMetrics.density+.5f).toInt()
}
