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

/** Organization-wide demo management; no real permissions or operational storage. */
internal object CatalogueCustomDialog {
    fun show(host: AppCompatActivity, overview: DemoCustomOverview,
             save: (Long,CatalogueChange,String) -> String?) = showPage(host,overview,0,save)

    private fun showPage(host: AppCompatActivity, overview: DemoCustomOverview, offset: Int,
                         save: (Long,CatalogueChange,String) -> String?) {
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
                    0 -> edit(host,overview,null,false,save)
                    1 -> edit(host,overview,null,true,save)
                    else -> edit(host,overview,page.rows[index-2],false,save)
                }
            }.setNegativeButton(android.R.string.cancel,null)
        if (page.offset > 0) builder.setNeutralButton("Previous") { _,_ ->
            showPage(host,overview,page.offset - DemoCustomOverview.PAGE_SIZE,save)
        }
        page.nextOffset?.let { next -> builder.setPositiveButton("Next") { _,_ -> showPage(host,overview,next,save) } }
        builder.show()
    }

    private fun edit(host: AppCompatActivity, overview: DemoCustomOverview, existing: DemoCustomRecord?,
                     item: Boolean, save: (Long,CatalogueChange,String) -> String?) {
        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p,p,p,p)
        }
        fun label(value: String) { body.addView(TextView(host).apply { text = value }) }
        fun field(hintText: String, max: Int) = EditText(host).apply {
            hint = hintText
            filters = arrayOf(android.text.InputFilter.LengthFilter(max))
            body.addView(this)
        }
        fun choice(title: String, values: List<String>) = Spinner(host).apply {
            label(title)
            contentDescription = title
            minimumHeight = (48 * resources.displayMetrics.density).toInt()
            adapter = ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,values)
            body.addView(this)
        }
        label("DEMO only · shared by both demo properties · no live hotel changes.")
        val newId = "custom_" + UUID.randomUUID().toString()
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
        val dialog = MaterialAlertDialogBuilder(host).setTitle(title)
            .setView(ScrollView(host).apply { addView(body) })
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Save demo",null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val problem = save(existing?.revision ?: 0,build(),reason.text.toString().trim())
                if (problem == null) dialog.dismiss() else error.text = problem
            }
        }
        dialog.show()
    }
}
