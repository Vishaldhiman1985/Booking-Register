package com.example.bookingregister.vendor

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.example.bookingregister.catalogue.CatalogueSeed
import com.example.bookingregister.masters.*
import com.example.bookingregister.ui.shell.CatalogueShellHarnessActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class OperationalVendorScreenTest {
    private fun View.nodes():Sequence<View> = sequence {
        yield(this@nodes)
        if(this@nodes is ViewGroup)for(i in 0 until childCount)yieldAll(getChildAt(i).nodes())
    }
    private fun flush(a:CatalogueShellHarnessActivity){
        shadowOf(Looper.getMainLooper()).idle()
        val v=a.window.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1080,1920);shadowOf(Looper.getMainLooper()).idle()
    }
    private class Fake:MasterCallableTransport{
        val calls=mutableListOf<Pair<String,Map<String,Any?>>>()
        var actor="user"
        var fail=false
        override fun matchesSession(uid:String)=actor==uid
        override suspend fun call(name:String,payload:Map<String,Any?>):Any?{
            calls.add(name to payload)
            if(fail)error("unavailable")
            require(name=="stagingVendorSearch")
            val property=(payload["propertyIds"] as List<*>).first() as String
            return mapOf("records" to listOf(mapOf("hotelId" to "hotel","propertyId" to property,
                "vendorId" to "vendor_one","revision" to 1,"archived" to false,"taxRestricted" to true,
                "profile" to mapOf("name" to "Supplier "+property,"mobile" to "","gstStatus" to "UNREGISTERED",
                    "typeCodes" to listOf("HE0201")))),"next" to null)
        }
    }
    @Test fun realSelectionChangesRowsClearsDraftAndNeverFallsBackOnFailure(){
        val controller=Robolectric.buildActivity(CatalogueShellHarnessActivity::class.java).setup()
        try{
            val a=controller.get();val binding=MasterScopeBinding();val fake=Fake()
            fun select(id:String?)=binding.update("hotel","user",listOf("p","q"),id,true)
            select("p")
            val seed=CatalogueSeed.load(a)
            val screen=OperationalVendorScreenView(a,binding,{it},fake,{seed})
            a.setContentView(screen);screen.open();flush(a)
            fun button(label:String)=screen.nodes().filterIsInstance<Button>().single{it.text.toString()==label}
            assertTrue(button("Supplier p").isEnabled)
            assertTrue(button("Add vendor").performClick());flush(a)
            screen.nodes().filterIsInstance<EditText>().single{it.contentDescription=="Name"}.setText("Unsubmitted")
            select("q");screen.scopeChanged();flush(a)
            assertTrue(button("Supplier q").isEnabled)
            assertFalse(screen.nodes().filterIsInstance<EditText>().any{it.text.toString()=="Unsubmitted"})
            select(null);screen.scopeChanged();flush(a)
            assertFalse(button("Add vendor").isEnabled)
            fake.fail=true;select("p");screen.scopeChanged();flush(a)
            assertFalse(button("Add vendor").isEnabled)
            assertTrue(screen.nodes().filterIsInstance<TextView>().any{it.text.toString()=="Vendor records unavailable."})
            assertFalse(screen.nodes().filterIsInstance<TextView>().any{it.text.toString().contains("Demo grocery")})
            assertTrue(fake.calls.all{it.first=="stagingVendorSearch"})
            screen.hide()
        }finally{controller.pause().stop().destroy()}
    }
}
