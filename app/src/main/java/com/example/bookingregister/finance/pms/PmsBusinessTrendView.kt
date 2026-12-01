package com.example.bookingregister.finance.pms

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import java.time.YearMonth

/** Small dual-series trend with separate normalized axes; exact values below each chart. */
internal class PmsBusinessTrendView(context:Context,private val points:List<Pair<YearMonth,PmsBusinessMetrics.Month>>):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=resources.displayMetrics.density
    init { contentDescription="Six-month food revenue and occupied room night trend. Values are listed below." }
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec),(190*density).toInt())
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(points.isEmpty())return
        val left=14*density;val right=width-14*density
        val top=22*density;val bottom=height-28*density
        val maxFood=(points.maxOf{it.second.foodRevenue}).coerceAtLeast(1)
        val maxRoom=(points.maxOf{it.second.nights}).coerceAtLeast(1)
        fun x(i:Int)=left+(right-left)*i/(points.size-1).coerceAtLeast(1)
        fun y(v:Double)=bottom-(bottom-top)*v.coerceIn(0.0,1.0).toFloat()
        paint.strokeWidth=density
        paint.color=Color.parseColor("#DDE4E7")
        for(k in 0..4){val yy=y(k/4.0);canvas.drawLine(left,yy,right,yy,paint)}
        fun drawSeries(color:Int,value:(PmsBusinessMetrics.Month)->Double){
            paint.color=color;paint.strokeWidth=2*density
            for(i in 1 until points.size)canvas.drawLine(x(i-1),y(value(points[i-1].second)),x(i),y(value(points[i].second)),paint)
            for(i in points.indices)canvas.drawCircle(x(i),y(value(points[i].second)),3*density,paint)
        }
        drawSeries(Color.parseColor("#278C83")){it.foodRevenue.toDouble()/maxFood}
        drawSeries(Color.parseColor("#C58443")){it.nights.toDouble()/maxRoom}
        paint.textSize=10*density;paint.color=Color.parseColor("#596574");paint.textAlign=Paint.Align.CENTER
        for(i in points.indices)canvas.drawText(points[i].first.month.name.take(3),x(i),height-7*density,paint)
    }
}
