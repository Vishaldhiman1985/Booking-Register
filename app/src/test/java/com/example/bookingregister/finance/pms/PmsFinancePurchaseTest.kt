package com.example.bookingregister.finance.pms

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PmsFinancePurchaseTest {
    @Test fun exactQuantityAndDepartmentDefaults() {
        assertEquals(1_250_000L,PmsQuantity.parse("1.25"))
        assertEquals(0L,PmsQuantity.parse("0",true))
        assertEquals("0.000125",PmsQuantity.format(125))
        assertEquals("kg",PmsQuantity.family("gram"))
        assertThrows(IllegalArgumentException::class.java) { PmsQuantity.parse("") }
        assertThrows(IllegalArgumentException::class.java) { PmsQuantity.parse("0") }
        assertThrows(IllegalArgumentException::class.java) { PmsQuantity.parse("0.0001") }
        assertEquals("Housekeeping",PmsStockDepartment.owner("cleaning","floor_cleaner"))
        assertEquals("Kitchen",PmsStockDepartment.owner("beverages","tea"))
        assertEquals("Maintenance",PmsStockDepartment.owner("fuel","fuel_diesel"))
        assertNull(PmsStockDepartment.owner("fuel","unknown"))
    }
    @Test fun humanNumbersAndOutstanding() {
        val line=PmsPurchaseLine("rice","Rice","kg","Kitchen",10_000_000,4_000_000,2_000_000)
        assertEquals(4_000_000L,line.outstanding)
        val order=PmsPurchaseOrder("uuid",25,"v","Vendor","HE0201","Kitchen",LocalDate.of(2026,11,1),"SHORT_DELIVERY",2,null,listOf(line))
        assertEquals("PO-0025",order.number)
        val stock=PmsStockRow("Kitchen|rice|kg","rice","Rice","kg","Kitchen",2_000_000,5_000_000,1_000_000)
        assertEquals(6_000_000L,stock.used)
        assertNull(stock.copy(closing=null).used)
    }
}
