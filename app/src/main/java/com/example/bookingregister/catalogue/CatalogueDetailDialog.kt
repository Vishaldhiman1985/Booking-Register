package com.example.bookingregister.catalogue

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Process-local values only: no Activity, View, callback or repository in retained draft. */
internal data class CatalogueDetailDraft(
    val detail: CatalogueDetail,
    val change: CatalogueChange,
    val reason: String,
    val scrollY: Int
)

/** Modal native reference editor; all writes go through the scoped preview policy. */
internal object CatalogueDetailDialog {
    fun show(host: AppCompatActivity, detail: CatalogueDetail,
             draft: CatalogueDetailDraft? = null,
             onPaused: (CatalogueDetailDraft) -> Unit = {},
             onClosed: () -> Unit = {},
             save: (CatalogueChange,String) -> String?): androidx.appcompat.app.AlertDialog {
        require(draft == null || draft.detail == detail)
        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p,p,p,p)
        }
        fun label(text: String) = body.addView(TextView(host).apply { this.text = text })
        fun <T> choice(title: String, options: List<T>, current: T): Spinner {
            label(title)
            return Spinner(host).apply {
                contentDescription = title
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                adapter = ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,
                    options.map { it.toString().replace('_',' ') })
                setSelection(options.indexOf(current).coerceAtLeast(0))
                body.addView(this)
            }
        }
        label("DEMO · " + detail.scope.name + " · revision " + detail.revision)
        label(detail.change.id + " · " + detail.parent)
        if (detail.aliases.isNotEmpty()) label("Aliases: " + detail.aliases.joinToString(", "))
        if (detail.review) label("Review required — no automatic classification or financial posting.")
        val original = draft?.change ?: detail.change
        if (original is CatalogueChange.Item && detail.review) {
            label("Stock unit: " + detail.stockUnit)
            label("Purchase unit: " + original.preference.purchaseUnit)
            label("Legacy unit conflict — editing blocked pending reviewed classification.")
            return MaterialAlertDialogBuilder(host).setTitle(detail.name).setView(ScrollView(host).apply { addView(body) })
                .setPositiveButton(android.R.string.ok,null).show()
        }
        val activations = Activation.values().toList()
        val build: () -> CatalogueChange = when (original) {
            is CatalogueChange.Type -> {
                val p = original.preference
                val activation = choice("Property activation",activations,p.activation)
                val classes = CostClass.values().toList()
                val classification = choice("Cost classification",classes,p.costClass)
                val departments = FinanceGlobalCatalogDefaults.departments
                val department = choice("Expense department",departments,p.department)
                val stock = CheckBox(host).apply { text = "Stockable"; isChecked = p.stockable }
                body.addView(stock)
                label("Linked item groups")
                val links = detail.groups.map { (id,name) ->
                    id to CheckBox(host).apply { text = name; isChecked = id in p.groupIds; body.addView(this) }
                }
                val create: () -> CatalogueChange = {
                    original.copy(preference = p.copy(activation = activations[activation.selectedItemPosition],
                        costClass = classes[classification.selectedItemPosition],
                        department = departments[department.selectedItemPosition],stockable = stock.isChecked,
                        groupIds = links.filter { it.second.isChecked }.map { it.first }.toSet()))
                }
                create
            }
            is CatalogueChange.Item -> {
                val p = original.preference
                val unit = requireNotNull(detail.stockUnit)
                label("Stock unit (immutable): " + unit)
                val activation = choice("Property activation",activations,p.activation)
                val units = FinancePurchaseUnitPolicy.options(unit,p.purchaseUnit)
                val purchase = choice("Purchase unit",units,p.purchaseUnit)
                val owners = HotelStockDepartmentPolicy.order
                val owner = choice("Stock owner",owners,p.stockOwner)
                val create: () -> CatalogueChange = {
                    original.copy(preference = p.copy(activation = activations[activation.selectedItemPosition],
                        purchaseUnit = units[purchase.selectedItemPosition],stockOwner = owners[owner.selectedItemPosition]))
                }
                create
            }
            else -> error("Unsupported detail")
        }
        label("Draft retained during rotation; Cancel discards it. Demo changes reset when the app process ends.")
        val reason = EditText(host).apply {
            hint = "Reason for change"
            filters = arrayOf(android.text.InputFilter.LengthFilter(300))
            setText(draft?.reason.orEmpty())
        }
        body.addView(reason)
        val error = TextView(host)
        body.addView(error)
        val scroll = ScrollView(host).apply { addView(body) }
        val dialog = MaterialAlertDialogBuilder(host).setTitle(detail.name)
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Save demo",null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val auditReason = reason.text.toString().trim()
                if (auditReason.isBlank()) {
                    reason.error = "Enter a reason for the change"
                    return@setOnClickListener
                }
                val problem = save(build(),auditReason)
                if (problem == null) { onClosed(); dialog.dismiss() } else error.text = problem
            }
        }
        val observer = object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) {
                if (dialog.isShowing) onPaused(CatalogueDetailDraft(detail,build(),reason.text.toString(),scroll.scrollY))
            }
            override fun onDestroy(owner: LifecycleOwner) {
                owner.lifecycle.removeObserver(this)
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener {
            host.lifecycle.removeObserver(observer)
            if (!host.isChangingConfigurations) onClosed()
        }
        dialog.show()
        host.lifecycle.addObserver(observer)
        if (draft != null) scroll.post { scroll.scrollTo(0,draft.scrollY) }
        return dialog
    }
}
