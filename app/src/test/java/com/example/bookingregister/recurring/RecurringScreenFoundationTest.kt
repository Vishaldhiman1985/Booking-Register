package com.example.bookingregister.recurring

import com.example.bookingregister.ui.shell.PmsShellState
import com.example.bookingregister.ui.shell.PmsDestination
import org.junit.Assert.*
import org.junit.Test

class RecurringScreenFoundationTest{
    @Test fun recurringDestinationIsStagingOnlyAndMutuallyExclusive(){
        val s=PmsShellState()
        assertFalse(s.openRecurring(false))
        assertFalse(s.demoOpen)
        assertTrue(s.openRecurring(true))
        assertTrue(s.recurringOpen)
        assertTrue(s.openVendors(true))
        assertFalse(s.recurringOpen)
        assertTrue(s.openRecurring(true))
        assertFalse(s.vendorsOpen)
        s.navigate(PmsDestination.PURCHASE)
        assertFalse(s.demoOpen)
        assertTrue(s.openRecurring(true))
        assertTrue(s.closeDemo())
        assertFalse(s.recurringOpen)
    }
    @Test fun draftMoneyParserDoesNotRoundOrAcceptFractionalPaise(){
        assertEquals(100001L,RecurringDraftEditor.exactHundredths("1000.01"))
        assertThrows(IllegalArgumentException::class.java){RecurringDraftEditor.exactHundredths("1.001")}
        assertThrows(IllegalArgumentException::class.java){RecurringDraftEditor.exactHundredths("90071992547409.92")}
    }
}
