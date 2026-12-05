package com.example.bookingregister.finance.dev

import android.graphics.Color
import android.graphics.Typeface
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** Shared colors and controls from the original Finance screens. */
internal object FinanceUi {
    val ink=Color.parseColor("#122337")
    val muted=Color.parseColor("#64707E")
    val green=Color.parseColor("#006E3C")
    val mint=Color.parseColor("#E8F7EC")
    val surface=Color.rgb(247, 250, 248)
    val edge=Color.rgb(222, 231, 228)
    val referenceEdge=edge
    val blue=Color.rgb(24, 92, 168)
    val amber=Color.rgb(148, 93, 0)
    val red=Color.rgb(191, 38, 48)
    fun shape(context:Context,fill:Int=Color.WHITE,stroke:Int=edge,radius:Int=15)=GradientDrawable().apply{
        setColor(fill)
        val density=context.resources.displayMetrics.density
        cornerRadius=radius*density
        setStroke((density+.5f).toInt(),stroke)
    }

    fun card(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(context, stroke = referenceEdge)
        val padding = dp(context, 13)
        setPadding(padding, padding, padding, padding)
    }

    fun label(context: Context, value: String, size: Float = 14f, bold: Boolean = false, color: Int = ink) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    fun action(context: Context, value: String, primary: Boolean = false, click: () -> Unit) =
        label(context, value, 14f, true, if (primary) Color.WHITE else green).apply {
            gravity = Gravity.CENTER
            minHeight = dp(context, 48)
            val padding = dp(context, 10)
            setPadding(padding, padding, padding, padding)
            val fill = if (primary) green else mint
            background = shape(context, fill, fill, 12)
            isFocusable = true
            setOnClickListener { click() }
        }

    private fun dp(context: Context, value: Int) = (context.resources.displayMetrics.density * value + .5f).toInt()
}
