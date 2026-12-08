package com.example.bookingregister.catalogue

import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal data class CatalogueParentDraft(
    val detail: CatalogueParentDetail,
    val selection: Activation,
    val reason: String,
    val scrollY: Int
)

internal object CatalogueParentDialog {
    fun restore(host: AppCompatActivity, vm: CatalogueScreenViewModel) {
        val draft = vm.parentDraft ?: return
        if (vm.parentDetail(draft.detail.option.id) == draft.detail)
            edit(host,vm,draft.detail,draft)
        else vm.parentDraft = null
    }

    fun show(host: AppCompatActivity, vm: CatalogueScreenViewModel) {
        val snapshot = vm.filters
        val parents = vm.parentOptions()
        if (parents.isEmpty()) return
        val category = snapshot.tab == CatalogueTab.EXPENSE_TYPES
        val kind = if (category) "category" else "group"
        val actions = mutableListOf<Pair<String,() -> Unit>>()
        actions += "Filter by $kind" to {
            val names = listOf("All " + if (category) "categories" else "groups") +
                parents.map { it.name + if (it.archived) " · archived" else "" }
            MaterialAlertDialogBuilder(host).setTitle("Choose $kind")
                .setSingleChoiceItems(names.toTypedArray(),parents.indexOfFirst { it.id == snapshot.parentId } + 1) { d,index ->
                    d.dismiss()
                    if (vm.filters == snapshot)
                        vm.load(host,snapshot.copy(parentId = parents.getOrNull(index-1)?.id,offset = 0))
                }.setNegativeButton(android.R.string.cancel,null).show()
        }
        if (category) actions += "Filter by cost classification" to {
            val values = listOf<CostClass?>(null) + CostClass.values().toList()
            MaterialAlertDialogBuilder(host).setTitle("Cost classification")
                .setSingleChoiceItems(values.map { it?.name?.replace('_',' ') ?: "All classifications" }.toTypedArray(),
                    values.indexOf(snapshot.costClass)) { d,index ->
                    d.dismiss()
                    if (vm.filters == snapshot)
                        vm.load(host,snapshot.copy(costClass = values[index],offset = 0))
                }.setNegativeButton(android.R.string.cancel,null).show()
        }
        if (snapshot.scope.propertyId != null) actions += "Configure property $kind activation" to {
            MaterialAlertDialogBuilder(host).setTitle("Choose $kind")
                .setItems(parents.map { it.name + if (it.archived) " · archived" else "" }.toTypedArray()) { _,index ->
                    if (vm.filters == snapshot) vm.parentDetail(parents[index].id)?.let { edit(host,vm,it) }
                }.setNegativeButton(android.R.string.cancel,null).show()
        }
        MaterialAlertDialogBuilder(host).setTitle("DEMO filters and activation")
            .setItems(actions.map { it.first }.toTypedArray()) { _,index -> actions[index].second() }
            .setNegativeButton(android.R.string.cancel,null).show()
    }

    internal fun edit(host: AppCompatActivity,vm: CatalogueScreenViewModel,detail: CatalogueParentDetail,
                      draft: CatalogueParentDraft? = null) {
        require(draft == null || draft.detail == detail)
        val capturedFilters = vm.filters
        val values = Activation.values()
        var selection = draft?.selection ?: detail.activation
        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding,padding,padding,padding)
        }
        body.addView(TextView(host).apply {
            text = "DEMO property " + detail.scope.name + " · " + detail.option.id + " · revision " + detail.revision
        })
        if (detail.option.archived) body.addView(TextView(host).apply { text = "Archived group stays hidden until reactivated at organization level." })
        val radio = android.widget.RadioGroup(host)
        values.forEachIndexed { index,value ->
            radio.addView(android.widget.RadioButton(host).apply {
                id = android.view.View.generateViewId()
                text = when(value) {
                    Activation.DEFAULT -> "Use global default"
                    Activation.ON -> "Enabled"
                    Activation.OFF -> "Disabled"
                }
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                setOnClickListener { selection = values[index] }
                isChecked = value == selection
            })
        }
        body.addView(radio)
        val reason = EditText(host).apply {
            hint = "Reason for change"
            this.filters = arrayOf(android.text.InputFilter.LengthFilter(300))
            setText(draft?.reason.orEmpty())
        }
        body.addView(reason)
        val error = TextView(host)
        body.addView(error)
        val scroll = android.widget.ScrollView(host).apply { addView(body) }
        val dialog = MaterialAlertDialogBuilder(host).setTitle(detail.option.name)
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Save demo",null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val auditReason = reason.text.toString().trim()
                if (auditReason.isBlank()) {
                    reason.error = "Enter a reason for the change"
                    return@setOnClickListener
                }
                val problem = vm.saveParent(host,detail,selection,auditReason)
                if (problem == null) { vm.parentDraft = null; dialog.dismiss() } else error.text = problem
            }
        }
        dialog.show()
        retainCatalogueDialog(host,dialog,{
            if (vm.filters == capturedFilters) vm.parentDraft = CatalogueParentDraft(detail,selection,reason.text.toString(),scroll.scrollY)
        },{ vm.parentDraft = null })
        if (draft != null) scroll.post { scroll.scrollTo(0,draft.scrollY) }
    }
}
