package com.example.bookingregister.finance.core

import com.example.bookingregister.data.SyncState
import com.example.bookingregister.data.entities.*
import org.junit.Assert.*
import org.junit.Test

class ConsolidatedEvidenceTest {
    private val time = 1_800_000_000_000L
    private val hotel = "org"
    private val property = "p"
    private val full = RoomRevenueCoverage(true, true)
    private val scope = RoomRevenueReadScope(hotel, setOf("p", "q"), setOf("p"), time, time + 100)
    private val properties = listOf("p", "q").map {
        ManagedPropertyEntity(remoteId = it, hotelRemoteId = hotel, propertyName = it)
    }
    private val booking = BookingEntity(remoteId = "b", bookingUuid = "uuid", hotelRemoteId = hotel,
        propertyRemoteId = property, guestName = "Synthetic", checkInMillis = time, checkOutMillis = time + 1000,
        roomRemoteIds = listOf("room"), paid = 9999.0)
    private val payment = BookingPaymentEntity(remoteId = "receipt", hotelRemoteId = hotel,
        bookingRemoteId = "b", amount = 100.0, allocatedStayAmount = 80.0, unappliedAmount = 20.0,
        paymentMillis = time, revision = 1)
    private fun pay(rows: List<BookingPaymentEntity> = listOf(payment), b: BookingEntity = booking,
                    coverage: RoomRevenueCoverage = full) =
        GuestPaymentEvidenceAdapter.project(PaymentEvidenceSnapshot(properties, listOf(b), rows), scope, coverage)

