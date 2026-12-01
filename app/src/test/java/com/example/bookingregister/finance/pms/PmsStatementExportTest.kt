package com.example.bookingregister.finance.pms

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Test

class PmsStatementExportTest {
    @Test fun workbookPreservesNumbersAndEscapesTextWithoutFormulas(){
        val file=File.createTempFile("pms-statement-",".xlsx")
        try {
            PmsStatementExport.writeXlsx(file,"A & B","All dates",listOf(PmsStatementExport.Row("2026-01-01","=A1",12550,-12550)))
            ZipFile(file).use{z->
                assertNotNull(z.getEntry("xl/workbook.xml"))
                val sheet=z.getInputStream(z.getEntry("xl/worksheets/sheet1.xml")).bufferedReader().use{it.readText()}
                assertTrue(sheet.contains("A &amp; B"))
                assertTrue(sheet.contains("=A1"))
                assertFalse(sheet.contains("<f>"))
                assertTrue(sheet.contains("<v>125.50</v>"))
                assertTrue(sheet.contains("<v>-125.50</v>"))
            }
        }finally{file.delete()}
    }
}
