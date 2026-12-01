package com.example.bookingregister.finance.pms

import android.app.DatePickerDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextWatcher
import android.text.Editable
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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.finance.dev.FinanceGlobalCatalogDefaults
import com.example.bookingregister.finance.dev.FinanceOrderItemSearch
import com.example.bookingregister.finance.dev.HotelPurchaseCatalog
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
    private val verifyWrite: suspend () -> Unit,
    private val sessionValid: () -> Boolean,
    private val retry: () -> Unit
) : LinearLayout(host) {
    private val teal = Color.parseColor("#278C83")
    private val ink = Color.parseColor("#202B39")
    private val muted = Color.parseColor("#596574")
    private val amber = Color.parseColor("#C58443")
    private val red = Color.parseColor("#D36459")
    private val catalog by lazy { PmsFinanceCatalog(host.applicationContext) }
    private val views = col()
    private val nav = row()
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
    private var customFrom = month.atDay(1)
    private var customTo = LocalDate.now()
    private val format = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    init {
        orientation = VERTICAL
        addView(nav, LinearLayout.LayoutParams(-1, -2))
        addView(views, LinearLayout.LayoutParams(-1, -2))
        renderNav()
        render()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        listeners = store.observe { data, error ->
            if (!isAttachedToWindow) return@observe
            snapshot = data.takeIf { sessionValid() }
            syncError = error || !sessionValid()
            if (syncError) dialog?.dismiss()
            if (section != "Catalog") render()
        }
    }
    override fun onDetachedFromWindow() {
        listeners.forEach { it.remove() }
        listeners = emptyList()
        writeJob?.cancel()
        dialog?.dismiss()
        dialog = null
        snapshot = null
        super.onDetachedFromWindow()
    }

    private fun renderNav() {
        nav.removeAllViews()
        for (name in listOf("Expenses", "Vendors", "Catalog")) {
            nav.addView(button(name, section == name) {
                section = name
                statementVendor = null
                onSection(name)
                renderNav()
                render()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
        }
    }
    private fun render() {
        views.removeAllViews()
        if (!sessionValid()) {
            views.addView(card().apply { addView(label("Finance access expired", 16f)); addView(button("Reconnect") { retry() }) })
            return
        }
        if (section == "Catalog") { renderCatalog(); return }
        val data = snapshot
        if (data == null) {
            views.addView(card().apply {
                addView(label(if (syncError) "Finance sync unavailable" else "Syncing Finance…", 15f))
                if (syncError) addView(button("Retry") { retry() })
            })
            return
        }
        if (section == "Vendors") renderVendors(data) else renderExpenses(data)
    }

    private fun range(): Pair<LocalDate, LocalDate> = when (periodMode) {
        "FY" -> {
            val year = if (month.monthValue >= 4) month.year else month.year - 1
            LocalDate.of(year,4,1) to LocalDate.of(year+1,3,31)
        }
        "Custom" -> customFrom to customTo
        else -> month.atDay(1) to month.atEndOfMonth()
    }
    private fun renderExpenses(data: PmsLedgerSnapshot) {
        val controls = card()
        val modes = row()
        listOf("Month", "FY", "Custom").forEach { mode ->
            modes.addView(button(mode, periodMode == mode) {
                periodMode = mode
                if (mode == "Custom") chooseRange(customFrom, customTo) { from, to ->
                    customFrom = from; customTo = to; render()
                }
                render()
            }, LinearLayout.LayoutParams(0,-2,1f))
        }
        controls.addView(modes)
        val (from,to) = range()
        val dateRow = row()
        dateRow.addView(button("‹", false) {
            if (periodMode != "Custom") { month = month.minusMonths(if (periodMode == "FY") 12 else 1); render() }
        })
        dateRow.addView(label(when (periodMode) {
            "FY" -> "FY ${from.year}–${to.year.toString().takeLast(2)}"
            "Custom" -> "${from.format(format)} – ${to.format(format)}"
            else -> month.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH))
        }, 16f, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0,-2,1f))
        dateRow.addView(button("›", false) {
            if (periodMode != "Custom") { month = month.plusMonths(if (periodMode == "FY") 12 else 1).coerceAtMost(YearMonth.now()); render() }
        })
        controls.addView(dateRow)
        val selected = data.bills.filter { it.date in from..to }
        val summary = row()
        listOf("Total bills" to selected.sumOf { it.amount }, "Settled" to selected.sumOf { it.paid },
            "Dues" to selected.sumOf { it.due }).forEachIndexed { i, entry ->
            summary.addView(col().apply {
                addView(label(entry.first, 12f, color = muted))
                addView(label(money(entry.second), 17f, true, if(i==2) red else if(i==1) teal else ink))
            }, LinearLayout.LayoutParams(0,-2,1f))
        }
        controls.addView(summary)
        val pending = data.bills.count { it.stockPending }
        if (pending > 0) controls.addView(label("Stock pending · $pending", 14f, true, amber))
        if (writable) controls.addView(button("+ Add expense") { expenseForm(data) })
        views.addView(controls)
        if (selected.isEmpty()) views.addView(card().apply { addView(label("No expenses in this period",14f,color=muted)) })
        for (bill in selected.sortedWith(compareByDescending<PmsBill> { it.date }.thenBy { it.id })) {
            views.addView(card().apply {
                val title = catalog.expense.findType(bill.typeCode)?.second?.name ?: bill.typeCode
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
                if (bill.stockPending) addView(label("Stock pending",13f,true,amber))
                if (bill.notes.isNotBlank()) addView(label(bill.notes,13f,color=muted))
                if (writable && bill.due > 0L) addView(button("Record payment",false) { paymentForm(bill) })
            })
        }
    }

    private fun renderVendors(data: PmsLedgerSnapshot) {
        val selected = data.vendors.firstOrNull { it.id == statementVendor }
        if (selected != null) {
            renderStatement(data, selected)
            return
        }
        views.addView(card().apply {
            addView(label("Vendors",19f,true))
            if (writable) addView(button("+ Add vendor") { vendorForm(null) })
            addView(label("${data.vendors.count { !it.archived }} active · ${data.vendors.count { it.archived }} archived",12f,color=muted))
        })
        for (vendor in data.vendors.sortedWith(compareBy<PmsVendor> { it.archived }.thenBy { it.name.lowercase() })) {
            val due = data.bills.filter { it.vendorId == vendor.id }.sumOf { it.due }
            views.addView(card().apply {
                addView(label(vendor.name,18f,true))
                if (vendor.phone.isNotBlank()) addView(label(vendor.phone,13f,color=muted))
                addView(label(if(vendor.archived) "Archived" else if(vendor.typeCodes.isEmpty()) "Assign expense types" else "${vendor.typeCodes.size} expense types",13f,color=muted))
                addView(label("Due ${money(due)}",16f,true,if(due>0L) red else teal))
                val actions = row()
                actions.addView(button("Statement",false) {
                    statementVendor=vendor.id; statementFrom=null; statementTo=null; render()
                },LinearLayout.LayoutParams(0,-2,1f))
                if (writable) actions.addView(button("Edit",false) { vendorForm(vendor) }, LinearLayout.LayoutParams(0,-2,1f))
                addView(actions)
            })
        }
    }

    private fun renderStatement(data: PmsLedgerSnapshot,vendor:PmsVendor) {
        val entries = PmsFinanceLedger.statement(data,vendor.id)
        val from = statementFrom
        val to = statementTo
        val selected = entries.filter { (from == null || it.date >= from) &&
            (to == null || it.date <= to) }
        views.addView(card().apply {
            addView(button("‹ Vendors",false) { statementVendor=null; render() })
            addView(label(vendor.name,21f,true))
            addView(label("Outstanding ${money(entries.lastOrNull()?.balance ?: 0L)}",20f,true,red))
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
        val opening=statementFrom?.let { start -> entries.lastOrNull { it.date < start }?.balance } ?: 0L
        if (statementFrom!=null) views.addView(card().apply { addView(label("Opening balance · ${money(opening)}",14f,true)) })
        for (entry in selected) {
            val bill = data.bills.firstOrNull { it.id==entry.id && entry.amount>0 }
            val desc = bill?.let { catalog.expense.findType(it.typeCode)?.second?.name } ?: entry.title
            views.addView(card().apply {
                val r=row()
                r.addView(label((if(entry.amount>0) "Bill · " else "") + desc,15f,true),LinearLayout.LayoutParams(0,-2,1f))
                r.addView(label(money(entry.amount),16f,true,if(entry.amount<0) teal else ink))
                addView(r)
                addView(label("${entry.date.format(format)} · Balance ${money(entry.balance)}",13f,color=muted))
                if (writable && bill!=null && bill.due>0) addView(button("Record payment",false) { paymentForm(bill) })
            })
        }
        if(selected.isEmpty()) views.addView(card().apply { addView(label("No activity",14f,color=muted)) })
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
            val all=catalog.types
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
            types=if(cat==null) emptyList() else catalog.allowed(currentVendor()).filter { it.first.code==cat.code }
            type.adapter=adapter(listOf("Select expense type")+types.map { it.second.name })
            type.setSelection(0)
            updateType()
        }
        vendor.onItemSelectedListener=listener {
            categories=if(vendor.selectedItemPosition==0) emptyList() else catalog.allowed(currentVendor()).map { it.first }.distinctBy { it.code }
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
            require(a<=bill.due && d in bill.date..LocalDate.now()) { "Check amount and payment date" }
            val m=PmsFinanceLedger.methods[method.selectedItemPosition]
            val r=ref.text.toString().trim()
            val operation: suspend () -> Unit = { store.payBill(id,bill.id,a,d,m,r) }
            operation
        }
    }

    private fun renderCatalog() {
        val card=card()
        val mode=spinner(listOf("Expense categories & types","Purchase items"))
        val query=edit("Search catalog", "",80)
        val groups=spinner(HotelPurchaseCatalog.categories.map { it.name })
        val results=col()
        card.addView(label("Global catalog",19f,true))
        card.addView(mode); card.addView(groups); card.addView(query); card.addView(results)
        views.addView(card)
        fun update() {
            results.removeAllViews()
            val text=query.text.toString()
            groups.visibility=if(mode.selectedItemPosition==1) View.VISIBLE else View.GONE
            if(mode.selectedItemPosition==1) {
                val group=HotelPurchaseCatalog.categories[groups.selectedItemPosition].id
                catalog.itemSearch(text,group).forEach { item ->
                    results.addView(label("${FinanceOrderItemSearch.displayName(item)} · ${catalog.unit(item)}",14f))
                }
            } else {
                val rows=if(text.trim().length>=3) catalog.search.search(text,40).suggestions.map { it.category to it.type }
                else catalog.expense.allTypes.filter { text.isBlank() || it.second.name.contains(text,true) }
                rows.groupBy { it.first }.forEach { (category, types) ->
                    results.addView(label("${category.code} · ${category.name}",15f,true,teal))
                    types.forEach { (_,type) ->
                        results.addView(label(type.name + if(catalog.config(type.code).stockable) " · Stock required" else "",14f))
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
                            Toast.makeText(host,"Not confirmed. Retry or refresh.",Toast.LENGTH_LONG).show()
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
        backgroundTintList=ColorStateList.valueOf(if(selected)teal else Color.parseColor("#E8F5F2"))
        setTextColor(if(selected)Color.WHITE else teal)
        setOnClickListener { action() }
    }
    private fun money(paise:Long)=PmsFinanceLedger.money(paise)
    private fun dp(value:Int)=(value*resources.displayMetrics.density+.5f).toInt()
}