    @Test fun receiptUsesRowsNotPaidCacheAndKeepsUnapplied() {
        val p = pay()
        assertEquals(InrMoney(10000), p.total(EvidenceMeasure.RECORDED_RECEIPT, full))
        assertEquals(InrMoney(2000), p.observations.single().allocation?.unapplied)
        assertEquals(InrMoney.ZERO, p.total(EvidenceMeasure.RECORDED_REFUND, full))
    }
    @Test fun cancellationRetainsRecordedCash() {
        assertEquals(InrMoney(10000), pay(b = booking.copy(bookingStatus = "CANCELLED"))
            .total(EvidenceMeasure.RECORDED_RECEIPT, full))
    }
    @Test fun refundAndCorrectionStaySeparateAndLinkOriginal() {
        val refund = payment.copy(remoteId = "refund", originalPaymentRemoteId = "receipt",
            paymentType = "REFUND", amount = 30.0, allocatedStayAmount = 30.0, unappliedAmount = 0.0, paymentMillis = time + 1)
        val correction = refund.copy(remoteId = "correction", paymentType = "ADJUSTMENT", amount = 70.0,
            allocatedStayAmount = 50.0, unappliedAmount = 20.0, paymentMillis = time + 2)
        val p = pay(listOf(payment, refund, correction))
        assertEquals(InrMoney(3000), p.total(EvidenceMeasure.RECORDED_REFUND, full))
        assertEquals(InrMoney(7000), p.total(EvidenceMeasure.CORRECTION, full))
        assertEquals("receipt", p.observations.last().linkedSources.single().id)
        assertNull(pay(listOf(refund)).total(EvidenceMeasure.RECORDED_REFUND, full))
        assertTrue(SourceIssue.INVALID_REVERSAL in pay(listOf(payment, refund, correction.copy(amount = 71.0))).issues)
    }
    @Test fun initialSeedIsNotNewReceipt() {
        val p = pay(listOf(payment.copy(remoteId = "b_payment_initial_paid", paymentType = "ADVANCE")))
        assertEquals(InrMoney.ZERO, p.total(EvidenceMeasure.RECORDED_RECEIPT, full))
        assertEquals(InrMoney(10000), p.total(EvidenceMeasure.INITIAL_PAID_SEED, full))
    }
    @Test fun missingAllocationsAndFractionalPaiseAreUnresolved() {
        assertTrue(SourceIssue.INVALID_ALLOCATION in pay(listOf(payment.copy(allocatedStayAmount = 0.0))).issues)
        assertTrue(SourceIssue.INVALID_AMOUNT in pay(listOf(payment.copy(amount = 0.30000000000000004))).issues)
        assertNull(pay(listOf(payment.copy(syncState = SyncState.PENDING))).total(EvidenceMeasure.RECORDED_RECEIPT, full))
        assertNull(pay(coverage = RoomRevenueCoverage(false, true)).total(EvidenceMeasure.RECORDED_RECEIPT, full))
    }
    @Test fun foreignDuplicateAndOutsidePeriodDoNotLeak() {
        assertTrue(pay(listOf(payment.copy(hotelRemoteId = "other"))).observations.isEmpty())
        assertTrue(pay(listOf(payment, payment)).observations.isEmpty())
        assertTrue(pay(b = booking.copy(propertyRemoteId = "q")).observations.isEmpty())
        assertTrue(pay(listOf(payment.copy(paymentMillis = time + 100))).observations.isEmpty())
    }
    @Test fun otaHeaderAndPaymentAreOneRecordedEvent() {
        val b = booking.copy(sourceRemoteId = "ota", sourceType = "OTA", expectedPayout = 100.0)
        val row = payment.copy(method = "OTA_SETTLEMENT", allocatedStayAmount = 100.0, unappliedAmount = 0.0)
        val h = OtaHeaderEvidence(hotel, property, "s", "ota", 100.0, 1, time, "CONFIRMED")
        val l = OtaAllocationEvidence(hotel, property, "a", "s", "ota", "b", "receipt", 100.0)
        val raw = PaymentEvidenceSnapshot(properties, listOf(b), listOf(row), listOf(h), listOf(l))
        val p = GuestPaymentEvidenceAdapter.project(raw, scope, full)
        assertEquals(InrMoney(10000), p.total(EvidenceMeasure.OTA_SETTLEMENT_RECEIPT, full))
        assertEquals(InrMoney.ZERO, p.total(EvidenceMeasure.RECORDED_RECEIPT, full))
        assertEquals(InrMoney(10000), p.total(EvidenceMeasure.EXPECTED_OTA_PAYOUT, full))
        assertNull(GuestPaymentEvidenceAdapter.project(raw.copy(settlementAllocations = emptyList()), scope, full)
            .total(EvidenceMeasure.OTA_SETTLEMENT_RECEIPT, full))
        assertNull(GuestPaymentEvidenceAdapter.project(raw.copy(settlementAllocations = listOf(l.copy(amount = 99.0))), scope, full)
            .total(EvidenceMeasure.OTA_SETTLEMENT_RECEIPT, full))
    }
    private val order = FoodOrderEntity(remoteId = "o", hotelRemoteId = hotel, propertyRemoteId = property,
        guestName = "Synthetic", billRemoteId = "invoice", status = FoodOrderStatus.BILLED, orderMillis = time,
        totalAmount = 9999.0)
    private val bill = FoodBillEntity(remoteId = "invoice", hotelRemoteId = hotel, propertyRemoteId = property,
        billNumber = "synthetic-1", roomsIncluded = "", orderRemoteIds = "o", billMillis = time,
        taxableAmount = 100.0, gstAmount = 5.0, grandTotal = 105.0, paymentMode = "Cash")
    private val item = FoodBillItemEntity(remoteId = "item", hotelRemoteId = hotel, billRemoteId = "invoice",
        orderRemoteId = "o", itemName = "Synthetic", taxableAmount = 100.0, gstAmount = 5.0, lineTotal = 105.0)
    private fun invoices() = InvoiceEvidenceSnapshot(properties, listOf(booking), listOf(order), listOf(bill),
        listOf(item), emptyList())
    private fun invoice(raw: InvoiceEvidenceSnapshot = invoices(), coverage: RoomRevenueCoverage = full) =
        InvoiceEvidenceAdapter.project(raw, scope, coverage)
    @Test fun issuedFoodUsesItemNotOrderOrHeaderOrPaymentMode() {
        val p = invoice()
        assertEquals(InrMoney(10500), p.total(EvidenceMeasure.ISSUED_FOOD_COMPONENT, full))
        assertEquals(1, p.observations.size)
        assertEquals(InrMoney(10000), p.observations.single().amounts.taxable)
    }
    @Test fun folioRoomAndFoodAndServiceAreSeparateRepresentations() {
        val id = "b_final_bill_1"
        val o = order.copy(billRemoteId = id, linkedFinalBillId = id, bookingRemoteId = "b",
            foodBillingScope = FoodBillingScope.IN_HOUSE_BOOKING, status = FoodOrderStatus.BILLED_IN_FOLIO)
        val charge = BookingAccountingChargeEntity(remoteId = "c", hotelRemoteId = hotel, bookingRemoteId = "b",
            chargeType = BookingAccountingChargeType.SERVICE_CHARGE, amount = 20.0, description = "Synthetic",
            linkedFinalBillId = id, chargeMillis = time)
        val h = bill.copy(remoteId = id, taxableAmount = 320.0, gstAmount = 5.0, grandTotal = 325.0)
        val food = item.copy(billRemoteId = id)
        val room = item.copy(remoteId = "${id}_stay_line_1", billRemoteId = id, orderRemoteId = "b",
            taxableAmount = 200.0, gstAmount = 0.0, lineTotal = 200.0)
        val service = room.copy(remoteId = "service", orderRemoteId = "c", taxableAmount = 20.0, lineTotal = 20.0)
        val p = invoice(InvoiceEvidenceSnapshot(properties, listOf(booking), listOf(o), listOf(h),
            listOf(food, room, service), listOf(charge)))
        assertEquals(InrMoney(10500), p.total(EvidenceMeasure.ISSUED_FOOD_COMPONENT, full))
        assertEquals(InrMoney(2000), p.total(EvidenceMeasure.ISSUED_SERVICE_COMPONENT, full))
        assertNull(p.total(EvidenceMeasure.ROOM_INVOICE_REPRESENTATION, full))
        assertEquals(InrMoney.ZERO, p.total(EvidenceMeasure.STORED_SERVICE_CHARGE, full))
    }
    @Test fun missingWrongAndDuplicateInvoiceLinksFailClosed() {
        val raw = invoices()
        assertNull(invoice(raw.copy(orders = emptyList())).total(EvidenceMeasure.ISSUED_FOOD_COMPONENT, full))
        assertNull(invoice(raw.copy(items = listOf(item.copy(lineTotal = 104.0)))).total(EvidenceMeasure.ISSUED_FOOD_COMPONENT, full))
        assertTrue(invoice(raw.copy(bills = listOf(bill, bill.copy(remoteId = "duplicate")))).observations.isEmpty())
        assertNull(invoice(raw.copy(orders = listOf(order.copy(propertyRemoteId = "q")))).total(EvidenceMeasure.ISSUED_FOOD_COMPONENT, full))
    }
    @Test fun unbilledDamageDiscountAndServiceAreNotIssuedRevenue() {
        val charges = listOf("SERVICE_CHARGE", "DAMAGE_CHARGE", "DISCOUNT").map {
            BookingAccountingChargeEntity(remoteId = it, hotelRemoteId = hotel, bookingRemoteId = "b",
                chargeType = it, amount = 50.0, description = "Synthetic", chargeMillis = time)
        }
        val p = invoice(invoices().copy(charges = charges))
        assertEquals(InrMoney(5000), p.total(EvidenceMeasure.STORED_DAMAGE_CHARGE, full))
        assertEquals(InrMoney(5000), p.total(EvidenceMeasure.STORED_DISCOUNT, full))
        assertEquals(InrMoney.ZERO, p.total(EvidenceMeasure.ISSUED_DAMAGE_COMPONENT, full))
    }
    @Test fun cancelledBillNotRevenueAndPendingOrForeignNotConfirmed() {
        val raw = invoices()
        assertTrue(invoice(raw.copy(bills = listOf(bill.copy(status = FoodBillStatus.CANCELLED)))).observations.isEmpty())
        assertNull(invoice(raw.copy(items = listOf(item.copy(syncState = SyncState.FAILED)))).total(EvidenceMeasure.ISSUED_FOOD_COMPONENT, full))
        assertTrue(invoice(raw.copy(items = listOf(item.copy(hotelRemoteId = "foreign")))).observations.isEmpty())
    }
    @Test fun repositoryPageRequiresBoundedAuthorizedScopeAndUniqueSources() {
        val req = FinancialReadRequest(scope, 10, time + 100)
        val fact = pay().observations.single()
        FinancialEvidencePage(req, listOf(fact), "snapshot", null, full, emptySet())
        assertThrows(IllegalArgumentException::class.java) {
            FinancialEvidencePage(req, listOf(fact, fact), "snapshot", null, full, emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) {
            FinancialEvidencePage(req, listOf(fact.copy(scope = FinancialScope(hotel, "q"))), "snapshot", null, full, emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) { FinancialReadRequest(scope, 0, time + 100) }
        assertThrows(IllegalArgumentException::class.java) {
            FinancialEvidencePage(req, listOf(fact), "snapshot", "next", full, emptySet())
        }
    }
    @Test fun unsupportedMeasuresAndMissingLegacyReceiptNeverConfirmZero() {
        assertNull(invoice().total(EvidenceMeasure.RECORDED_RECEIPT, full))
        assertNull(pay().total(EvidenceMeasure.ISSUED_FOOD_COMPONENT, full))
        assertNull(pay(emptyList()).total(EvidenceMeasure.RECORDED_RECEIPT, full))
    }
    @Test fun distinctRevisionsOfSameSourceAreNotTwoReceipts() {
        val p = pay()
        val fact = p.observations.single()
        val changed = fact.copy(source = fact.source.copy(revision = fact.source.revision + 1))
        assertNull(p.copy(observations = listOf(fact, changed)).total(EvidenceMeasure.RECORDED_RECEIPT, full))
        assertThrows(IllegalArgumentException::class.java) {
            FinancialEvidencePage(FinancialReadRequest(scope, 10, time + 100), listOf(fact, changed),
                "snapshot", null, full, emptySet())
        }
    }
    @Test fun twoItemsForSameServiceChargeCannotBothCount() {
        val id = "b_final_bill_1"
        val charge = BookingAccountingChargeEntity(remoteId = "c", hotelRemoteId = hotel, bookingRemoteId = "b",
            chargeType = BookingAccountingChargeType.SERVICE_CHARGE, amount = 20.0, description = "Synthetic",
            linkedFinalBillId = id, chargeMillis = time)
        val h = bill.copy(remoteId = id, orderRemoteIds = "", taxableAmount = 40.0, gstAmount = 0.0, grandTotal = 40.0)
        val line = item.copy(remoteId = "service-1", billRemoteId = id, orderRemoteId = "c",
            taxableAmount = 20.0, gstAmount = 0.0, lineTotal = 20.0)
        val p = invoice(InvoiceEvidenceSnapshot(properties, listOf(booking), emptyList(), listOf(h),
            listOf(line, line.copy(remoteId = "service-2")), listOf(charge)))
        assertTrue(SourceIssue.DUPLICATE_ID in p.issues)
        assertNull(p.total(EvidenceMeasure.ISSUED_SERVICE_COMPONENT, full))
    }
    @Test fun totalsRejectOverflowAndIncompleteZero() {
        val fact = pay().observations.single()
        val big = fact.copy(amounts = SourceAmounts(InrMoney(InrMoney.MAX_SAFE_PAISE)))
        val projection = SourceProjection(listOf(big, big.copy(source = SourceRef("bookingPayment", "other", 1))), emptySet(), setOf(EvidenceMeasure.RECORDED_RECEIPT))
        assertNull(projection.total(EvidenceMeasure.RECORDED_RECEIPT, full))
        assertNull(SourceProjection(emptyList(), emptySet(), setOf(EvidenceMeasure.RECORDED_RECEIPT)).total(EvidenceMeasure.RECORDED_RECEIPT, RoomRevenueCoverage(false, true)))
    }
}
