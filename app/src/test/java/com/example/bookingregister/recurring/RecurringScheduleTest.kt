package com.example.bookingregister.recurring
import com.example.bookingregister.catalogue.CatalogueScope
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RecurringScheduleTest {
    private val key=RecurringKey(CatalogueScope("demo-org","demo-a"),"recurring_one")
    private fun d(s:String)=LocalDate.parse(s)
    private fun nullable(s:String)=if(s=="-")null else d(s)
    private val fixture= listOf(File("src/test/resources/recurring-schedule-v1.tsv"),
        File("app/src/test/resources/recurring-schedule-v1.tsv")).first { it.isFile }.readLines()
    @Test fun sharedScheduleAndAmountParity() {
        assertEquals(14,fixture.size)
        for(line in fixture){
            val r=line.split('\t')
            val s=RecurringSchedule(d(r[2]),d(r[3]),nullable(r[4]),RecurringFrequency.valueOf(r[1]),
                r[5].toIntOrNull(),r[6].toBooleanStrict())
            val terms=listOf(RecurringAmountTerm(s.firstDueDate,r[10].toLong()))+
                if(r[11]=="-")emptyList() else r[11].split(':').let { listOf(RecurringAmountTerm(d(it[0]),it[1].toLong())) }
            val expected=if(r[12]=="-")emptyList() else r[12].split(',')
            val rows=mutableListOf<RecurringOccurrence>()
            var cursor:Long?=null
            do {
                val page=RecurringForecast.page(key,s,terms,d(r[7]),d(r[8]),1,cursor,nullable(r[9]))
                rows.addAll(page.rows);cursor=page.nextAfterSlot
                assertTrue(rows.size<=54)
            }while(cursor!=null)
            assertEquals(r[0],expected,rows.map { it.slot.toString()+":"+it.dueDate+":"+it.amountPaise })
            assertEquals(rows.size,rows.map { it.key }.toSet().size)
            assertTrue(rows.all { it.key=="demo-org:demo-a:recurring_one:"+it.slot })
        }
    }
    @Test fun invalidScheduleAndTermsRejected() {
        val first=d("2027-01-31")
        val s=RecurringSchedule(first,first,null,RecurringFrequency.MONTHLY,31,false)
        val t=listOf(RecurringAmountTerm(first,100))
        assertThrows(IllegalArgumentException::class.java){s.copy(anchorDay=30)}
        assertThrows(IllegalArgumentException::class.java){s.copy(frequency=RecurringFrequency.WEEKLY)}
        assertThrows(IllegalArgumentException::class.java){RecurringAmountTerm(first,0)}
        assertThrows(IllegalArgumentException::class.java){RecurringAmountTerm(first,9_007_199_254_740_992L)}
        assertThrows(IllegalArgumentException::class.java){RecurringForecast.page(key,s,t,first,first.plusDays(366))}
        assertThrows(IllegalArgumentException::class.java){RecurringForecast.page(key,s,t+t,first,first)}
        assertThrows(IllegalArgumentException::class.java){RecurringForecast.page(key,s,t+RecurringAmountTerm(first.plusDays(1),200),first,first)}
        assertThrows(IllegalArgumentException::class.java){RecurringForecast.page(key,s,t,first,first,cutoff=first.plusDays(1))}
        assertEquals(key.occurrence(0),RecurringForecast.page(key,s,listOf(RecurringAmountTerm(first,200)),first,first).rows.single().key)
    }
}
