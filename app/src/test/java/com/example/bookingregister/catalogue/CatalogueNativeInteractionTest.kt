package com.example.bookingregister.catalogue

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.bookingregister.R
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

/** No booking Activity, Firebase session or external data. Only real native catalogue Views. */
class CatalogueHarnessActivity : AppCompatActivity() {
    internal lateinit var model: CatalogueScreenViewModel
    internal lateinit var screen: CatalogueScreenView
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_BookingRegister)
        super.onCreate(savedInstanceState)
        model = ViewModelProvider(this,object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CatalogueScreenViewModel(Dispatchers.Main.immediate) as T
        })[CatalogueScreenViewModel::class.java]
        screen = CatalogueScreenView(this,model)
        setContentView(screen)
        screen.open()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35],application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class CatalogueNativeInteractionTest {
    private fun View.descendants(): Sequence<View> = sequence {
        val root = this@descendants
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(root.getChildAt(i).descendants())
    }
    private fun layout(activity: CatalogueHarnessActivity) {
        val view = activity.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY))
        view.layout(0,0,1080,1920)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun CatalogueHarnessActivity.button(label: String) =
        screen.descendants().filterIsInstance<Button>().single { it.text.toString() == label }

    @Test fun nativeSearchAndAggregateReadOnlyStateSurviveRecreation() {
        val controller = Robolectric.buildActivity(CatalogueHarnessActivity::class.java).setup()
        try {
            var a = controller.get()
            layout(a)
            assertTrue(a.model.state.value is CatalogueScreenState.Ready)
            assertTrue(a.button("Custom groups and items").isEnabled)
            val scope = a.screen.descendants().filterIsInstance<Spinner>()
                .single { it.contentDescription == "Demo property scope" }
            scope.setSelection(DemoCatalogueScope.ALL.ordinal)
            layout(a)
            assertEquals(DemoCatalogueScope.ALL,a.model.filters.scope)
            assertFalse(a.button("Custom groups and items").isEnabled)
            val search = a.screen.descendants().filterIsInstance<EditText>().single()
            search.setText("gas")
            shadowOf(Looper.getMainLooper()).idleFor(200,TimeUnit.MILLISECONDS)
            layout(a)
            assertTrue((a.model.state.value as CatalogueScreenState.Ready).page.ambiguous)
            assertTrue(a.screen.descendants().filterIsInstance<TextView>().any {
                it.text.toString().contains("All demo properties: read only")
            })
            controller.recreate()
            a = controller.get()
            layout(a)
            assertEquals(DemoCatalogueScope.ALL,a.model.filters.scope)
            assertEquals("gas",a.screen.descendants().filterIsInstance<EditText>().single().text.toString())
            assertFalse(a.button("Custom groups and items").isEnabled)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun actualDetailDialogRejectsBlankReasonThenSavesScopedRevision() {
        val controller = Robolectric.buildActivity(CatalogueHarnessActivity::class.java).setup()
        try {
            val a = controller.get()
            layout(a)
            val seed = CatalogueSeed.load(a.applicationContext)
            val repo = CataloguePreviewRepository(seed)
            val editor = CatalogueDetailEditor(seed,repo)
            val detail = editor.detail(DemoCatalogueScope.A,CatalogueTab.ITEMS,"rice")
            val d = CatalogueDetailDialog.show(a,detail) { change,reason ->
                editor.save(DemoCatalogueScope.A,detail,change,"ui-save",reason)
                null
            }
            shadowOf(Looper.getMainLooper()).idle()
            val views = requireNotNull(d.window).decorView.descendants().toList()
            val activation = views.filterIsInstance<Spinner>().single { it.contentDescription == "Property activation" }
            activation.setSelection(Activation.OFF.ordinal)
            val button = d.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
            button.performClick()
            assertTrue(d.isShowing)
            assertTrue(repo.history("demo-a",detail.change).isEmpty())
            views.filterIsInstance<EditText>().single().setText("Demo UI test")
            button.performClick()
            assertFalse(d.isShowing)
            assertEquals(Activation.OFF,repo.itemPreferences("demo-a","rice").activation)
            assertEquals(Activation.DEFAULT,repo.itemPreferences("demo-b","rice").activation)
            assertEquals(1L,repo.history("demo-a",detail.change).single().revision)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun detailDraftSurvivesRecreationWithoutPostingUntilSave() {
        val controller = Robolectric.buildActivity(CatalogueHarnessActivity::class.java).setup()
        try {
            var a = controller.get()
            a.model.load(a,CatalogueFilters(tab=CatalogueTab.ITEMS,query="rice"))
            layout(a)
            val row = (a.model.state.value as CatalogueScreenState.Ready).page.rows.single { it.id == "rice" }
            a.screen.openDetail(row)
            shadowOf(Looper.getMainLooper()).idle()
            var d = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            var views = requireNotNull(d.window).decorView.descendants().toList()
            views.filterIsInstance<Spinner>().single { it.contentDescription == "Property activation" }
                .setSelection(Activation.OFF.ordinal)
            views.filterIsInstance<EditText>().single().setText("Unsaved rotation reason")
            controller.recreate()
            a = controller.get()
            layout(a)
            d = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertTrue(d.isShowing)
            views = requireNotNull(d.window).decorView.descendants().toList()
            assertEquals("Unsaved rotation reason",views.filterIsInstance<EditText>().single().text.toString())
            assertEquals(Activation.OFF.ordinal,views.filterIsInstance<Spinner>()
                .single { it.contentDescription == "Property activation" }.selectedItemPosition)
            assertEquals(0L,a.model.detail(row)?.revision)
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            layout(a)
            val updated = (a.model.state.value as CatalogueScreenState.Ready).page.rows.single { it.id == "rice" }
            assertEquals("Hidden",updated.status)
            assertEquals(1L,a.model.detail(updated)?.revision)
            assertNull(a.model.detailDraft)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun scrollAnchorAndPixelOffsetSurviveRecreation() {
        val controller = Robolectric.buildActivity(CatalogueHarnessActivity::class.java).setup()
        try {
            var a = controller.get()
            a.model.load(a,CatalogueFilters(tab=CatalogueTab.ITEMS))
            layout(a)
            fun list() = a.screen.descendants().filterIsInstance<RecyclerView>().single()
            var lm = list().layoutManager as LinearLayoutManager
            lm.scrollToPositionWithOffset(15,-12)
            layout(a)
            val pos = lm.findFirstVisibleItemPosition()
            val offset = lm.getDecoratedTop(requireNotNull(lm.findViewByPosition(pos))) - list().paddingTop
            assertEquals(15,pos)
            assertEquals(-12,offset)
            assertEquals(pos,a.model.scrollPosition)
            assertEquals(offset,a.model.scrollOffset)
            controller.recreate()
            a = controller.get()
            layout(a)
            lm = list().layoutManager as LinearLayoutManager
            assertEquals(pos,lm.findFirstVisibleItemPosition())
            assertEquals(offset,lm.getDecoratedTop(requireNotNull(lm.findViewByPosition(pos))) - list().paddingTop)
            assertEquals(CatalogueTab.ITEMS,a.model.filters.tab)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun parentActivationDraftRetainsScopeAndReasonAcrossRecreation() {
        val controller = Robolectric.buildActivity(CatalogueHarnessActivity::class.java).setup()
        try {
            var a = controller.get()
            layout(a)
            val detail = requireNotNull(a.model.parentDetail("HC02"))
            CatalogueParentDialog.edit(a,a.model,detail)
            shadowOf(Looper.getMainLooper()).idle()
            var d = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            var views = requireNotNull(d.window).decorView.descendants().toList()
            views.filterIsInstance<android.widget.RadioButton>().single { it.text.toString() == "Disabled" }.performClick()
            views.filterIsInstance<EditText>().single().setText("Rotate category")
            controller.recreate()
            a = controller.get()
            layout(a)
            d = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertTrue(d.isShowing)
            views = requireNotNull(d.window).decorView.descendants().toList()
            assertTrue(views.filterIsInstance<android.widget.RadioButton>().single { it.text.toString()=="Disabled" }.isChecked)
            assertEquals("Rotate category",views.filterIsInstance<EditText>().single().text.toString())
            assertEquals(0L,a.model.parentDetail("HC02")?.revision)
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            layout(a)
            val saved = requireNotNull(a.model.parentDetail("HC02"))
            assertEquals(1L,saved.revision)
            assertEquals(Activation.OFF,saved.activation)
            assertNull(a.model.parentDraft)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun customItemDraftRestoresFieldsAndSavesOnlyOnConfirmation() {
        val controller = Robolectric.buildActivity(CatalogueHarnessActivity::class.java).setup()
        try {
            var a = controller.get()
            layout(a)
            CatalogueCustomDialog.edit(a,a.model,requireNotNull(a.model.customOverview()),null,true)
            shadowOf(Looper.getMainLooper()).idle()
            var d = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            var views = requireNotNull(d.window).decorView.descendants().toList()
            fun field(hint:String) = views.filterIsInstance<EditText>().single { it.hint.toString()==hint }
            fun spinner(label:String) = views.filterIsInstance<Spinner>().single { it.contentDescription==label }
            field("Item name").setText("Rotation QA unique item")
            field("Aliases, separated by commas").setText("Alias one, Alias two")
            field("Reason for change").setText("Rotate item")
            spinner("Item group").setSelection(1)
            val stock = spinner("Stock unit (immutable)")
            val unit = FinancePurchaseUnitPolicy.units.indexOf("piece")
            stock.setSelection(unit)
            spinner("Default purchase unit").setSelection(unit)
            controller.recreate()
            a = controller.get()
            layout(a)
            d = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertTrue(d.isShowing)
            views = requireNotNull(d.window).decorView.descendants().toList()
            assertEquals("Rotation QA unique item",field("Item name").text.toString())
            assertEquals("Alias one, Alias two",field("Aliases, separated by commas").text.toString())
            assertEquals("Rotate item",field("Reason for change").text.toString())
            assertEquals(1,spinner("Item group").selectedItemPosition)
            assertEquals(unit,spinner("Stock unit (immutable)").selectedItemPosition)
            assertEquals(unit,spinner("Default purchase unit").selectedItemPosition)
            assertTrue(requireNotNull(a.model.customOverview()).records.isEmpty())
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            layout(a)
            val record = requireNotNull(a.model.customOverview()).records.single()
            assertEquals(1L,record.revision)
            val saved = record.change as CatalogueChange.CustomItem
            assertEquals("Rotation QA unique item",saved.value.item.name)
            assertEquals("piece",saved.value.item.unit)
            assertEquals(listOf("Alias one","Alias two"),saved.value.item.synonyms)
            assertNull(a.model.customDraft)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun legacyUnitConflictDialogHasNoMutationControls() {
        val controller = Robolectric.buildActivity(CatalogueHarnessActivity::class.java).setup()
        try {
            val a = controller.get()
            val seed = CatalogueSeed.load(a.applicationContext)
            val detail = CatalogueDetailEditor(seed,CataloguePreviewRepository(seed))
                .detail(DemoCatalogueScope.A,CatalogueTab.ITEMS,"master_0942")
            val d = CatalogueDetailDialog.show(a,detail) { _,_ -> error("Must not save quarantined item") }
            shadowOf(Looper.getMainLooper()).idle()
            val views = requireNotNull(d.window).decorView.descendants().toList()
            assertTrue(views.filterIsInstance<EditText>().isEmpty())
            assertTrue(views.filterIsInstance<Spinner>().isEmpty())
            assertTrue(views.filterIsInstance<TextView>().any { it.text.toString().contains("Legacy unit conflict") })
            d.dismiss()
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
