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
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.finance.dev.FinanceDemoAccountingRulePolicy
import com.example.bookingregister.finance.dev.FinanceDemoAccountingRuleProposal
import com.example.bookingregister.finance.dev.FinanceActivityPolicy
import com.example.bookingregister.finance.dev.FinanceGlobalCatalogDefaults
import com.example.bookingregister.finance.dev.FinanceOrderItemSearch
import com.example.bookingregister.finance.dev.HotelPurchaseCategory
import com.example.bookingregister.finance.dev.HotelPurchaseCatalog
import com.example.bookingregister.finance.dev.HotelPurchaseItem
import com.example.bookingregister.finance.dev.FinancePurchaseUnitPolicy
import com.bookingregister.reporting.PmsReportSource
import com.bookingregister.reporting.RecordedBill
import com.bookingregister.reporting.RecordedLedger
import com.bookingregister.reporting.ReportingScreen
import com.google.android.material.button.MaterialButton
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CancellationException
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
    private val onDetail: (Boolean) -> Unit,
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
    private val scroll = ScrollView(host).apply { isFillViewport=true }
    private val contentFrame=FrameLayout(host)
    private val addExpense=MaterialButton(host).apply {
        text="+";textSize=26f;contentDescription="Add expense";cornerRadius=dp(28)
        backgroundTintList=ColorStateList.valueOf(teal);setTextColor(Color.WHITE)
        minWidth=0; minimumWidth=0;setPadding(0,0,0,0);visibility=View.GONE
        setOnClickListener{snapshot?.let{expenseForm(it)}}
    }
    private val detailBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                section == "Manpower" && selectedEmployee != null -> selectedEmployee = null
                section == "Vendors" && statementVendor != null -> statementVendor = null
                section == "Fixed costs" -> { navigate("Expenses"); return }
                pendingOnly -> pendingOnly = false
            }
            scroll.scrollTo(0, 0)
            render()
        }
    }
    private var selectedEmployee:String?=null
    private var employeeTab=0
    private var showPreviousContracts=false
    private var itemDialog:Dialog?=null
    private var vendorQuery=""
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
    private var writeJob: Job? = null
    private var syncError = false
    private var month = YearMonth.now()
    private var statementVendor: String? = null
    private var statementFrom: LocalDate? = null
    private var statementTo: LocalDate? = null
    private var periodMode = "Month"
    private var financialStart = currentFinancialStart()
    private var purchaseOrders:List<PmsPurchaseOrder>?=null
    private var purchaseError=false
    private var catalogJob:Job?=null
    private var catalogDefaultsReady=false
    private var catalogDefaultsError:String?=null
    private var purchaseMode="Orders"
    private var orderFilter="Pending delivery"
    private var pendingOnly=false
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
    private var stockLoading=false
    private var stockError:String?=null
    private var stockRevision:Long?=null
    private var stockStatus:TextView?=null
    private var stockDept="All departments"
    private val countTexts=mutableMapOf<String,String>()
    private var customFrom = month.atDay(1)
    private var customTo = LocalDate.now()
    private val format = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    init {
        orientation = VERTICAL
        scroll.addView(views, FrameLayout.LayoutParams(-1,-2))
        contentFrame.addView(scroll,FrameLayout.LayoutParams(-1,-1))
        contentFrame.addView(addExpense,FrameLayout.LayoutParams(dp(56),dp(56),Gravity.BOTTOM or Gravity.END).apply{bottomMargin=dp(12);marginEnd=dp(12)})
        addView(contentFrame, LinearLayout.LayoutParams(-1,0,1f))
        addView(nav, LinearLayout.LayoutParams(-1,-2))
        renderNav()
        render()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        host.onBackPressedDispatcher.addCallback(host, detailBack)
        listeners = store.observe { data, error ->
            if (!isAttachedToWindow) return@observe
            snapshot = data.takeIf { sessionValid() }
            syncError = error || !sessionValid()
            if (syncError) {dialog?.dismiss();itemDialog?.dismiss()}
            if (section != "Catalog" && (syncError || !(section=="Purchase" && purchaseMode=="Stock" && stockPreview!=null))) render()
        }
        loadCatalogDefaults()
        if(section in listOf("Expenses","Manpower","Fixed costs","Business health"))loadPeople()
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
                else if(preview.openingReady)stockStatus?.text="Opening ready · Month open"
            }
        })
    }
    override fun onDetachedFromWindow() {
        detailBack.remove()
        listeners.forEach { it.remove() }
        listeners = emptyList()
        writeJob?.cancel()
        stockJob?.cancel()
        peopleJob?.cancel();taxJob?.cancel();bridgeJob?.cancel();catalogJob?.cancel();consolidatedJob?.cancel()
        people=null
        dialog?.dismiss();itemDialog?.dismiss();itemDialog=null
        dialog = null
        snapshot = null
        super.onDetachedFromWindow()
    }

    private fun navigate(name:String) {
        consolidatedJob?.cancel();allReports=false;consolidatedData=null;consolidatedError=null
        section=name;statementVendor=null;selectedEmployee=null;attendanceEmployee=null;peopleMode="Employees";pendingOnly=false;duesOnly=false
        taxMode=false;taxJob?.cancel();bridgeMode=false;auditMode=false;bridgeJob?.cancel()
        if(name=="Purchase"){purchaseMode="Orders";orderFilterOpen=false}
        onSection(name);renderNav();scroll.scrollTo(0,0)
        if(name in listOf("Catalog","Expenses","Purchase"))loadCatalogDefaults()
        if(name in listOf("Expenses","Manpower","Fixed costs","Business health")&&people==null)loadPeople() else render()
    }
    private fun renderNav() {
        nav.removeAllViews()
        nav.setBackgroundColor(Color.WHITE)
        listOf("Expenses" to "▤","Purchase" to "▦","Vendors" to "▣","Manpower" to "♙","Business health" to "▥").forEach { (name,icon) ->
            val active=section==name || (name=="Expenses"&&section in listOf("Catalog","Fixed costs"))
            nav.addView(label(icon+"\n"+if(name=="Business health")"Reports" else name,11f,active,if(active)teal else muted).apply {
                gravity=Gravity.CENTER; minimumHeight=dp(58);setPadding(0,dp(6),0,dp(6))
                background=GradientDrawable().apply{setColor(if(active)Color.parseColor("#E8F7EC") else Color.WHITE);cornerRadius=dp(10).toFloat()}
                setOnClickListener{navigate(name)}
                contentDescription=if(name=="Business health")"Reports" else name
            },LinearLayout.LayoutParams(0,-2,1f))
        }
    }
    private fun financeMenu(){
        val names=listOf("Catalog","Fixed costs","Tax evidence register","Refresh accounts")
        AlertDialog.Builder(host).setTitle("Finance settings").setItems(names.toTypedArray()){_,i->
            when(i){0->navigate("Catalog");1->navigate("Fixed costs");2->{navigate("Expenses");taxMode=true;taxMonth=month;taxSelected=null;loadTaxEvidence()};3->retry()}
        }.show()
    }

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
        val detail = sessionValid() && ((section == "Manpower" && selectedEmployee != null) ||
            (section == "Vendors" && statementVendor != null) ||
            section == "Fixed costs" || (section == "Expenses" && pendingOnly))
        detailBack.isEnabled = detail
        nav.visibility = if (detail) View.GONE else View.VISIBLE
        onDetail(detail)
        views.removeAllViews()
        addExpense.visibility=if(section=="Expenses"&&writable&&snapshot!=null&&sessionValid()&&!taxMode&&!duesOnly&&!pendingOnly)View.VISIBLE else View.GONE
        views.setPadding(dp(8),dp(6),dp(8),if(addExpense.visibility==View.VISIBLE)dp(78) else dp(8))
        if (!sessionValid()) {
            views.addView(card().apply { addView(label("Finance access expired", 16f)); addView(button("Reconnect") { retry() }) })
            return
        }
        if(!(section=="Manpower"&&selectedEmployee!=null)&&section!="Fixed costs"&&!(section=="Vendors"&&statementVendor!=null)&&!pendingOnly)views.addView(row().apply{
            addView(label(when(section){"Business health"->"Reports";"Purchase"->"Purchasing";else->section},24f,true),LinearLayout.LayoutParams(0,-2,1f))
            addView(label("⋮",24f,true,teal).apply{minimumWidth=dp(44);gravity=Gravity.CENTER;contentDescription="Finance settings";setOnClickListener{financeMenu()}})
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
            views.addView(row().apply{
                addView(col().apply{addView(label("${p.employees.size} staff",20f,true));addView(label("Staff · Attendance · Salary",12f,color=muted))},LinearLayout.LayoutParams(0,-2,1f))
                if(writable)addView(label("+ Staff",14f,true,teal).apply{setPadding(dp(14),dp(12),dp(6),dp(12));setOnClickListener{employeeForm(null)}})
            })
            if(p.employees.isEmpty())views.addView(label("No staff yet. Tap + Staff to add your first employee.",14f))
            val groups=p.employees.groupBy{displayStaffDepartment(it.department)}
            val order=listOf("Management","Kitchen","Housekeeping","Marketing and Sales")
            groups.keys.sortedWith(compareBy<String>{order.indexOf(it).let{index->if(index<0)Int.MAX_VALUE else index}}.thenBy{it.lowercase()}).forEach{department->
                val employees=groups.getValue(department).sortedBy{it.name.lowercase()}
                val (accent,light)=staffPalette(department)
                views.addView(row().apply{
                    background=GradientDrawable().apply{setColor(light);cornerRadius=dp(12).toFloat()}
                    setPadding(dp(13),dp(12),dp(13),dp(12))
                    addView(label(department,15f,true,accent),LinearLayout.LayoutParams(0,-2,1f))
                    addView(label("${employees.size} staff",11f,true,accent))
                },LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8);bottomMargin=dp(7)})
                employees.forEach{e->
                    views.addView(row().apply{
                        background=GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=dp(12).toFloat();setStroke(dp(1),0xFFE2E6E9.toInt())}
                        setPadding(dp(12),dp(12),dp(12),dp(12))
                        addView(View(host).apply{setBackgroundColor(accent)},LinearLayout.LayoutParams(dp(3),dp(35)))
                        addView(col().apply{
                            setPadding(dp(10),0,0,0)
                            addView(label(e.name,15f,true));addView(label(e.role.ifBlank{department},12f,color=muted))
                        },LinearLayout.LayoutParams(0,-2,1f))
                        if(writable)addView(label("Edit",12f,true,accent).apply{
                            setPadding(dp(12),dp(11),dp(10),dp(11));setOnClickListener{employeeForm(e)}
                        })
                        addView(label("›",22f,color=muted))
                        setOnClickListener{selectedEmployee=e.id;employeeTab=0;peopleMonth=YearMonth.now().coerceAtLeast(YearMonth.from(e.joined));e.exit?.let{peopleMonth=minOf(peopleMonth,YearMonth.from(it))};scroll.scrollTo(0,0);render()}
                    },LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
                }
            }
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
    private fun rule(parent:LinearLayout){parent.addView(View(host).apply{setBackgroundColor(0xFFE2E8EB.toInt())},LinearLayout.LayoutParams(-1,dp(1)))}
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
        views.addView(row().apply{
            setPadding(dp(6),dp(6),dp(7),dp(6))
            addView(label("‹",28f,color=ink).apply{gravity=Gravity.CENTER;setOnClickListener{selectedEmployee=null;scroll.scrollTo(0,0);render()}},LinearLayout.LayoutParams(dp(35),dp(43)))
            addView(label("Salary",20f,true),LinearLayout.LayoutParams(0,-2,1f))
            if(writable)addView(label("Edit Staff",13f,true,teal).apply{setPadding(dp(8),dp(10),dp(8),dp(10));setOnClickListener{employeeForm(e)}})
        })
        views.addView(row().apply{
            addView(col().apply{addView(label(e.name,18f,true));addView(label(e.role.ifBlank{displayStaffDepartment(e.department)},13f,color=muted))},LinearLayout.LayoutParams(0,-2,1f))
            addView(col().apply{gravity=Gravity.END;addView(label(term?.let{money(it.monthly)+"/Month"}?:"—",15f,true));addView(label(displayStaffDepartment(e.department),12f,true,staffPalette(e.department).first))})
        })
        views.addView(row().apply{
            addView(label("‹",24f,true,if(peopleMonth>first)ink else 0xFFC3C5C8.toInt()).apply{gravity=Gravity.CENTER;setOnClickListener{if(peopleMonth>first){peopleMonth=peopleMonth.minusMonths(1);render()}}},LinearLayout.LayoutParams(dp(46),dp(43)))
            addView(label(peopleMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy",Locale.ENGLISH))+"  ⌄",17f,true).apply{gravity=Gravity.CENTER;setOnClickListener{selectStaffMonth(first,last)}},LinearLayout.LayoutParams(0,dp(43),1f))
            addView(label("›",24f,true,if(peopleMonth<last)ink else 0xFFC3C5C8.toInt()).apply{gravity=Gravity.CENTER;setOnClickListener{if(peopleMonth<last){peopleMonth=peopleMonth.plusMonths(1);render()}}},LinearLayout.LayoutParams(dp(46),dp(43)))
        })
        rule(views)
        views.addView(HorizontalScrollView(host).apply{
            isHorizontalScrollBarEnabled=false
            addView(row().apply{
                listOf("Attendance","Advance","Bonus","Earned Leaves","Salary Slip").forEachIndexed{i,name->
                    addView(col().apply{
                        gravity=Gravity.CENTER
                        addView(label(name,13f,employeeTab==i,if(employeeTab==i)teal else muted).apply{gravity=Gravity.CENTER;setPadding(dp(8),dp(10),dp(8),dp(12))})
                        addView(View(host).apply{setBackgroundColor(if(employeeTab==i)teal else Color.TRANSPARENT)},LinearLayout.LayoutParams(-1,dp(3)))
                        setOnClickListener{employeeTab=i;render()}
                    },LinearLayout.LayoutParams(dp(if(i==3)120 else 105),-2))
                }
            })
            post{scrollTo(dp(employeeTab*105),0)}
        })
        val issued=p.charges.firstOrNull{it.sourceId==e.id&&it.period==peopleMonth&&it.kind=="SALARY"}
        when(employeeTab){
            0->attendanceCalendar(views,e,p)
            1->{
                views.addView(row().apply{addView(label("Advances · $peopleMonth",16f,true),LinearLayout.LayoutParams(0,-2,1f));if(writable)addView(button("+ Add",false){advanceForm(e)})})
                rule(views)
                val current=p.advances.filter{it.sourceId==e.id&&YearMonth.from(it.date)==peopleMonth}.sortedByDescending{it.date}
                if(current.isEmpty())views.addView(label("No advance recorded for this month.",13f,color=muted))
                current.forEach{a->
                    simpleLine(views,a.date.toString()+(if(a.reversedOn!=null)" · Reversed" else ""),money(a.amount))
                    if(writable&&a.reversedOn==null&&a.amount==a.available)views.addView(button("Correct entry",false){peopleReversal(e.id,null,a.id)})
                }
                rule(views);simpleLine(views,"Total advance in month",money(current.filter{it.reversedOn==null}.sumOf{it.amount}))
                val carry=p.advances.filter{it.sourceId==e.id&&it.reversedOn==null&&YearMonth.from(it.date)<peopleMonth}.sumOf{it.available}
                if(carry>0)simpleLine(views,"Earlier advance carried forward",money(carry))
                views.addView(label("Eligible advances reduce salary when issued. No second cash payment is created.",12f,color=muted))
            }
            2->{
                views.addView(row().apply{addView(label("Bonus · $peopleMonth",16f,true),LinearLayout.LayoutParams(0,-2,1f));if(writable&&issued==null)addView(button("+ Add",false){bonusForm(e)})})
                rule(views)
                val bonuses=p.bonuses.filter{it.sourceId==e.id&&it.period==peopleMonth}
                if(bonuses.isEmpty())views.addView(label("No bonus for this month.",13f,color=muted))
                bonuses.forEach{b->simpleLine(views,b.title+" · "+b.date+(if(b.active)"" else " · Cancelled"),money(b.amount),teal);if(writable&&b.active&&issued==null)views.addView(button("Cancel bonus",false){voidBonusForm(b)})}
                rule(views);simpleLine(views,"Total bonus",money(bonuses.filter{it.active}.sumOf{it.amount}),teal)
            }
            3->{
                views.addView(label("Earned Leaves",16f,true));views.addView(label("Calculated automatically from the Attendance calendar.",12f,color=muted));rule(views)
                val months=p.leaveMonths(e).filter{YearMonth.parse(it.period)<=peopleMonth}
                var current=first
                while(current<=peopleMonth){
                    val m=months.firstOrNull{it.period==current.toString()}
                    simpleLine(views,current.format(DateTimeFormatter.ofPattern("MMMM yyyy",Locale.ENGLISH)),m?.let{"${it.unusedCredits} unused · ${it.unresolvedExtra} unresolved"}?:if(current==YearMonth.now())"In progress" else "Attendance pending",if(m==null)muted else teal)
                    current=current.plusMonths(1)
                }
                val bank=FinanceLeaveBankPolicy.balance(months)
                rule(views);simpleLine(views,"Company leave bank",bank.unused.toString(),teal)
                simpleLine(views,"Unresolved days",bank.unresolvedExtra.toString(),red)
                views.addView(label("Only completed attendance months count. Statutory leave is separate.",12f,color=muted))
            }
            else->{
                views.addView(label("Salary Slip · $peopleMonth",16f,true));rule(views)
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
                rule(views)
                val due=issued?.due?:gross?.let{it-(advance?:0L)}
                simpleLine(views,"Grand Total",due?.let(::money)?:"—",teal)
                if(writable)views.addView(button("Pay Now"){
                    when{
                        issued!=null&&issued.due<=0->Toast.makeText(host,"Salary already settled",Toast.LENGTH_SHORT).show()
                        issued!=null->peoplePayment(issued,false)
                        !closed->Toast.makeText(host,"Month is running. Record salary advances until month-end.",Toast.LENGTH_LONG).show()
                        term!=null->salaryForm(e,term,issue=draft!=null)
                    }
                })
                views.addView(label(when{
                    issued!=null->"Issued · Due ${issued.dueDate} · Settled ${money(issued.paid)}"
                    closed->"Preview only · Review and issue salary before recording payment"
                    else->"Running month · Salary cannot be issued before month-end"
                },12f,color=muted))
                if(writable&&issued==null&&term!=null)views.addView(button(if(draft==null)"Prepare salary draft" else "Review salary draft",false){salaryForm(e,term)})
                views.addView(button("Employee ledger  ›",false){personStatement(p,e.id,e.name)})
                if(writable&&e.exitReview==null)views.addView(button("Final settlement  ›",false){exitReviewForm(e,p)})
                if(writable&&e.exit==null)views.addView(button("Record last working day",false){exitForm(e)})
                e.exitReview?.let{views.addView(label("Approved exit benefit · ${money(it.companyAmount)}",13f,true))}
            }
        }
    }
    private fun renderContracts(p:PmsPeopleSnapshot){
        views.addView(button("‹ Expenses",false){navigate("Expenses")})
        views.addView(label("Recurring Contracts",21f,true))
        views.addView(label("Manage regular vendor commitments",13f,color=muted))
        if(writable)views.addView(button("+ Add Contract"){contractForm(null)})
        val active=p.contracts.filter{it.lastMonth==null||it.lastMonth>=YearMonth.now()}
        val previous=p.contracts.filterNot{it in active}
        views.addView(row().apply{addView(label("Existing Contracts",18f,true),LinearLayout.LayoutParams(0,-2,1f));addView(label("${active.size} active",12f,true,muted))})
        fun show(c:PmsContract){
            val t=c.terms.lastOrNull()
            views.addView(card().apply{
                addView(row().apply{addView(label(catalog.expense.findType(c.typeCode)?.second?.name?:c.typeCode,16f,true),LinearLayout.LayoutParams(0,-2,1f));addView(label(if(c in active)"ACTIVE" else "ENDED",11f,true,if(c in active)teal else muted))})
                addView(label(c.name+" · "+c.department,13f,color=muted))
                if(t!=null){addView(label(money(t.amount)+" / month",17f,true));addView(label("Due on day ${t.day} of each month",12f,color=muted))}
                if(c.lastMonth!=null)addView(label("Ends after ${c.lastMonth}",12f,color=muted))
                if(writable&&c.lastMonth==null)addView(row().apply{
                    addView(button("Edit Contract"){contractForm(c)},LinearLayout.LayoutParams(0,-2,1f));addView(button("Stop",false){contractEnd(c)},LinearLayout.LayoutParams(0,-2,.7f))
                })
                addView(button("Expense statement",false){personStatement(p,c.id,c.name)})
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
                addView(button("Monthly bills  ›",false){monthlyBills()})
            })
        }
        if(active.isEmpty())views.addView(label("No active contracts. Tap Add Contract to create one.",13f,color=muted))
        active.sortedBy{it.name.lowercase()}.forEach(::show)
        if(previous.isNotEmpty()){
            views.addView(button(if(showPreviousContracts)"Hide Previous Contracts" else "View ${previous.size} Previous Contracts",false){showPreviousContracts=!showPreviousContracts;render()})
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

    private fun employeeForm(e:PmsPerson?) {
        val form=col()
        val name=edit("Employee name",e?.name.orEmpty(),120)
        val role=edit("Designation",e?.role.orEmpty(),80)
        val dept=spinner(FinanceGlobalCatalogDefaults.departments)
        val joined=dateField(LocalDate.now())
        val effective=edit("Effective month (YYYY-MM)",YearMonth.now().plusMonths(1).toString(),7)
        val last=e?.terms?.lastOrNull()
        val salary=edit("Monthly salary (₹)",last?.let{java.math.BigDecimal.valueOf(it.monthly,2).toPlainString()}.orEmpty(),18,true)
        val rest=edit("Monthly company leave credits",last?.rest?.toString()?:"4",2,true)
        val day=edit("Salary payment day next month (1–28)",last?.payDay?.toString()?:"7",2,true)
        if(e==null)listOf(name,role,dept,joined).forEach{form.addView(it)}else form.addView(effective)
        listOf(salary,rest,day).forEach{form.addView(it)}
        saveDialog(if(e==null)"Add employee" else "Revise salary terms",form){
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
        val f=col();val last=dateField(e.exit?:LocalDate.now());val notice=CheckBox(host).apply{text="Contractual notice completed"}
        val reason=edit("Exit and notice decision reason","",240)
        val preview=label("",14f,true)
        fun estimate():FinanceLeaveBankPolicy.ExitEstimate{
            val leaving=LocalDate.parse(last.text.toString())
            require(leaving>=e.joined&&leaving<=LocalDate.now()&&(e.exit==null||e.exit==leaving)){"Check last working day"}
            val person=e.copy(exit=leaving)
            val months=p.leaveMonths(person).filter{YearMonth.parse(it.period)<=YearMonth.from(leaving)}
            var m=YearMonth.from(e.joined);val missing=mutableListOf<YearMonth>()
            while(m<=YearMonth.from(leaving)){if(months.none{it.period==m.toString()})missing.add(m);m=m.plusMonths(1)}
            require(missing.isEmpty()){"Complete attendance: ${missing.joinToString()}"}
            return FinanceLeaveBankPolicy.exitPreview(FinanceLeaveBankPolicy.balance(months),notice.isChecked,e.term(YearMonth.from(leaving))!!.monthly,leaving)
        }
        fun update(){preview.text=runCatching{val x=estimate();"${x.companyBenefitDays} company benefit days · ${money(x.companyBenefitPaise)} · Unresolved days ${x.unresolvedExtraDays}"}.getOrElse{it.message?:"Review attendance"}}
        f.addView(label("Discretionary company benefit only. Statutory leave and entitlements are separate.",13f));listOf(last,notice,reason,preview).forEach{f.addView(it)}
        last.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=update()
            override fun afterTextChanged(s:Editable?)=Unit
        })
        notice.setOnCheckedChangeListener{_,_->update()};update()
        saveDialog("Approve final settlement · ${e.name}",f){
            val x=estimate()
            peopleAction("REVIEW_EXIT",mapOf("employeeId" to e.id,"revision" to e.revision,"exit" to last.text.toString(),"noticeCompleted" to notice.isChecked,"reason" to reason.text.toString(),"expectedDays" to x.companyBenefitDays,"expectedAmount" to x.companyBenefitPaise))
        }
    }
    private fun advanceForm(e:PmsPerson){
        val f=col();val amount=edit("Advance paid (₹)","",18,true);val date=dateField(LocalDate.now());val method=spinner(PmsFinanceLedger.methods);val ref=edit("Reference","",120)
        listOf(amount,date,method,ref).forEach{f.addView(it)}
        saveDialog("Record salary advance",f){peopleAction("ADVANCE",mapOf("employeeId" to e.id,"amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"date" to date.text.toString(),"method" to method.selectedItem.toString(),"reference" to ref.text.toString()))}
    }
    private fun bonusForm(e:PmsPerson){
        val f=col();val date=dateField(LocalDate.now());val title=edit("Bonus description","",120)
        val amount=edit("Bonus amount (₹)","",18,true);val reason=edit("Manager approval / reason","",240)
        listOf(date,title,amount,reason).forEach{f.addView(it)}
        saveDialog("Add bonus · ${e.name}",f){peopleAction("ADD_BONUS",mapOf("employeeId" to e.id,"date" to date.text.toString(),"title" to title.text.toString(),"amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"reason" to reason.text.toString()))}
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
    private fun contractForm(c:PmsContract?){
        val f=col()
        val codes=listOf("HE0501","HE0502","HE0503","HE0505","HE1001","HE1002","HE1003","HE1004")
        val vendors=snapshot?.vendors.orEmpty().filter{!it.archived&&catalog.allowed(it).any{pair->pair.second.code in codes&&!catalog.config(pair.second.code).stockable}}
        if(c==null&&vendors.isEmpty()){Toast.makeText(host,"Add a supplier or landlord with recurring expense types in Vendors first.",Toast.LENGTH_LONG).show();return}
        val vendor=spinner(vendors.map{it.name})
        val category=spinner(emptyList())
        val type=spinner(emptyList())
        var categories=emptyList<com.example.bookingregister.finance.dev.SmartExpenseCategory>()
        var types=emptyList<com.example.bookingregister.finance.dev.SmartExpenseType>()
        fun allowedTypes()=vendors.getOrNull(vendor.selectedItemPosition)?.let{v->catalog.allowed(v).filter{it.second.code in codes&&!catalog.config(it.second.code).stockable}}.orEmpty()
        fun refreshTypes(){
            val selected=categories.getOrNull(category.selectedItemPosition)
            types=allowedTypes().filter{it.first.code==selected?.code}.map{it.second}
            type.adapter=adapter(types.map{it.name})
        }
        fun refreshCategories(){
            categories=allowedTypes().map{it.first}.distinctBy{it.code}
            category.adapter=adapter(categories.map{it.name});refreshTypes()
        }
        vendor.onItemSelectedListener=listener{refreshCategories()}
        category.onItemSelectedListener=listener{refreshTypes()}
        val dept=spinner(FinanceGlobalCatalogDefaults.departments)
        val t=c?.terms?.lastOrNull();val amount=edit("Monthly base cost (₹)",t?.let{java.math.BigDecimal.valueOf(it.amount,2).toPlainString()}.orEmpty(),18,true)
        val effective=edit("Effective month (YYYY-MM)",(if(c==null)YearMonth.now() else maxOf(YearMonth.now().plusMonths(1),c.terms.last().effective.plusMonths(1))).toString(),7)
        val day=edit("Payment day (1–31)",t?.day?.toString()?:"5",2,true)
        val modes=listOf("NONE","LANDLORD_GST","RCM")
        val tax=spinner(listOf("No tax declared","Landlord GST","Reverse charge (RCM)")).apply{setSelection(modes.indexOf(t?.mode).coerceAtLeast(0))}
        val statuses=listOf("UNKNOWN","REGISTERED","UNREGISTERED")
        val propertyGst=spinner(listOf("Property GST status: Unknown","Property GST registered","Property not GST registered")).apply{setSelection(statuses.indexOf(t?.propertyGst).coerceAtLeast(0))}
        val landlord=spinner(listOf("Landlord GST status: Unknown","Landlord GST registered","Landlord not GST registered")).apply{setSelection(statuses.indexOf(t?.landlordStatus).coerceAtLeast(0))}
        val rate=edit("Declared GST rate (%)",t?.let{java.math.BigDecimal.valueOf(it.rate.toLong(),2).toPlainString()}?:"18",6,true)
        if(c==null){
            f.addView(label("Use this for agreed monthly commitments such as rent, Wi-Fi, software, maintenance contracts or equipment hire.",13f,color=muted))
            f.addView(label("1. VENDOR / LANDLORD",12f,true,muted));f.addView(vendor)
            f.addView(label("2. EXPENSE CATEGORY",12f,true,muted));f.addView(category)
            f.addView(label("3. EXPENSE TYPE",12f,true,muted));f.addView(type)
            type.onItemSelectedListener=listener{types.getOrNull(type.selectedItemPosition)?.let{dept.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(catalog.config(it.code).department).coerceAtLeast(0))}}
            refreshCategories()
        }else f.addView(label(c.name+" · "+(catalog.expense.findType(c.typeCode)?.second?.name?:c.typeCode),16f,true))
        f.addView(label("4. FIXED MONTHLY AMOUNT (EXCLUDING SEPARATE TAX)",12f,true,muted));f.addView(amount)
        f.addView(label("5. DUE DAY EACH MONTH",12f,true,muted));f.addView(day)
        f.addView(label("6. FIRST / EFFECTIVE MONTH",12f,true,muted));f.addView(effective)
        if(c==null){val advanced=col().apply{visibility=View.GONE;addView(dept)};f.addView(button("Change department  ▾",false){advanced.visibility=if(advanced.visibility==View.VISIBLE)View.GONE else View.VISIBLE});f.addView(advanced)}
        val taxPanel=col().apply{addView(label("Lease tax declaration",14f,true));listOf(propertyGst,landlord,tax,rate).forEach{addView(it)}}
        fun refreshTax(){
            val lease=(c?.typeCode?:types.getOrNull(type.selectedItemPosition)?.code) in listOf("HE0501","HE0502","HE0503")
            taxPanel.visibility=if(lease)View.VISIBLE else View.GONE
            if(!lease){tax.setSelection(0);propertyGst.setSelection(0);landlord.setSelection(0)}
        }
        if(c==null)type.onItemSelectedListener=listener{
            types.getOrNull(type.selectedItemPosition)?.let{dept.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(catalog.config(it.code).department).coerceAtLeast(0))}
            refreshTax()
        }
        f.addView(taxPanel);refreshTax()
        f.addView(label("Monthly schedules only. Bills are never marked paid automatically. Salaries stay in Manpower; stock purchases stay in Purchase/Stock.",12f,color=muted))
        saveDialog(if(c==null)"Add Recurring Expense" else "Edit Contract",f){
            val term=mapOf("amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"effective" to effective.text.toString(),"day" to day.text.toString().toInt(),"mode" to modes[tax.selectedItemPosition],"propertyGst" to statuses[propertyGst.selectedItemPosition],"landlordStatus" to statuses[landlord.selectedItemPosition],"rate" to FinanceLeaseTaxPolicy.rateBasisPoints(rate.text.toString()))
            if(c==null){
                val v=vendors.getOrNull(vendor.selectedItemPosition)?:error("Select vendor")
                val selected=types.getOrNull(type.selectedItemPosition)?:error("Select expense type")
                val start=YearMonth.parse(effective.text.toString())
                require(people?.contracts.orEmpty().none{it.name.equals(v.name,true)&&it.typeCode==selected.code&&(it.lastMonth==null||it.lastMonth>=start)}){"An overlapping schedule already exists. Edit the existing contract."}
                peopleAction("ADD_CONTRACT",term+mapOf("name" to v.name,"typeCode" to selected.code,"department" to dept.selectedItem.toString()))
            }
            else peopleAction("CONTRACT_TERMS",term+mapOf("contractId" to c.id,"revision" to c.revision))
        }
    }
    private fun contractEnd(c:PmsContract){
        val f=col();val m=edit("Last month (YYYY-MM)",peopleMonth.toString(),7);f.addView(m)
        saveDialog("End recurring expense",f){peopleAction("CONTRACT_END",mapOf("contractId" to c.id,"revision" to c.revision,"lastMonth" to m.text.toString()))}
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
        if(consolidated!=null)views.addView(button(if(allReports)"‹ Back to $propertyLabel" else "All properties",false){
            allReports=!allReports
            if(allReports)loadConsolidated() else {consolidatedJob?.cancel();render()}
        })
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
            views.addView(label("Active named properties · read-only snapshot · excludes legacy/unassigned records",12f,color=muted))
            views.addView(button("Refresh consolidated report",false){loadConsolidated()})
        }else{
            source=reportSource
            rows=reportRows(property,data,p,today)
        }
        val ledger=RecordedLedger(rows,today,source.propertyNames)
        val report=ReportingScreen(host,ReportingScreen.Snapshot(emptyList(),emptyList(),source.propertyNames,
            recorded=ledger,pms=source,initialProperty=if(allReports)null else property))
        val reportHost=LinearLayout(host).apply { orientation=VERTICAL }
        views.addView(reportHost,LinearLayout.LayoutParams(-1,-2))
        report.renderInto(reportHost)
        if(!allReports){
            views.addView(button("Departmental profitability review",false){bridgeMode=true;auditMode=false;loadProfitBridge()})
            views.addView(button("Audit integrity review",false){bridgeMode=true;auditMode=true;loadProfitBridge()})
        }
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
    private var allActivity=false
    private fun renderExpenses(data: PmsLedgerSnapshot) {
        if(taxMode){renderTaxEvidence();return}
        if(pendingOnly){
            val pending=data.bills.filter{it.stockPending}
            views.addView(button("‹ Expenses",false){pendingOnly=false;scroll.scrollTo(0,0);render()})
            views.addView(label("Pending stock quantities (${pending.size})",20f,true))
            views.addView(label("All periods · Select a bill to enter quantities",13f,color=muted))
            pending.sortedByDescending{it.date}.forEach{bill->views.addView(card().apply{
                addView(label(catalog.expense.findType(bill.typeCode)?.second?.name?:bill.typeCode,15f,true))
                addView(label(money(bill.amount),19f,true))
                addView(label("${bill.vendorName} · ${bill.date}",12f,color=muted))
                if(writable)addView(button("Enter quantities  ›",false){directStockForm(bill)})
            })}
            if(pending.isEmpty())views.addView(label("No pending stock quantities",14f,color=muted))
            return
        }
        if (duesOnly) { renderLifetimeDues(data); return }
        val controls = card()
        val modes = row()
        listOf("Month", "FY", "Custom").forEach { mode ->
            modes.addView(button(mode, periodMode == mode) {
                if (mode == "Custom") {
                    chooseRange(customFrom, customTo) { from, to ->
                        customFrom = from; customTo = to; periodMode = mode; render()
                    }
                } else {
                    periodMode = mode
                    if (mode == "FY") financialStart = currentFinancialStart()
                    render()
                }
            }, LinearLayout.LayoutParams(0,-2,1f))
        }
        controls.addView(modes)
        val (from,to) = range()
        val dateRow = row()
        dateRow.addView(button("‹", false) {
            if (periodMode == "FY") financialStart = (financialStart - 1).coerceAtLeast(2000)
            else if (periodMode == "Month") month = month.minusMonths(1)
            render()
        })
        dateRow.addView(label(when (periodMode) {
            "FY" -> "FY ${from.year}–${to.year.toString().takeLast(2)}"
            "Custom" -> "${from.format(format)} – ${to.format(format)}"
            else -> month.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH))
        }, 16f, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0,-2,1f))
        dateRow.addView(button("›", false) {
            if (periodMode == "FY") financialStart = (financialStart + 1).coerceAtMost(currentFinancialStart())
            else if (periodMode == "Month") month = month.plusMonths(1).coerceAtMost(YearMonth.now())
            render()
        })
        controls.addView(dateRow)
        val selected = data.bills.filter { it.date in from..to && !it.date.isAfter(LocalDate.now()) }
        val accounts=people
        val selectedCharges=accounts?.charges.orEmpty().filter{!it.isTax&&!it.date.isAfter(LocalDate.now())&&
            (if(periodMode=="Custom")it.date in from..to else it.period in YearMonth.from(from)..YearMonth.from(to))}
        val taxCharges=accounts?.charges.orEmpty().filter{it.period in YearMonth.from(from)..YearMonth.from(to)}
        val legacy=selectedCharges.any{it.legacyBundledTax}
        val totals = FinanceActivityPolicy.totals(selected.map { it.amount to it.paid }+selectedCharges.map{it.amount to it.paid})
        val taxDue=taxCharges.sumOf{it.governmentDue+(if(it.isTax)it.due else 0L)}
        val summary = row()
        listOf("Total bills" to totals.billed, "Settled" to totals.paid,
            "Dues" to Math.addExact(totals.due,taxDue)).forEachIndexed { i, entry ->
            summary.addView(col().apply {
                gravity=Gravity.CENTER
                setPadding(dp(2),dp(8),dp(2),dp(8))
                addView(label(entry.first+(if(i==2)" ›" else ""), 12f, color = if(i==2)red else muted))
                addView(label(money(entry.second), 15f, true, if(i==2) red else if(i==1) teal else ink).apply{gravity=Gravity.CENTER})
                if(i==2){
                    background=GradientDrawable().apply{setColor(Color.parseColor("#FDEBEC"));cornerRadius=dp(12).toFloat()}
                    setOnClickListener{duesOnly=true;loadPeople();render()}
                }
            }, LinearLayout.LayoutParams(0,-2,1f))
        }
        controls.addView(summary)
        if(writable&&periodMode=="Month"&&month<YearMonth.now())controls.addView(button("Provisional period controls",false){periodReview(month)})

        if(accounts==null)controls.addView(label("Supplier totals only until property accounts load.",12f,color=red))
        else {
            controls.addView(label("${money(selected.sumOf{it.due})} vendor · ${money(selectedCharges.sumOf{it.due})} salary / recurring · ${money(taxDue)} rent GST / RCM",12f,color=muted))
            if(legacy)controls.addView(label("Earlier staging landlord GST was bundled with rent. Those recorded balances remain unchanged pending review.",12f,color=amber))
        }
        val advanceDate=minOf(to,LocalDate.now())
        val staffAdvances=accounts?.employeeAdvancesAsOf(advanceDate)
        val available=PmsFinanceLedger.availableVendorAdvances(data,advanceDate)
        val pending = data.bills.count { it.stockPending }
        val tiles=row()
        tiles.addView(card().apply{
            background=GradientDrawable().apply{setColor(Color.parseColor("#E5F1FC"));cornerRadius=dp(12).toFloat()}
            addView(label("Pending quantities",14f,true));addView(label("$pending pending · All periods",12f,color=muted))
            setOnClickListener{pendingOnly=!pendingOnly;render()}
        },LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(6)})
        val advanceTotal=available.sumOf{it.available}+(staffAdvances?.sumOf{it.available}?:0L)
        tiles.addView(card().apply{
            background=GradientDrawable().apply{setColor(Color.parseColor("#FFF4DB"));cornerRadius=dp(12).toFloat()}
            addView(label("Advance paid",14f,true));addView(label(if(staffAdvances==null)"Vendor "+money(advanceTotal)+" · Staff —" else money(advanceTotal)+" available",12f,color=muted))
            setOnClickListener {
            val detail=col()
            detail.addView(label("Available on ${advanceDate.format(format)}",16f,true))
            for((id,rows) in available.groupBy{it.vendorId})detail.addView(label(
                (data.vendors.firstOrNull{it.id==id}?.name ?: "Vendor")+
                " · "+money(rows.fold(0L){a,v->Math.addExact(a,v.available)}),14f))
            if(available.isEmpty())detail.addView(label("No unallocated vendor advances",14f))
            if(staffAdvances!=null)staffAdvances.forEach{a->detail.addView(label(a.name+" · "+money(a.available),14f))}
            else detail.addView(label("Staff advance balances unavailable",13f,color=muted))
            AlertDialog.Builder(host).setTitle("Advance paid").setView(ScrollView(host).apply{addView(detail)})
                .setPositiveButton("Close",null).show()
            }
        },LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(tiles)
        controls.addView(label("Advances as of ${advanceDate.format(format)} · Vendors ${money(available.sumOf{it.available})} · Staff ${staffAdvances?.let{money(it.sumOf{a->a.available})}?:"—"}",12f,color=muted))
        if(pendingOnly)controls.addView(button("‹ All expenses",false){pendingOnly=false;render()})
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
        views.addView(controls)
        if(!pendingOnly){
            views.addView(row().apply{
                addView(label("Recent activity",21f,true),LinearLayout.LayoutParams(0,-2,1f))
                addView(button(if(allActivity)"Show less" else "View all ›",false){allActivity=!allActivity;render()})
            })
            views.addView(row().apply{
                listOf("All","Bills","Payments","Advances","Revenue").forEach{mode->
                    addView(button(mode,activityMode==mode){activityMode=mode;allActivity=false;render()}.apply{textSize=11f;minWidth=0;minimumWidth=0;setPadding(0,0,0,0);maxLines=1},LinearLayout.LayoutParams(0,-2,1f))
                }
            })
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
                val events=PmsFinanceActivity.entries(data,accounts,from,to,LocalDate.now()).filter{e->
                    when(activityMode){"Payments"->e.kind in listOf("PAYMENT","REVERSAL","ADJUSTMENT");"Advances"->e.kind in listOf("ADVANCE","ADJUSTMENT","REVERSAL");else->true}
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
                if(events.isEmpty())views.addView(label("No transactions in this period",14f,color=muted))
                if(!allActivity&&events.size>6)views.addView(button("View all ${events.size} activities",false){allActivity=true;render()})
                return
            }
        }
        val visible=if(pendingOnly)data.bills.filter{it.stockPending} else selected
        if (visible.isEmpty()&&(pendingOnly||selectedCharges.isEmpty())) views.addView(card().apply { addView(label("No expenses in this period",14f,color=muted)) })
        for (bill in visible.sortedWith(compareByDescending<PmsBill> { it.date }.thenBy { it.id })) {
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
        if(!pendingOnly){
            for(c in selectedCharges.sortedByDescending{it.date})views.addView(card().apply{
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
    private fun renderLifetimeDues(data:PmsLedgerSnapshot) {
        val today=LocalDate.now()
        val open=data.bills.filter { it.due>0L && !it.date.isAfter(today) }
        val p=people
        val charges=p?.charges?.filter { !it.date.isAfter(today) }.orEmpty()
        val supplierDue=FinanceActivityPolicy.totals(open.map { it.amount to it.paid }).due
        val otherDue=charges.filterNot{it.isTax}.fold(0L) { sum,c -> Math.addExact(sum,c.due) }
        val taxDue=charges.fold(0L) { sum,c -> Math.addExact(sum,c.governmentDue+(if(c.isTax)c.due else 0L)) }
        views.addView(card().apply {
            addView(button("‹ Expenses",false) { duesOnly=false;render() })
            addView(label("Payments & Dues",20f,true))
            addView(label("Lifetime unpaid balances · As of today",13f,color=muted))
            if(p!=null) addView(label("Total recorded outstanding ${money(Math.addExact(Math.addExact(supplierDue,otherDue),taxDue))}",21f,true,red))
            else addView(label("Full outstanding unavailable until accounts load",14f,true,red))
            addView(label("Suppliers ${money(supplierDue)}",15f,true))
            if(p!=null) {
                addView(label("Salary & recurring payees ${money(otherDue)} · Rent GST / RCM ${money(taxDue)}",13f,color=muted))
                addView(label("Recorded liabilities only; unissued obligations not included.",12f,color=muted))
            } else {
                addView(label(if(peopleLoading)"Loading property accounts…" else peopleError ?: "Accounts not loaded",13f,color=muted))
                if(!peopleLoading)addView(button("Retry",false){loadPeople()})
            }
        })
        for((vendorId,bills) in open.groupBy{it.vendorId}.entries.sortedBy{it.value.first().vendorName.lowercase()}) {
            val name=data.vendors.firstOrNull{it.id==vendorId}?.name ?: bills.first().vendorName
            views.addView(card().apply {
                addView(label(name,17f,true))
                addView(label("Outstanding ${money(bills.fold(0L){a,b->Math.addExact(a,b.due)})}",16f,true,red))
                for(b in bills.sortedWith(compareBy<PmsBill>{it.date}.thenBy{it.id})){
                    val title=if(b.notes.startsWith("Purchase Order · "))b.notes.split(" · ").take(2).joinToString(" · ") else catalog.expense.findType(b.typeCode)?.second?.name ?: b.typeCode
                    addView(label("${b.date.format(format)} · $title · ${money(b.due)}",13f))
                }
                if(writable && data.vendors.any{it.id==vendorId})addView(button("Pay $name"){vendorPaymentForm(vendorId,name)})
                else if(data.vendors.none{it.id==vendorId})addView(label("Missing payee · review before payment",12f,color=red))
            })
        }
        for((id,group) in charges.filter{!it.isTax&&it.due>0}.groupBy{it.sourceId}){
            views.addView(card().apply{
                addView(label(group.first().name+" · "+money(group.sumOf{it.due}),17f,true))
                group.sortedWith(compareBy<PmsCharge>{it.date}.thenBy{it.dueDate}.thenBy{it.id}).forEach{c->addView(label("${c.period} · ${c.kind} · ${money(c.due)}",13f))}
                if(writable)addView(button("Pay ${group.first().name}"){peoplePayeeForm(id,group.first().name)})
            })
        }
        for(c in charges.filter{(it.isTax&&it.due>0L)||it.governmentDue>0L}.sortedWith(compareBy<PmsCharge>{it.name}.thenBy{it.date})){
            views.addView(card().apply {
                addView(label(c.name+(if(c.isTax)" · ${c.taxMode}" else ""),17f,true))
                addView(label("${c.period} · ${c.kind} · Due ${money(c.due)}",14f))
                if(c.governmentDue>0L)addView(label("Government due ${money(c.governmentDue)}",14f))
                if(writable&&c.isTax&&c.due>0L)addView(button("Record landlord GST payment"){peoplePayment(c,false)})
                if(writable&&c.governmentDue>0L)addView(button("Record government payment",false){peoplePayment(c,true)})
            })
        }
        if(open.isEmpty()&&p!=null&&charges.none{it.due>0L||it.governmentDue>0L})
            views.addView(label("No recorded outstanding bills",14f,color=muted))
    }

    private fun peoplePayeeForm(id:String,name:String){
        val p=people?:return
        val total=p.charges.filter{it.sourceId==id&&!it.isTax&&it.date<=LocalDate.now()}.sumOf{it.due}
        if(total<=0L)return
        val f=col();val amount=edit("Amount (₹)",java.math.BigDecimal.valueOf(total,2).toPlainString(),18,true)
        val date=dateField(LocalDate.now());val method=spinner(PmsFinanceLedger.methods);val ref=edit("Reference","",120)
        val review=label("",14f)
        fun plan()=(people?:error("Refresh accounts")).payeePlan(id,LocalDate.parse(date.text.toString()),PmsFinanceLedger.parseMoney(amount.text.toString()))
        fun update(){review.text=runCatching{plan().joinToString("\n"){a->val c=p.charges.first{it.id==a.billId};"${c.period} · ${money(a.amountPaise)}"}}.getOrElse{it.message?:"Check payment"}}
        f.addView(label("Oldest bills first · $name",16f,true));listOf(amount,date,method,ref,review).forEach{f.addView(it)}
        listOf(amount,date).forEach{v->v.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=update()
            override fun afterTextChanged(s:Editable?)=Unit
        })};update()
        saveDialog("Review payee payment",f){
            val a=PmsFinanceLedger.parseMoney(amount.text.toString())
            peopleAction("PAY_PEOPLE",mapOf("sourceId" to id,"amount" to a,"date" to date.text.toString(),"method" to method.selectedItem.toString(),"reference" to ref.text.toString(),"allocations" to plan().map{mapOf("billId" to it.billId,"amountPaise" to it.amountPaise)}))
        }
    }
    /** The legacy payee payment workflow: review an oldest-first allocation, then record once. */
    private fun vendorPaymentForm(vendorId:String,name:String) {
        if(!writable||!sessionValid())return
        val current=snapshot ?: return
        val total=current.bills.filter{it.vendorId==vendorId&&!it.date.isAfter(LocalDate.now())}.fold(0L){a,b->Math.addExact(a,b.due)}
        if(total<=0L)return
        val form=col()
        val amount=edit("Payment amount (₹)",java.math.BigDecimal.valueOf(total,2).stripTrailingZeros().toPlainString(),18,true)
        val date=dateField(LocalDate.now())
        val methods=listOf("Bank","UPI","Cash","Other")
        val method=spinner(methods)
        val reference=edit("Reference / remarks","",240)
        form.addView(label("$name · Available to settle ${money(total)}",15f,true))
        form.addView(amount);form.addView(date);form.addView(method);form.addView(reference)
        form.addView(label("Settles oldest open bills first. Original bill months stay unchanged.",13f,color=muted))
        val d=AlertDialog.Builder(host).setTitle("Record payment").setView(ScrollView(host).apply{addView(form)})
            .setNegativeButton("Cancel",null).setPositiveButton("Review payment",null).create()
        dialog=d
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val a=PmsFinanceLedger.parseMoney(amount.text.toString())
                    val day=LocalDate.parse(date.text.toString())
                    require(!day.isAfter(LocalDate.now())){"Future payments cannot be recorded"}
                    val fresh=checkNotNull(snapshot){"Refresh accounts"}
                    val plan=PmsFinanceLedger.vendorPlan(fresh,vendorId,day,a)
                    val m=methods[method.selectedItemPosition].let{if(it=="Bank")"Bank transfer" else it}
                    val ref=reference.text.toString().trim()
                    val review=col()
                    review.addView(label("Pay ${money(a)} to $name?",19f,true))
                    for(allocation in plan){
                        val b=fresh.bills.first{it.id==allocation.billId}
                        review.addView(label("${b.date.format(format)} · ${catalog.expense.findType(b.typeCode)?.second?.name ?: b.typeCode} · ${money(allocation.amountPaise)}",14f))
                    }
                    val remaining=fresh.bills.filter{it.vendorId==vendorId&&!it.date.isAfter(LocalDate.now())}.fold(0L){sum,b->Math.addExact(sum,b.due)}-a
                    review.addView(label("Remaining due after payment: ${money(remaining)}",15f,true))
                    val op=UUID.randomUUID().toString()
                    d.dismiss()
                    saveDialog("Confirm actual payment",review) {
                        val task:suspend ()->Unit={
                            store.purchase("PAY_VENDOR",op,mapOf("vendorId" to vendorId,"date" to day.toString(),"amount" to a,"method" to m,"reference" to ref,
                                "allocations" to plan.map{mapOf("billId" to it.billId,"amountPaise" to it.amountPaise)}))
                        }
                        task
                    }
                }catch(e:Exception){Toast.makeText(host,e.message ?: "Review payment",Toast.LENGTH_LONG).show()}
            }
        }
        d.show()
    }

    private fun renderVendors(data: PmsLedgerSnapshot) {
        val accounts=PmsFinanceLedger.vendorAccounts(data,LocalDate.now())
        val selected = accounts.firstOrNull { it.vendor.id == statementVendor }
        if (selected != null) {
            renderStatement(data, selected.vendor,selected.registered)
            return
        }
        views.addView(row().apply{
            addView(label("Suppliers and landlords",13f,color=muted),LinearLayout.LayoutParams(0,-2,1f))
            if(writable)addView(button("+ Add vendor",false){vendorForm(null)})
        })
        val search=edit("Search vendors",vendorQuery,100)
        views.addView(search)
        val results=col()
        views.addView(results)
        fun showResults(){
            results.removeAllViews()
            val vendors=accounts.filter{it.vendor.name.contains(vendorQuery,true)}
            results.addView(label("${vendors.size} vendors",13f,true,muted))
            for(account in vendors){
                val vendor=account.vendor
                val due=account.due
                results.addView(card().apply{
                    addView(row().apply{
                        addView(col().apply{addView(label(vendor.name,17f,true));addView(label(if(vendor.archived)"Archived" else if(account.registered)"Registered vendor" else "Historical payee",13f,color=muted))},LinearLayout.LayoutParams(0,-2,1f))
                        addView(label(if(due>0)"Due "+money(due) else "No dues",14f,true,if(due>0)red else teal))
                    })
                    setOnClickListener{statementVendor=vendor.id;statementFrom=null;statementTo=null;scroll.scrollTo(0,0);render()}
                })
            }
        }
        search.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){vendorQuery=s.toString();showResults()}
            override fun afterTextChanged(s:Editable?)=Unit
        })
        showResults()
    }

    private fun renderStatement(data: PmsLedgerSnapshot,vendor:PmsVendor,registered:Boolean) {
        val entries = PmsFinanceLedger.statement(data,vendor.id)
        val due=data.bills.filter{it.vendorId==vendor.id&&!it.date.isAfter(LocalDate.now())}.fold(0L){a,b->Math.addExact(a,b.due)}
        val advances=PmsFinanceLedger.availableVendorAdvances(data,LocalDate.now()).filter{it.vendorId==vendor.id}
        val from = statementFrom
        val to = statementTo
        val selected = entries.filter { (from == null || it.date >= from) &&
            (to == null || it.date <= to) }
        views.addView(button("‹ All vendors",false){statementVendor=null;scroll.scrollTo(0,0);render()})
        views.addView(label(vendor.name,21f,true))
        views.addView(label(if(!registered)"Historical payee · Master missing" else if(vendor.archived)"Archived supplier" else "Registered supplier",12f,color=muted))
        if(!registered)views.addView(label("Historical account · Read only. The vendor master must be restored before new payments.",12f,color=muted))
        views.addView(card().apply{
            addView(label("Vendor balance",12f,color=muted))
            addView(label("Outstanding ${money(due)}",20f,true,if(due>0)red else teal))
            addView(label("Advance available ${money(advances.sumOf{it.available})}",15f,true,teal))
            addView(label("Total recorded bills ${money(data.bills.filter{it.vendorId==vendor.id}.sumOf{it.amount})}",12f,color=muted))
        })
        if(writable&&registered)views.addView(row().apply{
            if(due>0)addView(button("Pay vendor"){vendorPaymentForm(vendor.id,vendor.name)},LinearLayout.LayoutParams(0,-2,1f))
            addView(button("Edit categories",false){vendorForm(vendor)},LinearLayout.LayoutParams(0,-2,1f))
        })
        if(writable&&registered&&!vendor.archived)views.addView(button("+ Record vendor advance",false){vendorAdvanceForm(vendor)})
        views.addView(card().apply {
            val filters=row()
            filters.addView(button("All dates",false) { statementFrom=null; statementTo=null; render() },LinearLayout.LayoutParams(0,-2,1f))
            filters.addView(button("Custom",false) {
                chooseRange(statementFrom ?: month.atDay(1),statementTo ?: LocalDate.now()) { from,to ->
                    statementFrom=from; statementTo=to; render()
                }
            },LinearLayout.LayoutParams(0,-2,1f))
            addView(filters)
            if(statementFrom!=null) addView(label("${statementFrom!!.format(format)} – ${statementTo!!.format(format)}",13f,color=muted))
        })
        if(advances.isNotEmpty())views.addView(card().apply{
            addView(label("Available vendor advances",17f,true))
            for(a in advances.sortedByDescending{it.date}){
                addView(label("${a.date.format(format)} · ${a.method} · ${money(a.available)}",14f))
                if(writable&&registered)addView(button("Allocate to bill",false){allocateVendorAdvanceForm(a)})
            }
        })
        val opening=statementFrom?.let { start -> entries.lastOrNull { it.date < start }?.balance } ?: 0L
        if (statementFrom!=null) views.addView(card().apply { addView(label("Opening balance · ${money(opening)}",14f,true)) })
        views.addView(row().apply {
            val exportRows=listOf(PmsStatementExport.Row(from?.toString().orEmpty(),"Opening balance",0L,opening))+
                selected.map { e->
                    val bill=data.bills.firstOrNull{it.id==e.id&&e.amount>0}
                    val title=bill?.let{catalog.expense.findType(it.typeCode)?.second?.name} ?: e.title
                    PmsStatementExport.Row(e.date.toString(),title,e.amount,e.balance)
                }
            listOf("PDF","Excel").forEach{kind->addView(button("Export "+kind,false){
                if(sessionValid())runCatching{PmsStatementExport.share(host,propertyLabel+" · "+vendor.name,if(from==null)"All dates" else "$from – $to",exportRows,kind=="Excel")}.onFailure{Toast.makeText(host,"Could not create statement",Toast.LENGTH_LONG).show()}
            },LinearLayout.LayoutParams(0,-2,1f))}
        })

        views.addView(label("Vendor Statement",18f,true))
        views.addView(label("Bills increase dues · Payments reduce dues · One row per actual payment",11f,color=muted))
        for (entry in selected.asReversed()) {
            val bill = data.bills.firstOrNull { it.id==entry.id && entry.amount>0 }
            val desc = bill?.let { catalog.expense.findType(it.typeCode)?.second?.name } ?: entry.title
            views.addView(card().apply {
                val r=row()
                val color=if(entry.amount<0)teal else if(entry.id.startsWith("reversal:"))red else if(bill!=null)0xFF2563A4.toInt() else ink
                val symbol=when{entry.id.startsWith("reversal:")->"↶";entry.id.startsWith("advance:")->"◉";entry.id.startsWith("allocation:")->"↔";entry.amount<0->"↘";bill?.notes?.startsWith("Purchase Order · ")==true->"▤";else->"▣"}
                r.addView(label(symbol,22f,true,color),LinearLayout.LayoutParams(dp(32),-2))
                r.addView(col().apply{addView(label(if(entry.amount<0&&!entry.id.startsWith("advance:"))"Payment Made" else desc,14f,true,color));addView(label("${entry.date.format(format)} · Balance ${money(entry.balance)}",11f,color=muted))},LinearLayout.LayoutParams(0,-2,1f))
                r.addView(label((if(entry.amount>0)"+" else "")+money(entry.amount),14f,true,color))
                addView(r)
                if (writable && registered && bill!=null && bill.due>0) addView(button("Record payment",false) { paymentForm(bill) })
                if(writable&&registered&&entry.amount<0){
                    val payment=data.payments.firstOrNull{it.vendorId==vendor.id&&it.advanceId==null&&it.reversedOn==null&&(it.groupId?:it.id)==entry.id}
                    val advance=data.advances.firstOrNull{it.vendorId==vendor.id&&it.reversedOn==null&&it.allocated==0L&&"advance:"+it.id==entry.id}
                    if(payment!=null)addView(button("Reverse recorded payment",false){reverseVendorPayment(vendor,payment.groupId?:payment.id,false)})
                    if(advance!=null)addView(button("Reverse unallocated advance",false){reverseVendorPayment(vendor,advance.id,true)})
                }
            })
        }
        if(selected.isEmpty()) views.addView(card().apply { addView(label("No activity",14f,color=muted)) })
    }

    private fun reverseVendorPayment(vendor:PmsVendor,id:String,isAdvance:Boolean){
        val f=col();val reason=edit("Specific reversal reason (8+ characters)","",240)
        f.addView(label("Correct an erroneous recorded entry. This does not transfer or refund money. The original entry and its reversal remain in the statement.",14f));f.addView(reason)
        val op=UUID.randomUUID().toString()
        saveDialog("Reverse recorded ${if(isAdvance)"advance" else "payment"}",f){
            val fields=mapOf("vendorId" to vendor.id,"paymentId" to id,"isAdvance" to isAdvance,"reason" to reason.text.toString())
            val task:suspend ()->Unit={store.purchase("REVERSE_VENDOR_PAYMENT",op,fields);Unit}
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
        val bills=snapshot?.bills.orEmpty().filter{it.vendorId==advance.vendorId&&it.due>0L&&!it.date.isAfter(LocalDate.now())}.sortedWith(compareBy<PmsBill>{it.date}.thenBy{it.id})
        if(bills.isEmpty()){Toast.makeText(host,"This vendor has no unpaid bill",Toast.LENGTH_SHORT).show();return}
        AlertDialog.Builder(host).setTitle("Apply ${money(advance.available)} advance")
            .setItems(bills.map{"${catalog.expense.findType(it.typeCode)?.second?.name ?: it.typeCode} · ${it.date} · Due ${money(it.due)}"}.toTypedArray()){_,index->
                val bill=bills[index];val limit=minOf(advance.available,bill.due);val f=col()
                val amount=edit("Amount to adjust (₹)",java.math.BigDecimal.valueOf(limit,2).stripTrailingZeros().toPlainString(),18,true)
                f.addView(amount);f.addView(label("Uses an existing advance; no new cash payment will be recorded.",13f,color=muted))
                val op=UUID.randomUUID().toString()
                saveDialog("Allocate to bill",f){
                    val a=PmsFinanceLedger.parseMoney(amount.text.toString());FinanceActivityPolicy.validateSettlement(a,limit)
                    val task:suspend ()->Unit={store.purchase("ALLOCATE_VENDOR_ADVANCE",op,mapOf("advanceId" to advance.id,"billId" to bill.id,"amount" to a))}
                    task
                }
            }.setNegativeButton("Cancel",null).show()
    }

    private fun vendorForm(existing:PmsVendor?) {
        val form=col()
        val name=edit("Vendor name",existing?.name.orEmpty(),120)
        val phone=edit("Business phone (optional)",existing?.phone.orEmpty(),40)
        val selected=existing?.typeCodes.orEmpty().toMutableSet()
        val archived=spinner(listOf("Active","Archived")).apply { setSelection(if(existing?.archived==true)1 else 0) }
        val reason=edit("Reason for change", "",240)
        form.addView(name); form.addView(phone)
        val choose=button("Expense types · ${selected.size}",false) {}
        choose.setOnClickListener {
            val all=catalog.types.filter{(c,t)->catalog.vendorSelectable(c,t)||t.code in selected}
            val checked=all.map { it.second.code in selected }.toBooleanArray()
            AlertDialog.Builder(host).setTitle("Supplier expense types")
                .setMultiChoiceItems(all.map { "${it.first.name} · ${it.second.name}" }.toTypedArray(),checked) { _,index,value -> checked[index]=value }
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Apply") { _,_ ->
                    selected.clear(); all.forEachIndexed { index,pair -> if(checked[index]) selected.add(pair.second.code) }
                    choose.text="Expense types · ${selected.size}"
                }.show()
        }
        form.addView(choose)
        if(existing!=null) { form.addView(archived); form.addView(reason) }
        val id=existing?.id ?: UUID.randomUUID().toString()
        saveDialog(if(existing==null)"Add vendor · $propertyLabel" else "Edit vendor",form) {
            val n=name.text.toString().trim()
            val p=phone.text.toString().trim()
            val types=selected.toSet()
            val isArchived=existing!=null && archived.selectedItemPosition==1
            val why=reason.text.toString().trim()
            require(n.isNotBlank() && types.isNotEmpty()) { "Enter vendor name and expense types" }
            require(existing==null || why.length>=5) { "Enter a reason for change" }
            val operation: suspend () -> Unit = { store.saveVendor(id,existing,n,p,types,isArchived,why) }
            operation
        }
    }

    private fun expenseForm(data:PmsLedgerSnapshot) {
        val form=col()
        form.addView(label("For a purchase order invoice, use Purchase.",12f,color=muted))
        val eligible=data.vendors.filter { !it.archived && it.typeCodes.isNotEmpty() }
        val vendor=spinner(listOf("Select supplier","Random Purchase")+eligible.map { it.name })
        val category=spinner(listOf("Select category"))
        val type=spinner(listOf("Select expense type"))
        val amount=edit("Bill amount (₹)", "",18,true)
        val paid=edit("Amount paid (₹)", "",18,true)
        val payment=spinner(PmsFinanceLedger.Status.entries.map { it.label })
        val gst=spinner(listOf("GST bill received?","Yes","No"))
        val dept=spinner(FinanceGlobalCatalogDefaults.departments)
        val date=dateField(LocalDate.now())
        val note=edit("Invoice reference / remarks","",500)
        val method=spinner(PmsFinanceLedger.methods)
        val pending=label("",13f,true,amber)
        var categories=catalog.expense.categories.take(0)
        var types=catalog.types.take(0)
        fun currentVendor()=eligible.getOrNull(vendor.selectedItemPosition-2)
        fun updatePay() {
            val random=vendor.selectedItemPosition==1
            if(random && payment.selectedItemPosition != 2) payment.setSelection(2)
            payment.isEnabled=!random && vendor.selectedItemPosition>1
            paid.visibility=if(!random && payment.selectedItemPosition==1) View.VISIBLE else View.GONE
            method.visibility=if(random || payment.selectedItemPosition>0) View.VISIBLE else View.GONE
        }
        fun updateType() {
            val selection=types.getOrNull(type.selectedItemPosition-1) ?: run { pending.text=""; return }
            val config=catalog.config(selection.second.code)
            dept.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(config.department).coerceAtLeast(0))
            pending.text=if(config.stockable) "Stock quantities required · Pending until entered" else ""
        }
        fun refreshTypes() {
            val cat=categories.getOrNull(category.selectedItemPosition-1)
            types=if(cat==null) emptyList() else catalog.expenseAllowed(currentVendor()).filter { it.first.code==cat.code }
            type.adapter=adapter(listOf("Select expense type")+types.map { it.second.name })
            type.setSelection(0)
            updateType()
        }
        vendor.onItemSelectedListener=listener {
            categories=if(vendor.selectedItemPosition==0) emptyList() else catalog.expenseAllowed(currentVendor()).map { it.first }.distinctBy { it.code }
            category.adapter=adapter(listOf("Select category")+categories.map { it.name })
            category.setSelection(0); refreshTypes()
            if(vendor.selectedItemPosition!=1) payment.setSelection(0)
            updatePay()
        }
        category.onItemSelectedListener=listener { refreshTypes() }
        type.onItemSelectedListener=listener { updateType() }
        payment.onItemSelectedListener=listener { updatePay() }
        listOf<View>(vendor,category,type,amount,payment,paid,method,gst,pending,label("Department",12f,color=muted),
            dept,label("Invoice date",12f,color=muted),date,note).forEach { form.addView(it) }
        updatePay()
        val id=UUID.randomUUID().toString()
        saveDialog("Add expense · $propertyLabel",form) {
            require(vendor.selectedItemPosition>0) { "Select supplier" }
            val random=vendor.selectedItemPosition==1
            val v=currentVendor()
            require(random || v!=null) { "Select a vendor" }
            val selected=types.getOrNull(type.selectedItemPosition-1) ?: error("Select expense type")
            require(gst.selectedItemPosition>0) { "Select GST bill status" }
            val total=PmsFinanceLedger.parseMoney(amount.text.toString())
            val status=PmsFinanceLedger.Status.entries[payment.selectedItemPosition]
            val p=PmsFinanceLedger.initialPaid(total,status,
                if(status==PmsFinanceLedger.Status.PARTIAL && !random)PmsFinanceLedger.parseMoney(paid.text.toString()) else 0,random)
            val invoiceDate=LocalDate.parse(date.text.toString())
            require(invoiceDate<=LocalDate.now() && invoiceDate.year>=2020) { "Invalid invoice date" }
            val record=PmsBill(id,v?.id ?: RANDOM_PURCHASE,v?.name ?: "Random Purchase",selected.first.code,selected.second.code,
                FinanceGlobalCatalogDefaults.departments[dept.selectedItemPosition],total,p,invoiceDate,gst.selectedItemPosition==1,
                note.text.toString().trim(),catalog.config(selected.second.code).stockable)
            val payMethod=PmsFinanceLedger.methods[method.selectedItemPosition]
            val operation: suspend () -> Unit = { store.createBill(id,record,payMethod,"") }
            operation
        }
    }

    private fun manualCorrection(bill:PmsBill){
        val current=snapshot ?: return
        if(bill.paid>0L || current.payments.any{it.billId==bill.id&&it.reversedOn==null} ||
            bill.stockTracked&&!bill.stockPending || bill.vendorId==RANDOM_PURCHASE){
            AlertDialog.Builder(host).setTitle("Expense correction protected")
                .setMessage("Correct recorded payments or confirmed stock through the ledger first. Random purchases are immediately paid.")
                .setPositiveButton("Close",null).show()
            return
        }
        val f=col();val amount=edit("Corrected amount (₹)",java.math.BigDecimal.valueOf(bill.amount,2).toPlainString(),18,true)
        val date=dateField(bill.date);val gst=CheckBox(host).apply{text="GST bill";isChecked=bill.gstBill}
        val notes=edit("Invoice remarks",bill.notes,500);val reason=edit("Correction reason","",240)
        val discard=CheckBox(host).apply{text="Discard erroneous unpaid bill";isEnabled=current.payments.none{it.billId==bill.id}}
        val existing=current.vendors.firstOrNull{it.id==bill.vendorId} ?: PmsVendor(bill.vendorId,bill.vendorName,archived=true)
        val vendors=listOf(existing)+current.vendors.filter{it.id!=existing.id&&!it.archived&&it.typeCodes.isNotEmpty()}
        val supplier=spinner(vendors.map{it.name});val type=spinner(emptyList())
        val dept=spinner(FinanceGlobalCatalogDefaults.departments)
        var choices=catalog.types.take(0)
        fun refresh(){
            val v=vendors[supplier.selectedItemPosition.coerceAtLeast(0)]
            choices=(catalog.expenseAllowed(v)+if(v.id==existing.id)catalog.types.filter{it.second.code==bill.typeCode}else emptyList()).distinctBy{it.second.code}
            type.adapter=adapter(choices.map{"${it.first.name} · ${it.second.name}"})
            type.setSelection(choices.indexOfFirst{it.second.code==bill.typeCode}.coerceAtLeast(0))
        }
        supplier.onItemSelectedListener=listener{refresh()}
        type.onItemSelectedListener=listener{
            val selected=choices.getOrNull(type.selectedItemPosition)
            val d=if(selected?.second?.code==bill.typeCode)bill.department else selected?.let{catalog.config(it.second.code).department}
            dept.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(d ?: bill.department).coerceAtLeast(0))
        }
        refresh()
        f.addView(label("Unpaid manual expenses may be corrected with a reason. Confirmed stock and PO bills are source-locked.",13f))
        listOf<View>(supplier,type,dept,amount,date,gst,notes,reason,discard).forEach{f.addView(it)}
        val op=UUID.randomUUID().toString()
        saveDialog("Correct manual expense",f){
            val fields=mapOf("billId" to bill.id,"revision" to bill.revision,"reason" to reason.text.toString())
            val action=if(discard.isChecked)"DISCARD_MANUAL_BILL" else "EDIT_MANUAL_BILL"
            val payload=if(discard.isChecked)fields else fields+mapOf("amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"date" to date.text.toString(),"gst" to gst.isChecked,"notes" to notes.text.toString(),"vendorId" to vendors[supplier.selectedItemPosition].id,"typeCode" to (choices.getOrNull(type.selectedItemPosition) ?: error("Select expense type")).second.code,"department" to FinanceGlobalCatalogDefaults.departments[dept.selectedItemPosition])
            val task:suspend ()->Unit={store.purchase(action,op,payload);Unit}
            task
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
        if(writable)views.addView(button("+ Create new order"){orderForm(data)})
        views.addView(button("Monthly stock  ›",false){purchaseMode="Stock";stockMonth=YearMonth.now();loadStock()})
        val orders=purchaseOrders
        if(orders==null){
            views.addView(label(if(purchaseError)"Purchasing sync unavailable" else "Syncing orders…",14f,color=muted))
            if(purchaseError)views.addView(button("Retry",false){retry()})
            return
        }
        val statuses=listOf("Pending delivery" to "PENDING_DELIVERY","Pending invoice" to "PENDING_INVOICE","Short delivery" to "SHORT_DELIVERY","Delivered" to "DELIVERED","Cancelled" to "CANCELLED")
        if(!orderFilterOpen){
            views.addView(label("Orders to complete",20f,true))
            views.addView(label("${orders.count{it.status in listOf("PENDING_DELIVERY","PENDING_INVOICE","SHORT_DELIVERY")}} orders need attention",13f,color=muted))
            fun tile(name:String,status:String,fill:String,tint:String,subtitle:String)=card().apply{
                background=GradientDrawable().apply{setColor(Color.parseColor(fill));cornerRadius=dp(14).toFloat()}
                addView(label(orders.count{it.status==status}.toString()+"  ›",28f,true,Color.parseColor(tint)))
                addView(label(name,16f,true));addView(label(subtitle,12f,color=muted))
                setOnClickListener{orderFilter=name;orderFilterOpen=true;scroll.scrollTo(0,0);render()}
            }
            views.addView(row().apply{
                addView(tile("Pending delivery","PENDING_DELIVERY","#E5F1FC","#22649A","Awaiting goods"),LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(6)})
                addView(tile("Pending invoice","PENDING_INVOICE","#FFF4DB","#996300","Awaiting bill"),LinearLayout.LayoutParams(0,-2,1f))
            })
            views.addView(tile("Short delivery","SHORT_DELIVERY","#FDEBEC","#B73543","Missing items"))
            views.addView(label("Order history",20f,true))
            views.addView(tile("Delivered","DELIVERED","#E3F5E9","#257247","Completed orders & bill references"))
            views.addView(button("Cancelled orders · ${orders.count{it.status=="CANCELLED"}}",false){orderFilter="Cancelled";orderFilterOpen=true;render()})
            return
        }
        views.addView(button("‹ Orders",false){orderFilterOpen=false;render()})
        views.addView(label(orderFilter,20f,true))
        val selected=orders.filter { it.status==statuses.firstOrNull { s->s.first==orderFilter }?.second }
        if(selected.isEmpty())views.addView(card().apply{addView(label("No $orderFilter orders",14f,color=muted))})
        selected.forEach { order ->
            views.addView(card().apply {
                addView(label("${order.number} · ${order.vendorName}",18f,true))
                addView(label("${order.date.format(format)} · ${order.department}",13f,color=muted))
                addView(label(catalog.expense.findType(order.typeCode)?.second?.name ?: order.typeCode,14f))
                addView(label("${order.lines.size} items · ${order.lines.count{it.outstanding>0}} outstanding",
                    13f,true,if(order.status=="SHORT_DELIVERY")amber else teal))
                order.invoiceAmount?.let{addView(label(money(it),18f,true))}
                val actions=row()
                actions.addView(button("View / share",false){orderDetails(order)},LinearLayout.LayoutParams(0,-2,1f))
                if(writable){
                    when(order.status){
                        "PENDING_DELIVERY","SHORT_DELIVERY" -> actions.addView(button("Receive"){receiveForm(order)},LinearLayout.LayoutParams(0,-2,1f))
                        "PENDING_INVOICE" -> actions.addView(button("Add invoice"){invoiceForm(order)},LinearLayout.LayoutParams(0,-2,1f))
                    }
                }
                addView(actions)
            })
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
    private fun fullItemFlow(title:String,header:LinearLayout,itemsFor:()->List<HotelPurchaseItem>,
                             groupsFor:()->List<HotelPurchaseCategory>,reviewLabel:String,confirmLabel:String,
                             reviewContext:()->String,prepare:(List<Map<String,Any?>>)->(suspend ()->Unit)){
        if(!writable||!sessionValid())return
        itemDialog?.dismiss()
        val d=Dialog(host)
        itemDialog=d
        val quantities=linkedMapOf<String,Double>();val units=linkedMapOf<String,String>();val departments=linkedMapOf<String,String>()
        var group:String?=null;var query=""
        val outer=col().apply{setBackgroundColor(Color.WHITE);setPadding(dp(10),dp(12),dp(10),dp(6))}
        val page=LinearLayout(host).apply{orientation=VERTICAL}
        outer.addView(row().apply{
            addView(button("‹",false){d.dismiss()})
            addView(label(title,19f,true),LinearLayout.LayoutParams(0,-2,1f))
            addView(button("×",false){d.dismiss()})
        })
        outer.addView(header)
        outer.addView(page,LinearLayout.LayoutParams(-1,0,1f))
        lateinit var picker:()->Unit
        fun review(){
            page.removeAllViews();header.visibility=View.GONE
            val backToItems=button("‹ Back to items",false){}
            page.addView(backToItems)
            page.addView(label(reviewLabel,20f,true))
            page.addView(card().apply{addView(label(propertyLabel,13f,true,teal));addView(label(reviewContext(),17f,true))})
            val list=col();page.addView(ScrollView(host).apply{addView(list)},LinearLayout.LayoutParams(-1,0,1f))
            val chosen=FinanceSharedItemSelectionPolicy.selectedLines(itemsFor(),quantities,units)
            val owners=mutableListOf<RowFields>()
            val total=label("Total Items: ${chosen.size}",16f,true)
            chosen.forEach{(item,q)->
                val wrapper=col()
                val quantity=edit("Quantity",java.math.BigDecimal.valueOf(q).stripTrailingZeros().toPlainString(),18,true).apply{gravity=Gravity.CENTER;setSelectAllOnFocus(true)}
                val unitOptions=FinancePurchaseUnitPolicy.options(catalog.unit(item),item.unit)
                val unit=spinner(unitOptions).apply{setSelection(unitOptions.indexOf(item.unit).coerceAtLeast(0))}
                val choices=listOf("Choose stock department")+stockOwners
                val dept=spinner(choices).apply{setSelection((departments[item.id]?:PmsStockDepartment.owner(item.categoryId,item.id))?.let{choices.indexOf(it).coerceAtLeast(0)}?:0)}
                val fields=RowFields(item,unit,dept,quantity,wrapper)
                owners.add(fields)
                wrapper.addView(row().apply{
                    addView(col().apply{addView(label(item.name,14f,true));addView(unit)},LinearLayout.LayoutParams(0,-2,1f))
                    fun change(delta:Int){
                        val n=(quantity.text.toString().toBigDecimalOrNull()?:java.math.BigDecimal.ZERO).add(java.math.BigDecimal.valueOf(delta.toLong())).max(java.math.BigDecimal.ZERO)
                        quantity.setText(n.stripTrailingZeros().toPlainString())
                    }
                    addView(button("−",false){change(-1)},LinearLayout.LayoutParams(dp(42),-2))
                    addView(quantity,LinearLayout.LayoutParams(dp(58),-2))
                    addView(button("+",false){change(1)},LinearLayout.LayoutParams(dp(42),-2))
                    addView(button("×",false){
                        owners.remove(fields);list.removeView(wrapper);quantities.remove(item.id);units.remove(item.id);departments.remove(item.id)
                        total.text="Total Items: ${owners.size}"
                    },LinearLayout.LayoutParams(dp(42),-2))
                })
                wrapper.addView(dept);rule(wrapper);list.addView(wrapper)
            }
            page.addView(total)
            backToItems.setOnClickListener {
                try {
                    owners.forEach { field ->
                        val value=PmsQuantity.parse(field.qty.text.toString(),allowZero=true)
                        if(value==0L){quantities.remove(field.item.id);units.remove(field.item.id);departments.remove(field.item.id)}
                        else {
                            quantities[field.item.id]=value/1_000_000.0
                            units[field.item.id]=field.unit.selectedItem.toString()
                            departments[field.item.id]=field.dept.selectedItem.toString()
                        }
                    }
                    picker()
                }catch(e:Exception){Toast.makeText(host,e.message?:"Check quantities",Toast.LENGTH_LONG).show()}
            }
            page.addView(button(confirmLabel){
                try{
                    val lines=owners.mapNotNull{field->
                        val qty=PmsQuantity.parse(field.qty.text.toString(),allowZero=true,decimals=3)
                        if(qty==0L)null else {
                            require(field.dept.selectedItemPosition>0){"Choose department for ${field.item.name}"}
                            mapOf("itemId" to field.item.id,"unit" to field.unit.selectedItem.toString(),"department" to stockOwners[field.dept.selectedItemPosition-1],"quantity" to qty)
                        }
                    }
                    require(lines.isNotEmpty()){"Add at least one item"}
                    val task=prepare(lines)
                    val confirm=col().apply{addView(label("Confirm ${lines.size} items for $propertyLabel",16f,true))}
                    saveDialog(confirmLabel,confirm){ {task();d.dismiss()} }
                }catch(e:Exception){Toast.makeText(host,e.message?:"Check quantities",Toast.LENGTH_LONG).show()}
            })
        }
        picker={
            page.removeAllViews();header.visibility=View.VISIBLE
            FinanceSharedItemPicker(host).render(page,groupsFor(),itemsFor(),quantities,units,group,query,
                "$reviewLabel  →",{g,q->group=g;query=q},preferredUnit={catalog.purchaseUnit(it)},onReview={review()})
        }
        // Replace selections when the supplier or expense type changes.
        header.tag={quantities.clear();units.clear();departments.clear();group=null;query="";picker()}
        d.setContentView(outer);d.show();d.window?.setLayout(-1,-1)
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        d.setOnDismissListener{if(itemDialog===d)itemDialog=null}
        picker()
    }
    private fun orderForm(data:PmsLedgerSnapshot){
        val vendors=data.vendors.filter{v->!v.archived&&catalog.allowed(v).any{catalog.config(it.second.code).groupIds.isNotEmpty()}}
        if(vendors.isEmpty()){Toast.makeText(host,"Add a vendor with purchase expense types first",Toast.LENGTH_LONG).show();return}
        val header=col()
        val vendor=spinner(vendors.map{it.name})
        val type=spinner(listOf("Select expense type"))
        val department=spinner(FinanceGlobalCatalogDefaults.departments)
        val date=dateField(LocalDate.now())
        var types=catalog.allowed(vendors.first()).filter{catalog.config(it.second.code).groupIds.isNotEmpty()}
        type.adapter=adapter(types.map{it.second.name})
        header.addView(vendor);header.addView(type);header.addView(row().apply{addView(department,LinearLayout.LayoutParams(0,-2,1f));addView(date,LinearLayout.LayoutParams(0,-2,1f))})
        val id=UUID.randomUUID().toString()
        val chosenType={types.getOrNull(type.selectedItemPosition)?.second?.code}
        fullItemFlow("Create new order",header,{chosenType()?.let{catalog.physicalItems(it).map{item->item.copy(unit=catalog.unit(item))}}.orEmpty()},{catalog.groups},
            "Review Order","Place Order & Share",{vendors[vendor.selectedItemPosition].name}){lines->
            val v=vendors[vendor.selectedItemPosition];val t=chosenType()?:error("Select expense type")
            val fields=mapOf("vendorId" to v.id,"typeCode" to t,"department" to department.selectedItem.toString(),"date" to date.text.toString(),"lines" to lines)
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
            chosenType()?.let{department.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(catalog.config(it).department).coerceAtLeast(0))}
            if(type.selectedItemPosition!=tPos){tPos=type.selectedItemPosition;(header.tag as? Function0<*>)?.invoke()}
        }
    }
    private inner class InvoiceFields(private val required:Boolean=false){
        val root=col()
        private val amount=edit(if(required)"Invoice amount (₹)" else "Invoice amount (optional)","",18,true)
        private val gst=spinner(listOf("GST bill received?","Yes","No"))
        private val date=dateField(LocalDate.now())
        private val note=edit("Invoice reference (optional)","",240)
        private val verified=CheckBox(host).apply{text="I checked the amount against the vendor invoice"}
        init{
            root.addView(label(if(required)"Supplier invoice" else "Invoice · if received",16f,true))
            root.addView(amount);root.addView(gst);root.addView(date);root.addView(note);root.addView(verified)
        }
        fun value():Map<String,Any>?{
            if(!required&&amount.text.isBlank())return null
            require(gst.selectedItemPosition>0){"Select GST bill status"}
            if(required)require(verified.isChecked){"Confirm the invoice amount was checked"}
            return mapOf("amount" to PmsFinanceLedger.parseMoney(amount.text.toString()),"gst" to (gst.selectedItemPosition==1),
                "date" to date.text.toString(),"note" to note.text.toString().trim(),"verified" to verified.isChecked)
        }
    }
    private fun receiveForm(order:PmsPurchaseOrder){
        val form=col()
        val date=dateField(LocalDate.now())
        form.addView(label("Received date",12f,color=muted));form.addView(date)
        form.addView(label("Check actual quantity; enter 0 for missing items.",13f,color=muted))
        val first=order.status=="PENDING_DELIVERY"
        val entries=order.lines.filter{it.outstanding>0}.map{ line ->
            val card=card();card.addView(label(line.name,15f,true))
            card.addView(label("Outstanding ${PmsQuantity.format(line.outstanding)} ${line.unit} · ${line.department}",13f,color=muted))
            val quantity=edit("Received now",PmsQuantity.format(line.outstanding),18,true)
            card.addView(quantity)
            val unavailable=CheckBox(host).apply{ text="Remaining not available";visibility=if(first)View.GONE else View.VISIBLE }
            if(!first)card.addView(unavailable)
            form.addView(card)
            Triple(line,quantity,unavailable)
        }
        val invoice=InvoiceFields()
        form.addView(invoice.root)
        val id=UUID.randomUUID().toString()
        saveDialog("Receive ${order.number}",form){
            val lines=entries.map{(line,field,unavailable)->
                val actual=PmsQuantity.parse(field.text.toString(),true)
                require(actual<=line.outstanding){"${line.name}: exceeds outstanding"}
                mapOf("itemId" to line.itemId,"received" to actual,"unavailable" to (!first&&unavailable.isChecked))
            }
            val inv=invoice.value()
            val complete=entries.all{(l,q,u)->PmsQuantity.parse(q.text.toString(),true)==l.outstanding||(!first&&u.isChecked)}
            if(complete&&inv!=null)require(inv["verified"]==true){"Confirm the invoice amount was checked"}
            val fields=mapOf("orderId" to order.id,"revision" to order.revision,"date" to date.text.toString(),"lines" to lines,"invoice" to inv)
            val op:suspend ()->Unit={
                val result=PmsPurchaseDecode.map(store.purchase("RECEIVE",id,fields))
                orderFilter=when(result["status"]){"DELIVERED"->"Delivered";"PENDING_INVOICE"->"Pending invoice";"CANCELLED"->"Cancelled";else->"Short delivery"}
                if(isAttachedToWindow&&section=="Purchase")render()
            }
            op
        }
    }
    private fun invoiceForm(order:PmsPurchaseOrder){
        val invoice=InvoiceFields(true);val id=UUID.randomUUID().toString()
        saveDialog("Invoice · ${order.number}",invoice.root){
            val fields=mapOf("orderId" to order.id,"revision" to order.revision,"invoice" to requireNotNull(invoice.value()))
            val op:suspend ()->Unit={store.purchase("INVOICE",id,fields);orderFilter="Delivered";if(isAttachedToWindow)render()}
            op
        }
    }
    private fun directStockForm(bill:PmsBill){
        val form=col().apply{
            addView(label(catalog.expense.findType(bill.typeCode)?.second?.name?:bill.typeCode,19f,true))
            addView(label(bill.vendorName+" · "+money(bill.amount),14f,color=muted))
            addView(label("Confirm what physically arrived. Saving the expense alone does not increase stock.",14f))
        }
        fun choice(title:String,description:String,action:()->Unit){
            form.addView(card().apply{
                addView(label(title,16f,true,teal));addView(label(description,12f,color=muted))
                setOnClickListener{dialog?.dismiss();action()}
            })
        }
        choice("1  Enter Items Now","Record each item and received quantity. Creates one direct stock receipt."){directStockEntry(bill)}
        choice("2  Complete Later","Keep this expense in the Stock Pending list until quantities are confirmed."){
            Toast.makeText(host,"Saved to Stock Pending",Toast.LENGTH_SHORT).show()
        }
        choice("3  Check Received Purchase Order","Review matching delivered orders before recording any stock."){
            val matches=purchaseOrders.orEmpty().filter{it.status=="DELIVERED"&&it.vendorId==bill.vendorId&&it.invoiceAmount==bill.amount}
            val details=col().apply{
                addView(label("Delivered orders in PMS already create a bill and stock receipt. Linking a separate expense is not supported; do not enter the stock again.",14f,true,amber))
                if(purchaseOrders==null)addView(label("Purchase orders are not synced. Refresh Finance.",13f,color=muted))
                else if(matches.isEmpty())addView(label("No matching delivered purchase orders",14f,color=muted))
                matches.forEach{order->addView(button(order.number+" · "+money(order.invoiceAmount?:0),false){dialog?.dismiss();orderDetails(order)})}
            }
            dialog=AlertDialog.Builder(host).setTitle("Received purchase orders").setView(ScrollView(host).apply{addView(details)}).setPositiveButton("Close",null).create().also{it.show()}
        }
        dialog=AlertDialog.Builder(host).setTitle("Stock confirmation").setView(ScrollView(host).apply{addView(form)}).setNegativeButton("Close",null).create().also{it.show()}
    }

    private fun directStockEntry(bill:PmsBill){
        val header=col();val date=dateField(bill.date)
        header.addView(label(bill.vendorName,16f,true))
        header.addView(label("Received date",12f,color=muted));header.addView(date)
        val id=UUID.randomUUID().toString()
        val items=catalog.physicalItems(bill.typeCode,bill.stockGroups).map{it.copy(active=true,unit=catalog.unit(it))}
        fullItemFlow("Enter quantities",header,{items},{catalog.allGroups.map{it.first}},"Review Received Items","Confirm Received Stock",{bill.vendorName+" · "+money(bill.amount)}){lines->
            val fields=mapOf("billId" to bill.id,"date" to date.text.toString(),"lines" to lines)
            val task:suspend ()->Unit={store.purchase("DIRECT_STOCK",id,fields)}
            task
        }
    }

    private fun loadStock(){
        stockJob?.cancel();stockPreview=null;stockCost=null;stockCostError=null;stockError=null;stockLoading=true;countTexts.clear();stockDept="All departments"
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
        val selectors=card()
        selectors.addView(button("‹ Purchasing",false){purchaseMode="Orders";render()})
        selectors.addView(label("Monthly stock",21f,true))
        val dates=row()
        dates.addView(button("‹",false){if(stockMonth>YearMonth.of(2020,1)){stockMonth=stockMonth.minusMonths(1);loadStock()}})
        dates.addView(label(stockMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy",Locale.ENGLISH)),16f,true).apply{gravity=Gravity.CENTER},
            LinearLayout.LayoutParams(0,-2,1f))
        dates.addView(button("›",false){if(stockMonth<YearMonth.now()){stockMonth=stockMonth.plusMonths(1);loadStock()}})
        selectors.addView(dates)
        selectors.addView(button("Refresh",false){loadStock()})
        views.addView(selectors)
        val p=stockPreview
        if(p==null){
            views.addView(card().apply {addView(label(if(stockLoading)"Loading stock…" else stockError ?: "Load monthly stock",14f,color=muted))
                if(!stockLoading)addView(button("Load"){loadStock()})})
            return
        }
        val controls=card()
        stockStatus=label(when {
            p.closed->"Month closed"
            stockRevision!=null&&stockRevision!=p.revision->"Stock changed · Refresh before saving"
            p.openingReady->"Opening ready · Month open"
            !p.initialSet->"Set initial opening stock"
            else->"Close ${p.expected} first"
        },14f,true,if(p.closed||p.openingReady)teal else amber)
        controls.addView(stockStatus)
        if(p.pending>0)controls.addView(label("${p.pending} expenses need stock quantities before closing",13f,true,amber))
        if(writable&&!p.initialSet){
            controls.addView(button("Set opening stock",false){initialForm(p)})
        }
        if(writable&&p.canAmendOpening)controls.addView(button("Edit opening stock",false){amendOpening(p)})
        if(writable&&p.canAmendClosing)controls.addView(button("Correct approved closing",false){amendClosing(p)})
        if(!p.closed&&!p.canCount&&p.openingReady)controls.addView(label("Count on the last calendar day",13f,color=muted))
        if(p.expected.isNotBlank()&&p.expected!=stockMonth.toString()&&!p.closed)
            controls.addView(button("Open ${p.expected}",false){stockMonth=YearMonth.parse(p.expected);loadStock()})
        if(p.closed)controls.addView(button(if(showStockCost)"Physical quantities" else "Stock cost evidence",false){
            showStockCost=!showStockCost
            if(showStockCost)loadStock() else render()
        })
        views.addView(controls)
        if(p.closed&&showStockCost){renderStockCost();return}
        val departments=listOf("All departments")+p.rows.map{it.department}.distinct()
        val filter=spinner(departments).apply{setSelection(departments.indexOf(stockDept).coerceAtLeast(0))}
        views.addView(filter)
        val list=col();views.addView(list)
        fun drawRows(){
            list.removeAllViews()
            val subset=p.rows.filter{stockDept=="All departments"||it.department==stockDept}
            if(subset.isEmpty())list.addView(label("No stock lines",14f,color=muted))
            subset.groupBy{it.department}.forEach{(department,rows)->
                val block=card()
                block.addView(label("$department · ${rows.size}",16f,true,teal))
                rows.forEach{r->
                    val item=col()
                    item.addView(label("${r.name} · ${r.unit}",15f,true))
                    val details=row()
                    val figures=if(p.openingReady)PmsQuantity.format(r.opening) else "—"
                    details.addView(label("Open $figures",12f,color=muted),LinearLayout.LayoutParams(0,-2,1f))
                    details.addView(label("In ${PmsQuantity.format(r.received)}",12f,color=muted),LinearLayout.LayoutParams(0,-2,1f))
                    val used=label("Used ${r.used?.let(PmsQuantity::format) ?: "—"}",12f,color=muted)
                    details.addView(used,LinearLayout.LayoutParams(0,-2,1f))
                    item.addView(details)
                    if(!p.closed&&p.canCount&&writable){
                        val input=edit("Closing quantity",countTexts[r.key].orEmpty(),22,true)
                        input.addTextChangedListener(object:TextWatcher{
                            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
                            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                                countTexts[r.key]=s.toString()
                                val value=runCatching{PmsQuantity.parse(s.toString(),true,6)}.getOrNull()
                                used.text="Used "+(value?.takeIf{it<=r.opening+r.received}?.let{PmsQuantity.format(r.opening+r.received-it)} ?: "—")
                            }
                            override fun afterTextChanged(s:Editable?)=Unit
                        })
                        item.addView(input)
                    }else item.addView(label("Close ${r.closing?.let(PmsQuantity::format) ?: "—"}",14f,true))
                    block.addView(item)
                }
                list.addView(block)
            }
        }
        filter.onItemSelectedListener=listener {
            val new=departments[filter.selectedItemPosition]
            if(stockDept!=new){stockDept=new;drawRows()}
        }
        drawRows()
        if(writable&&p.canCount&&!p.closed)views.addView(card().apply{
            addView(button("Save counts",false){saveStock(p,false)})
            addView(button("Close ${stockMonth.format(DateTimeFormatter.ofPattern("MMM yyyy",Locale.ENGLISH))}") {
                if(p.pending>0){Toast.makeText(host,"Complete stock pending expenses first",Toast.LENGTH_LONG).show()}
                else saveStock(p,true)
            })
        })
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
    private fun saveStock(p:PmsStockPreview,close:Boolean){
        if(writeJob?.isActive==true||!sessionValid()||stockPreview!=p)return
        if(stockRevision!=null&&stockRevision!=p.revision){Toast.makeText(host,"Refresh stock before saving",Toast.LENGTH_LONG).show();return}
        val counts=try{
            p.rows.mapNotNull{r->
                val text=countTexts[r.key].orEmpty()
                if(text.isBlank()){
                    require(!close){"Count ${r.name}, including zero"};null
                }else{
                    val value=PmsQuantity.parse(text,true,6)
                    require(value<=r.opening+r.received){"${r.name}: closing exceeds available"}
                    mapOf("key" to r.key,"quantity" to value)
                }
            }
        }catch(e:Exception){Toast.makeText(host,e.message ?: "Check quantities",Toast.LENGTH_LONG).show();return}
        val fields=mapOf("month" to p.month.toString(),"revision" to p.revision,"draftRevision" to p.draftRevision,"counts" to counts)
        val id=UUID.randomUUID().toString()
        fun send(){
            writeJob=host.lifecycleScope.launch{
                try{verifyWrite();store.purchase(if(close)"CLOSE" else "SAVE_DRAFT",id,fields)
                    if(isAttachedToWindow&&section=="Purchase"&&purchaseMode=="Stock")loadStock()
                }catch(e:Exception){
                    if(e is CancellationException)throw e
                    Toast.makeText(host,e.message?.take(160) ?: "Not confirmed",Toast.LENGTH_LONG).show()
                }
            }
        }
        if(close){val d=AlertDialog.Builder(host).setTitle("Close ${p.month}?")
            .setMessage("Approve the physical counts and carry them into the next month.")
            .setNegativeButton("Cancel",null).setPositiveButton("Close month"){_,_->send()}.create()
            dialog=d;d.show()
        }else send()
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

    private fun renderCatalog() {
        val card=card()
        val mode=spinner(listOf("Expense categories & types","Purchase items","Item groups"))
        val query=edit("Search catalog", "",80)
        val catalogGroups=catalog.allGroups
        val groups=spinner(catalogGroups.map{it.first.name+(if(it.second)"" else " · Archived")})
        val results=col()
        card.addView(label("Global catalog",19f,true))
        card.addView(label("Shared expense and item master for all properties.",13f,color=muted))
        if(catalogDefaultsError!=null)card.addView(label(catalogDefaultsError.orEmpty(),12f,color=amber))
        if(!catalogDefaultsReady||catalogDefaultsError!=null)card.addView(button("Refresh shared defaults",false){loadCatalogDefaults()})
        card.addView(button("Accounting Standards & Tax Rules",false){accountingRuleHistory()})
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

    private fun saveDialog(title:String,form:LinearLayout,prepare:()->(suspend ()->Unit)) {
        if(!writable || !sessionValid() || snapshot==null) return
        val scroll=ScrollView(host).apply { addView(form,FrameLayout.LayoutParams(-1,-2)); isFillViewport=true }
        val d=AlertDialog.Builder(host).setTitle(title).setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create()
        dialog=d
        var operation:(suspend ()->Unit)?=null
        d.setOnShowListener {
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
                writeJob=host.lifecycleScope.launch {
                    try { verifyWrite(); task(); d.dismiss() }
                    catch(e:Exception) {
                        if(e is CancellationException)throw e
                        if(d.isShowing) {
                            Toast.makeText(host,(e.message ?: "Not confirmed. Retry or refresh.").take(160),Toast.LENGTH_LONG).show()
                            save.isEnabled=true; d.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=true; d.setCancelable(true)
                        }
                    }
                }
            }
        }
        d.show()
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
