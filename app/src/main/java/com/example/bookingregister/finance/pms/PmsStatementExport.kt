package com.example.bookingregister.finance.pms

import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Local shareable files, no server transfer. XLSX stores text as inline strings (not formulas). */
internal object PmsStatementExport {
    data class Row(val date:String,val description:String,val amount:Long,val balance:Long)
    fun share(host:AppCompatActivity,title:String,range:String,rows:List<Row>,xlsx:Boolean){
        val dir=File(host.cacheDir,"finance-exports").apply{mkdirs()}
        val file=File(dir,"statement-"+UUID.randomUUID()+if(xlsx)".xlsx" else ".pdf")
        if(xlsx)writeXlsx(file,title,range,rows)else writePdf(file,title,range,rows)
        val uri=FileProvider.getUriForFile(host,host.packageName+".fileprovider",file)
        val send=Intent(Intent.ACTION_SEND).apply{
            type=if(xlsx)"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else "application/pdf"
            putExtra(Intent.EXTRA_STREAM,uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        host.startActivity(Intent.createChooser(send,"Share statement"))
    }
    private fun xml(s:String)=s.filter{it=='\n'||it=='\r'||it=='\t'||it.code>=32}.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
    private fun major(n:Long)=BigDecimal.valueOf(n,2).toPlainString()
    internal fun writeXlsx(file:File,title:String,range:String,rows:List<Row>){
        ZipOutputStream(file.outputStream()).use{zip->
            fun entry(name:String,data:String){zip.putNextEntry(ZipEntry(name));zip.write(data.toByteArray(Charsets.UTF_8));zip.closeEntry()}
            entry("[Content_Types].xml","""<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""")
            entry("_rels/.rels","""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            entry("xl/workbook.xml","""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Statement" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            entry("xl/_rels/workbook.xml.rels","""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            fun text(s:String)="<c t=\"inlineStr\"><is><t xml:space=\"preserve\">"+xml(s)+"</t></is></c>"
            fun num(n:Long)="<c t=\"n\"><v>"+major(n)+"</v></c>"
            val sheet=buildString{
                append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols><col min="1" max="1" width="18" customWidth="1"/><col min="2" max="2" width="52" customWidth="1"/><col min="3" max="4" width="20" customWidth="1"/></cols><sheetData>""")
                append("<row>"+text(title)+"</row><row>"+text(range)+"</row>")
                append("<row>"+listOf("Date","Description","Amount INR","Balance INR").joinToString(""){text(it)}+"</row>")
                for(r in rows)append("<row>"+text(r.date)+text(r.description)+num(r.amount)+num(r.balance)+"</row>")
                append("</sheetData></worksheet>")
            }
            entry("xl/worksheets/sheet1.xml",sheet)
        }
    }
    private fun writePdf(file:File,title:String,range:String,rows:List<Row>){
        val doc=PdfDocument()
        try{
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            val chunks=rows.chunked(36).ifEmpty{listOf(emptyList())}
            for((i,lines) in chunks.withIndex()){
                val page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,i+1).create())
                val canvas=page.canvas
                fun draw(s:String,x:Float,y:Float,size:Float,color:Int=Color.BLACK){
                    paint.textSize=size;paint.color=color
                    canvas.drawText(s,x,y,paint)
                }
                draw(title.take(62),30f,34f,18f);draw(range.take(100),30f,52f,10f)
                draw("Date",30f,77f,11f);draw("Description",105f,77f,11f);draw("Amount INR",340f,77f,11f);draw("Balance INR",458f,77f,11f)
                lines.forEachIndexed{j,r->
                    val y=99f+j*19f
                    if(j%2==0){paint.color=Color.rgb(243,246,247);canvas.drawRect(25f,y-13f,570f,y+4f,paint)}
                    draw(r.date,30f,y,10f);draw(r.description.take(36),105f,y,10f)
                    draw(major(r.amount),340f,y,10f);draw(major(r.balance),458f,y,10f)
                }
                draw("Page ${i+1} / ${chunks.size}",30f,817f,10f)
                doc.finishPage(page)
            }
            file.outputStream().use{doc.writeTo(it)}
        }finally{doc.close()}
    }
}
