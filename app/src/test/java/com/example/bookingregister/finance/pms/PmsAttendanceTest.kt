package com.example.bookingregister.finance.pms

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class PmsAttendanceTest {
    @Test fun creditsOnlyForFullyMarkedCompletedEmploymentMonths(){
        val period=YearMonth.of(2024,2)
        val joined=period.atDay(15)
        val person=PmsPerson("e","Employee","Chef","Kitchen",joined,null,1,listOf(PmsPersonTerm(period,2900000,4,7)))
        val days=(15..29).associate { period.atDay(it) to if(it<=17)"A" else "P" }
        fun snapshot(d:Map<LocalDate,String>)=PmsPeopleSnapshot(listOf(person),emptyList(),emptyList(),emptyList(),emptyList(),emptyMap(),listOf(PmsAttendance("e",period,d)))
        assertTrue(snapshot(days).leaveMonths(person,period.atDay(28)).isEmpty())
        assertTrue(snapshot(days-period.atDay(29)).leaveMonths(person,period.atEndOfMonth()).isEmpty())
        val month=snapshot(days).leaveMonths(person,period.atEndOfMonth()).single()
        assertEquals(2,month.credits)
        assertEquals(1,month.unresolvedExtra)
        assertEquals(0,month.unusedCredits)
        assertEquals(15,month.coveredDays)
    }
}
