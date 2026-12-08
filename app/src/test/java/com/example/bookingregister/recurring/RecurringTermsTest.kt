package com.example.bookingregister.recurring

import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RecurringTermsTest {
    private fun d(s:String)=LocalDate.parse(s)
    private val first=d("2027-01-31")
    private val s=RecurringSchedule(first,first,null,RecurringFrequency.MONTHLY,31,false)
    private val tax=RecurringTaxDeclaration(RecurringTaxTreatment.UNKNOWN,RecurringAmountBasis.UNKNOWN,null)
    private val original=listOf(RecurringTerms(first,100,tax,"Demo lease"))
    private val revised=RecurringTerms(d("2027-03-31"),200,tax,"Demo amendment")
    @Test fun sharedTaxDeclarationMatrix() {
        val f=listOf(File("src/test/resources/recurring-tax-v1.tsv"),File("app/src/test/resources/recurring-tax-v1.tsv")).first { it.isFile }
        val rows=f.readLines();assertEquals(16,rows.size)
        rows.forEach { row ->
            val r=row.split('\t')
            val valid=runCatching { RecurringTaxDeclaration(RecurringTaxTreatment.valueOf(r[0]),RecurringAmountBasis.valueOf(r[1]),r[2].toIntOrNull(),r[3]) }.isSuccess
            assertEquals(row,r[4].toBooleanStrict(),valid)
        }
    }
    @Test fun futureRevisionIsBoundedAndCancellationDoesNotMutateOriginal() {
        val today=d("2027-02-01")
        val result=RecurringTermsPolicy.revise(s,original,revised,today,"Rent amendment")
        assertEquals(listOf(100L,200L),result.map { it.amountPaise })
        assertEquals(original,RecurringTermsPolicy.cancelPending(s,result,today,"Cancel amendment"))
        assertEquals(1,original.size);assertEquals(2,result.size)
        assertThrows(IllegalArgumentException::class.java){RecurringTermsPolicy.revise(s,result,revised.copy(effectiveDate=d("2027-04-30")),today,"Next revision")}
        assertThrows(IllegalArgumentException::class.java){RecurringTermsPolicy.revise(s,original,revised,today,"Rent amendment",revised.effectiveDate)}
        assertThrows(IllegalArgumentException::class.java){RecurringTermsPolicy.revise(s,original,revised.copy(effectiveDate=d("2027-03-30")),today,"Rent amendment")}
        assertThrows(IllegalArgumentException::class.java){RecurringTermsPolicy.revise(s,original,revised,revised.effectiveDate,"Rent amendment")}
        assertThrows(IllegalArgumentException::class.java){RecurringTermsPolicy.cancelPending(s,result,revised.effectiveDate,"Cancel amendment")}
        assertThrows(IllegalArgumentException::class.java){RecurringTermsPolicy.cancelPending(s,original,today,"Cancel amendment")}
        assertThrows(IllegalArgumentException::class.java){RecurringTermsPolicy.revise(s,original,revised,today,"x")}
        assertEquals(3,RecurringTermsPolicy.revise(s,result,revised.copy(effectiveDate=d("2027-04-30")),revised.effectiveDate,"Next revision").size)
    }
}
