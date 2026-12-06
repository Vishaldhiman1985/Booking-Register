package com.bookingregister.reporting

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.bookingregister.finance.dev.FinanceUi

/** Finance-only presentation. Booking Register's native RevenueReportActivity is unchanged. */
class ReportingScreen(private val activity: Activity, private val snapshot: Snapshot) {
    data class Snapshot(val days:List<Day>,val expenses:List<Expense>,val propertyNames:Map<String,String>,val sample:Boolean=false, val sourceVerified:Boolean=false, val unavailableReason:String="Reporting data is not verified yet. No financial figures are available.",val recorded:RecordedLedger?=null,val pms:PmsReportSource?=null,val initialProperty:String?=null,val fixedPropertyScope:Boolean=false)
    private val white = Color.WHITE
    private val forest = FinanceUi.green
    private val ink = FinanceUi.ink
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    private fun col()=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
    private fun row()=LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    private fun label(s:String,size:Float,bold:Boolean,color:Int)=TextView(activity).apply {
        text=s; textSize=size; setTextColor(color)
        if(bold)setTypeface(null,Typeface.BOLD)
        setPadding(dp(2),dp(3),dp(2),dp(3))
    }
    fun navigateBack(): Boolean = false
    private var selection = FinanceReportSelection()
    internal fun useSelection(value: FinanceReportSelection): ReportingScreen = apply { selection = value }

    @Suppress("DEPRECATION")
    fun show(): Dialog {
        val dialog=Dialog(activity,android.R.style.Theme_Material_Light_NoActionBar)
        val root=col().apply{setBackgroundColor(white)}
        val header=row().apply{
            setBackgroundColor(white)
            setPadding(dp(8),dp(4),dp(12),dp(4))
            addView(label("‹",25f,true,forest).apply{
                gravity=Gravity.CENTER
                minHeight=dp(48)
                isFocusable=true
                contentDescription="Back"
                setOnClickListener{if(!navigateBack())dialog.dismiss()}
            },LinearLayout.LayoutParams(dp(48),-2))
            addView(label(if(snapshot.sample)"Sample reports" else "Reports",21f,true,ink).apply{
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        root.addView(header,LinearLayout.LayoutParams(-1,-2))
        val content=col()
        root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        ViewCompat.setOnApplyWindowInsetsListener(root){view,insets->
            val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        renderInto(content)
        // Explicit edge-to-edge handling also makes the dialog consistent on older Android.
        dialog.window?.let{window->
            WindowCompat.setDecorFitsSystemWindows(window,false)
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            window.statusBarColor=Color.TRANSPARENT
            window.navigationBarColor=Color.TRANSPARENT
        }
        dialog.setOnKeyListener { _, key, event ->
            key==android.view.KeyEvent.KEYCODE_BACK && event.action==android.view.KeyEvent.ACTION_UP && navigateBack()
        }
        dialog.setContentView(root)
        dialog.show()
        dialog.window?.let{window->
            window.setLayout(-1,-1)
            WindowCompat.getInsetsController(window,window.decorView).apply{
                isAppearanceLightStatusBars=true
                isAppearanceLightNavigationBars=true
            }
        }
        ViewCompat.requestApplyInsets(root)
        return dialog
    }
    fun renderInto(root: LinearLayout) = UnifiedReportsDashboard(activity, snapshot, selection).renderInto(root)
}
