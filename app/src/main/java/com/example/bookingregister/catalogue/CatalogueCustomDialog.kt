package com.example.bookingregister.catalogue

import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.UUID

/** Raw inputs, captured organization record revision and original demo scope. */
internal data class CatalogueCustomDraft(
    val scope: DemoCatalogueScope,
    val existing: DemoCustomRecord?,
    val item: Boolean,
    val newId: String,
    val activeGroups: List<Pair<String,String>>,
    val fields: Map<String,String>,
    val selections: Map<String,Int>,
    val scrollY: Int
)

/** Organization-wide demo management; no real permissions or operational storage. */
internal object CatalogueCustomDialog {
    fun show(host: AppCompatActivity, vm: CatalogueScreenViewModel) {
        vm.customOverview()?.let { showPage(host,vm,it,0) }
    }

    fun restore(host: AppCompatActivity, vm: CatalogueScreenViewModel) {
        val draft = vm.customDraft ?: return
        val overview = vm.customOverview()
        val matches = overview != null && overview.scope == draft.scope &&
            overview.activeGroups == draft.activeGroups &&
            (draft.existing?.let { it in overview.records }
                ?: overview.records.none { it.change.id == draft.newId })
        if (matches && overview != null)
            edit(host,vm,overview,draft.existing,draft.item,draft)
        else vm.customDraft = null
    }

    private fun showPage(host: AppCompatActivity, vm: CatalogueScreenViewModel, overview: DemoCustomOverview, offset: Int) {
        val page = overview.page(offset)
        val entries = listOf("Create custom group","Create custom item") + page.rows.map {
            when (val c = it.change) {
                is CatalogueChange.CustomGroup -> "Group: " + c.value.name + if (c.value.active) " · active" else " · archived"
                is CatalogueChange.CustomItem -> "Item: " + c.value.item.name + if (c.value.item.active) " · active" else " · archived"
                else -> error("Invalid custom record")
            }
        }
        val builder = MaterialAlertDialogBuilder(host).setTitle("DEMO organization catalogue · " +
            if (page.rows.isEmpty()) "No custom records" else "${page.offset + 1}–${page.offset + page.rows.size} of ${overview.records.size}")
            .setItems(entries.toTypedArray()) { _, index ->
                when (index) {
                    0 -> edit(host,vm,overview,null,false)
                    1 -> edit(host,vm,overview,null,true)
                    else -> edit(host,vm,overview,page.rows[index-2],false)
                }
            }.setNegativeButton(android.R.string.cancel,null)
        if (page.offset > 0) builder.setNeutralButton("Previous") { _,_ ->
            showPage(host,vm,overview,page.offset - DemoCustomOverview.PAGE_SIZE)
        }
        page.nextOffset?.let { next -> builder.setPositiveButton("Next") { _,_ -> showPage(host,vm,overview,next) } }
        builder.show()
    }

    internal fun edit(host: AppCompatActivity, vm: CatalogueScreenViewModel, overview: DemoCustomOverview,
                      existing: DemoCustomRecord?, item: Boolean, draft: CatalogueCustomDraft? = null) {
        require(draft == null || (draft.scope == overview.scope && draft.existing == existing && draft.item == item))
        val capturedFilters = vm.filters
        val fields = linkedMapOf<String,EditText>()
        val selections = linkedMapOf<String,Spinner>()
        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p,p,p,p)
        }
        fun label(value: String) { body.addView(TextView(host).apply { text = value }) }
        fun field(hintText: String, max: Int) = EditText(host).apply {
            hint = hintText
            this.filters = arrayOf(android.text.InputFilter.LengthFilter(max))
            setText(draft?.fields?.get(hintText).orEmpty())
            fields[hintText] = this
            body.addView(this)
        }
        fun choice(title: String, values: List<String>) = Spinner(host).apply {
            label(title)
            contentDescription = title
            minimumHeight = (48 * resources.displayMetrics.density).toInt()
            adapter = ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,values)
            val index = draft?.selections?.get(title) ?: 0
            if (index in values.indices) setSelection(index)
            selections[title] = this
            body.addView(this)
        }
        label("DEMO only · shared by both demo properties · no live hotel changes.")
        val newId = draft?.newId ?: ("custom_" + UUID.randomUUID().toString())
        val build: () -> CatalogueChange
        val title: String
        val old = existing?.change
        when {
            old is CatalogueChange.CustomGroup -> {
                title = old.value.name
                label(old.id + " · revision " + existing.revision)
                label(if (old.value.active) "Archive this group. Its items will be hidden; history remains." else "Reactivate this group.")
                build = { old.copy(value = old.value.copy(active = !old.value.active)) }
            }
            old is CatalogueChange.CustomItem -> {
                title = old.value.item.name
                label(old.id + " · revision " + existing.revision)
                label("Stock unit: " + old.value.item.unit)
                label(if (old.value.item.active) "Archive this item; history remains." else "Reactivate this item.")
                build = { old.copy(value = old.value.copy(item = old.value.item.copy(active = !old.value.item.active))) }
            }
            item -> {
                title = "Create custom item"
                val name = field("Item name",100)
                val groups = overview.activeGroups
                val group = choice("Item group",groups.map { it.second })
                val units = FinancePurchaseUnitPolicy.units
                val stock = choice("Stock unit (immutable)",units)
                val purchase = choice("Default purchase unit",units)
                val aliases = field("Aliases, separated by commas",2000)
                build = {
                    val value = HotelPurchaseItem(newId,groups[group.selectedItemPosition].first,
                        name.text.toString().trim(),units[stock.selectedItemPosition],synonyms =
                            aliases.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() })
                    CatalogueChange.CustomItem(CustomCatalogueItem(value,units[purchase.selectedItemPosition]))
                }
            }
            else -> {
                title = "Create custom group"
                val name = field("Group name",100)
                build = { CatalogueChange.CustomGroup(CustomCatalogueGroup(newId,name.text.toString().trim())) }
            }
        }
        val reason = field("Reason for change",300)
        val error = TextView(host)
        body.addView(error)
        val scroll = ScrollView(host).apply { addView(body) }
        val dialog = MaterialAlertDialogBuilder(host).setTitle(title)
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Save demo",null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val auditReason = reason.text.toString().trim()
                if (auditReason.isBlank()) {
                    reason.error = "Enter a reason for the change"
                    return@setOnClickListener
                }
                val problem = vm.saveCustom(host,overview.scope,existing?.revision ?: 0,build(),auditReason)
                if (problem == null) { vm.customDraft = null; dialog.dismiss() } else error.text = problem
            }
        }
        dialog.show()
        retainCatalogueDialog(host,dialog,{
            if (vm.filters == capturedFilters) vm.customDraft = CatalogueCustomDraft(
                overview.scope,existing,item,newId,overview.activeGroups,
                fields.mapValues { it.value.text.toString() },
                selections.mapValues { it.value.selectedItemPosition },scroll.scrollY)
        },{ vm.customDraft = null })
        if (draft != null) scroll.post { scroll.scrollTo(0,draft.scrollY) }
    }
}
