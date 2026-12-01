package com.example.bookingregister.finance.dev

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** Shared Finance DEV visual language; colors convey status, not accounting conclusions. */
internal object FinanceUi {
    val ink = Color.rgb(18, 35, 55)
    val muted = Color.rgb(100, 112, 126)
    val green = Color.rgb(0, 110, 60)
    val mint = Color.rgb(232, 247, 236)
    val edge = Color.rgb(222, 231, 228)
    val surface = Color.rgb(247, 250, 248)
    val blue = Color.rgb(24, 92, 168)
    val blueTint = Color.rgb(232, 242, 255)
    val amber = Color.rgb(148, 93, 0)
    val amberTint = Color.rgb(255, 246, 223)
    val red = Color.rgb(191, 38, 48)
    val redTint = Color.rgb(255, 237, 237)

    fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
    fun shape(context: Context, fill: Int = Color.WHITE, stroke: Int = edge, radius: Int = 15) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(context, radius).toFloat()
            setStroke(dp(context, 1), stroke)
        }
    fun card(context: Context, fill: Int = Color.WHITE) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(context, fill, if (fill == Color.WHITE) edge else fill)
        val p = dp(context, 13)
        setPadding(p, p, p, p)
    }
    fun label(context: Context, value: String, size: Float = 14f, bold: Boolean = false, color: Int = ink) =
        TextView(context).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
    fun action(context: Context, value: String, primary: Boolean = false, click: () -> Unit) =
        label(context, value, 14f, true, if (primary) Color.WHITE else green).apply {
            gravity = Gravity.CENTER
            minHeight = dp(context, 48)
            val p = dp(context, 10)
            setPadding(p, p, p, p)
            background = shape(context, if (primary) green else mint, if (primary) green else mint, 12)
            isFocusable = true
            setOnClickListener { click() }
        }
}
