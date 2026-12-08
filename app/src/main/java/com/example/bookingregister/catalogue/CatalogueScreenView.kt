package com.example.bookingregister.catalogue

import android.content.Context
import android.text.InputFilter
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.EditText
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

/** Native child destination, not a second Activity or financial workspace. */
internal class CatalogueScreenView(private val host: AppCompatActivity,
    private val vm: CatalogueScreenViewModel = ViewModelProvider(host)[CatalogueScreenViewModel::class.java]
) : LinearLayout(host) {
    private val message = TextView(host)
    private val search = EditText(host)
    private val scope = Spinner(host)
    private val tab = Spinner(host)
    private val filter = Spinner(host)
    private val previous = Button(host)
    private val next = Button(host)
    private val retry = Button(host)
    private val custom = Button(host)
    private val more = Button(host)
    private val manager = LinearLayoutManager(host)
    private var detailDialog: androidx.appcompat.app.AlertDialog? = null
    private var restoredOtherEditors = false
    private val adapter = CatalogueRows { row -> openDetail(row) }

    internal fun openDetail(row: CatalogueScreenRow) {
        val state = vm.state.value as? CatalogueScreenState.Ready
        if (state != null && row in state.page.rows) {
            val detail = vm.detail(row)
            if (detail != null) showDetail(detail,null)
            else com.google.android.material.dialog.MaterialAlertDialogBuilder(host)
                .setTitle(row.name).setMessage(row.id + "\n" + row.parent + "\n" + row.status + "\nAll demo properties: read only")
                .setPositiveButton(android.R.string.ok,null).show()
        }
    }
    private fun showDetail(detail: CatalogueDetail, draft: CatalogueDetailDraft?) {
        if (detailDialog?.isShowing == true) return
        detailDialog = CatalogueDetailDialog.show(host,detail,draft,
            onPaused = { saved ->
                if (vm.filters.scope == detail.scope) vm.detailDraft = saved
            },
            onClosed = {
                vm.detailDraft = null
                detailDialog = null
            }) { change,reason -> vm.save(host,detail,change,reason) }
    }

    private fun restoreDetail(page: CatalogueScreenPage) {
        val draft = vm.detailDraft ?: return
        if (detailDialog?.isShowing == true) return
        val row = page.rows.firstOrNull { it.id == draft.detail.change.id }
        val current = row?.let(vm::detail)
        if (current == draft.detail) showDetail(current,draft)
        else vm.detailDraft = null
    }
    private val list = RecyclerView(host)
    private var binding = false
    private var rendered: CatalogueFilters? = null
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun caption(value: String) = TextView(host).apply { text = value; textSize = 14f }
    private fun spinner(widget: Spinner, values: List<String>, label: String, change: (Int) -> Unit) {
        widget.contentDescription = label
        widget.minimumHeight = dp(48)
        widget.adapter = ArrayAdapter(host, android.R.layout.simple_spinner_dropdown_item, values)
        widget.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!binding && position == widget.selectedItemPosition && position in values.indices) change(position)
            }
        }
    }
    init {
        orientation = VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(TextView(host).apply { text = "Master Catalogue"; textSize = 20f })
        addView(caption("DEMO — synthetic reference data only. Changes reset when the app process ends."))
        spinner(scope,listOf("Demo property A","Demo property B","All demo properties"),"Demo property scope") { index ->
            val value = DemoCatalogueScope.values()[index]
            if (value != vm.filters.scope) vm.load(host, vm.filters.switchScope(value))
        }
        addView(scope)
        spinner(tab,listOf("Expense Types","Items"),"Catalogue tab") { index ->
            val value = CatalogueTab.values()[index]
            if (value != vm.filters.tab) vm.load(host, vm.filters.switchTab(value))
        }
        addView(tab)
        search.hint = "Search name, code or alias"
        search.isSingleLine = true
        search.filters = arrayOf(InputFilter.LengthFilter(100))
        search.minimumHeight = dp(48)
        search.setText(vm.filters.query)
        search.doAfterTextChanged {
            val value = it?.toString().orEmpty()
            if (!binding && value != vm.filters.query)
                vm.load(host, vm.filters.copy(query = value, offset = 0), debounce = true)
        }
        addView(search)
        spinner(filter,listOf("All records","Visible","Hidden","Archived","Review required","Stockable"),"Catalogue filter") { index ->
            val old = vm.filters
            val changed = old.copy(
                visibility = when(index) {
                    1 -> CatalogueVisibility.VISIBLE
                    2 -> CatalogueVisibility.HIDDEN
                    3 -> CatalogueVisibility.ARCHIVED
                    else -> CatalogueVisibility.ANY
                }, reviewOnly = index == 4, stockableOnly = index == 5, offset = 0)
            if (changed != old.copy(offset = 0)) vm.load(host, changed)
        }
        addView(filter)
        custom.text = "Custom groups and items"
        custom.isEnabled = false
        custom.setOnClickListener { CatalogueCustomDialog.show(host,vm) }
        more.text = "More filters"
        more.isEnabled = false
        more.setOnClickListener { CatalogueParentDialog.show(host,vm) }
        val tools = LinearLayout(host).apply { orientation = HORIZONTAL }
        tools.addView(more,LayoutParams(0,-2,1f))
        tools.addView(custom,LayoutParams(0,-2,1f))
        addView(tools)
        message.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        listOf(custom,more,previous,next,retry).forEach { it.minimumHeight = dp(48) }
        addView(message)
        retry.text = "Retry"
        retry.visibility = GONE
        retry.setOnClickListener { vm.retry(host) }
        addView(retry)
        list.layoutManager = manager
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val state = vm.state.value
                if (state is CatalogueScreenState.Ready && rendered == state.page.filters) {
                    val pos = manager.findFirstVisibleItemPosition()
                    val child = manager.findViewByPosition(pos)
                    val row = adapter.currentList.getOrNull(pos)
                    if (pos >= 0 && child != null && row != null) {
                        vm.scrollPosition = pos
                        vm.scrollOffset = manager.getDecoratedTop(child) - recyclerView.paddingTop
                        vm.scrollRowId = row.id
                    }
                }
            }
        })
        addView(list, LayoutParams(-1, 0, 1f))
        val pager = LinearLayout(host).apply { orientation = HORIZONTAL }
        previous.text = "Previous"
        next.text = "Next"
        previous.setOnClickListener {
            vm.load(host,vm.filters.copy(offset = (vm.filters.offset - 50).coerceAtLeast(0)))
        }
        next.setOnClickListener {
            (vm.state.value as? CatalogueScreenState.Ready)?.page?.nextOffset?.let {
                vm.load(host,vm.filters.copy(offset = it))
            }
        }
        pager.addView(previous, LayoutParams(0,-2,1f))
        pager.addView(next, LayoutParams(0,-2,1f))
        addView(pager)
        syncControls(vm.filters)
        host.lifecycleScope.launch {
            host.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { render(it) }
            }
        }
    }

    fun open() = vm.open(host)

    private fun syncControls(f: CatalogueFilters) {
        binding = true
        if (scope.selectedItemPosition != f.scope.ordinal) scope.setSelection(f.scope.ordinal)
        if (tab.selectedItemPosition != f.tab.ordinal) tab.setSelection(f.tab.ordinal)
        if (search.text.toString() != f.query) search.setText(f.query)
        val index = when {
            f.reviewOnly -> 4
            f.stockableOnly -> 5
            else -> f.visibility.ordinal
        }
        if (filter.selectedItemPosition != index) filter.setSelection(index)
        binding = false
    }

    private fun render(state: CatalogueScreenState) {
        syncControls(vm.filters)
        previous.isEnabled = false
        next.isEnabled = false
        retry.visibility = GONE
        custom.isEnabled = false
        more.isEnabled = false
        when (state) {
            CatalogueScreenState.Idle -> message.text = "Open catalogue to load"
            is CatalogueScreenState.Loading -> {
                rendered = null
                adapter.submitList(emptyList())
                message.text = "Loading demo catalogue..."
            }
            is CatalogueScreenState.Error -> {
                rendered = null
                adapter.submitList(emptyList())
                message.text = "Demo catalogue could not load."
                retry.visibility = VISIBLE
            }
            is CatalogueScreenState.Ready -> {
                val p = state.page
                custom.isEnabled = p.editingAllowed
                more.isEnabled = true
                val savedId = vm.scrollRowId
                val found = p.rows.indexOfFirst { it.id == savedId }
                val scroll = if (found >= 0) found else vm.scrollPosition
                val offset = if (found >= 0) vm.scrollOffset else 0
                val current = p.filters
                rendered = null
                adapter.submitList(p.rows) {
                    if (vm.state.value == state) {
                        if (p.rows.isNotEmpty()) manager.scrollToPositionWithOffset(scroll.coerceIn(0,p.rows.lastIndex),offset)
                        rendered = current
                    }
                }
                message.text = if (p.rows.isEmpty()) "No matching records" else
                    "Showing " + (p.filters.offset + 1) + "–" + (p.filters.offset + p.rows.size) +
                        " of " + p.totalMatches + if (p.ambiguous) " · Choose manually: multiple meanings" else ""
                p.filters.parentId?.let { id ->
                    message.append(" · " + (vm.parentOptions().firstOrNull { it.id == id }?.name ?: id))
                }
                p.filters.costClass?.let { message.append(" · " + it.name.replace('_',' ')) }
                if (!p.editingAllowed) message.append(" · All demo properties: read only")
                previous.isEnabled = p.filters.offset > 0
                next.isEnabled = p.nextOffset != null
                if (!restoredOtherEditors) {
                    restoredOtherEditors = true
                    if (vm.detailDraft == null) {
                        if (vm.parentDraft != null) CatalogueParentDialog.restore(host,vm)
                        else if (vm.customDraft != null) CatalogueCustomDialog.restore(host,vm)
                    }
                }
                restoreDetail(p)
            }
        }
    }
}
private class CatalogueRows(private val onSelect: (CatalogueScreenRow) -> Unit) : ListAdapter<CatalogueScreenRow,CatalogueRows.Holder>(object : DiffUtil.ItemCallback<CatalogueScreenRow>() {
    override fun areItemsTheSame(old: CatalogueScreenRow,new: CatalogueScreenRow) = old.id == new.id
    override fun areContentsTheSame(old: CatalogueScreenRow,new: CatalogueScreenRow) = old == new
}) {
    class Holder(val label: TextView) : RecyclerView.ViewHolder(label)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(TextView(parent.context).apply {
        val density = resources.displayMetrics.density
        setPadding((12*density).toInt(),(10*density).toInt(),(12*density).toInt(),(10*density).toInt())
        minHeight = (56*density).toInt()
        textSize = 15f
        layoutParams = RecyclerView.LayoutParams(-1,-2)
    })
    override fun onBindViewHolder(holder: Holder,position: Int) {
        val row = getItem(position)
        holder.label.isClickable = true
        holder.label.isFocusable = true
        holder.label.setOnClickListener { onSelect(row) }
        holder.label.text = listOf(row.name + " · " + row.id,
            row.parent + " · " + row.status,
            listOfNotNull(row.costClass?.name?.replace('_',' '),
                if (row.stockable) "Stockable" else null,if (row.review) "Review required" else null).joinToString(" · "))
            .filter { it.isNotBlank() }.joinToString("\n")
    }
}
