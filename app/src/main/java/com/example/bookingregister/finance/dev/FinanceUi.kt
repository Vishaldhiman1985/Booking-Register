package com.example.bookingregister.finance.dev

import android.graphics.Color
import android.content.Context
import android.graphics.drawable.GradientDrawable

/** Native PMS palette used by the restored Finance report views. */
internal object FinanceUi {
    val ink=Color.parseColor("#122337")
    val muted=Color.parseColor("#64707E")
    val green=Color.parseColor("#006E3C")
    val mint=Color.parseColor("#E8F7EC")
    val edge=Color.parseColor("#E2E8EB")
    val blue=Color.parseColor("#628FC7")
    val red=Color.parseColor("#D36459")
    fun shape(context:Context,fill:Int=Color.WHITE,stroke:Int=edge,radius:Int=15)=GradientDrawable().apply{
        setColor(fill)
        val density=context.resources.displayMetrics.density
        cornerRadius=radius*density
        setStroke((density+.5f).toInt(),stroke)
    }
}
