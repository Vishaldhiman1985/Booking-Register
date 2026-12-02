package com.example.bookingregister.finance.pms

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Date

/** Single property-scoped Firestore store. Bills are expenses; payments are cash movements,
 * never additional expenses. Atomic transactions keep the bill's paid total and statement in sync. */
internal class PmsFinanceStore(
    private val hotelId: String,
    private val propertyKey: String,
    private val uid: String,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    init {
        check(firestore.app.options.projectId == "booking-register-staging")
        require(hotelId.isNotBlank() && '/' !in hotelId && propertyKey.isNotBlank() && '/' !in propertyKey)
    }
    private val property = firestore.collection("hotels").document(hotelId)
        .collection("financeProperties").document(propertyKey)
    private val vendors = property.collection("vendors")
    private val bills = property.collection("bills")
    private val payments = property.collection("payments")
    private val advances=property.collection("vendorAdvances")
    private fun checkSession() = check(auth.currentUser?.uid == uid) { "Sign in again" }
    private fun base() = mapOf("hotelRemoteId" to hotelId, "propertyKey" to propertyKey)
    private fun timestamp(date: LocalDate) = Timestamp(Date.from(date.atStartOfDay().toInstant(ZoneOffset.UTC)))
    private fun date(doc: DocumentSnapshot) = requireNotNull(doc.getTimestamp("date")).toDate().toInstant()
        .atOffset(ZoneOffset.UTC).toLocalDate()
    private fun scope(doc: DocumentSnapshot) {
        check(doc.getString("hotelRemoteId") == hotelId && doc.getString("propertyKey") == propertyKey)
    }
    private fun vendor(doc: DocumentSnapshot): PmsVendor {
        scope(doc)
        return PmsVendor(doc.id, requireNotNull(doc.getString("name")), doc.getString("phone").orEmpty(),
            (doc.get("typeCodes") as? List<*>)?.map { it as String }?.toSet().orEmpty(),
            doc.getBoolean("archived") ?: false, requireNotNull(doc.getLong("revision")))
    }
    private fun bill(doc: DocumentSnapshot): PmsBill {
        scope(doc)
        return PmsBill(doc.id, requireNotNull(doc.getString("vendorId")), requireNotNull(doc.getString("vendorName")),
            requireNotNull(doc.getString("categoryCode")), requireNotNull(doc.getString("typeCode")),
            requireNotNull(doc.getString("department")), requireNotNull(doc.getLong("amountPaise")),
            requireNotNull(doc.getLong("paidPaise")), date(doc), requireNotNull(doc.getBoolean("gstBill")),
            doc.getString("notes").orEmpty(), requireNotNull(doc.getBoolean("stockPending")),requireNotNull(doc.getLong("revision")))
    }
    private fun payment(doc: DocumentSnapshot): PmsPayment {
        scope(doc)
        return PmsPayment(doc.id, requireNotNull(doc.getString("billId")), requireNotNull(doc.getString("vendorId")),
            requireNotNull(doc.getLong("amountPaise")), date(doc), requireNotNull(doc.getString("method")),
            doc.getString("reference").orEmpty(),doc.getString("groupId"),doc.getLong("groupAmount"),doc.getString("advanceId"),doc.getTimestamp("reversedOn")?.toDate()?.toInstant()?.atZone(java.time.ZoneOffset.UTC)?.toLocalDate(),doc.getString("reversalReason").orEmpty())
    }

    private fun advance(doc:DocumentSnapshot):PmsVendorAdvance {
        scope(doc)
        return PmsVendorAdvance(doc.id,requireNotNull(doc.getString("vendorId")),requireNotNull(doc.getLong("amountPaise")),
            requireNotNull(doc.getLong("allocatedPaise")),date(doc),requireNotNull(doc.getString("method")),doc.getString("reference").orEmpty(),doc.getTimestamp("reversedOn")?.toDate()?.toInstant()?.atZone(java.time.ZoneOffset.UTC)?.toLocalDate(),doc.getString("reversalReason").orEmpty())
    }

    fun observe(onChange: (PmsLedgerSnapshot?, Boolean) -> Unit): List<ListenerRegistration> {
        checkSession()
        var a: List<PmsVendor>? = null
        var b: List<PmsBill>? = null
        var c: List<PmsPayment>? = null
        var d: List<PmsVendorAdvance>? = null
        var failed = false
        fun publish() {
            if (auth.currentUser?.uid != uid || failed) { onChange(null, true); return }
            val snapshot = PmsLedgerSnapshot(a ?: return onChange(null, false),
                b ?: return onChange(null, false), c ?: return onChange(null, false), d ?: return onChange(null,false))
            onChange(snapshot.takeIf { runCatching { it.reconciles() }.getOrDefault(false) }, false)
        }
        return listOf(
            vendors.addSnapshotListener(MetadataChanges.INCLUDE) { s, e ->
                if (e != null) failed = true
                a = try {
                    if (s == null || s.metadata.isFromCache || s.metadata.hasPendingWrites()) null
                    else s.documents.map(::vendor).sortedBy { it.name.lowercase() }
                } catch (_: Exception) { failed = true; null }
                publish()
            },
            bills.addSnapshotListener(MetadataChanges.INCLUDE) { s, e ->
                if (e != null) failed = true
                b = try {
                    if (s == null || s.metadata.isFromCache || s.metadata.hasPendingWrites()) null
                    else s.documents.filter{it.getBoolean("discarded")!=true}.map(::bill)
                } catch (_: Exception) { failed = true; null }
                publish()
            },
            payments.addSnapshotListener(MetadataChanges.INCLUDE) { s, e ->
                if (e != null) failed = true
                c = try {
                    if (s == null || s.metadata.isFromCache || s.metadata.hasPendingWrites()) null
                    else s.documents.map(::payment)
                } catch (_: Exception) { failed = true; null }
                publish()
            },
            advances.addSnapshotListener(MetadataChanges.INCLUDE) { s,e ->
                if(e!=null)failed=true
                d=try {
                    if(s==null||s.metadata.isFromCache||s.metadata.hasPendingWrites())null else s.documents.map(::advance)
                }catch(_:Exception){failed=true;null}
                publish()
            }
        )
    }

    /** Server-only new purchase states; order and stock invalidation listeners are property scoped. */
    fun observePurchasing(onOrders:(List<PmsPurchaseOrder>?,Boolean)->Unit,onStockRevision:(Long)->Unit):List<ListenerRegistration> {
        checkSession()
        return listOf(
            property.collection("orders").addSnapshotListener(MetadataChanges.INCLUDE) { snap,error ->
                if(auth.currentUser?.uid!=uid||error!=null) onOrders(null,true)
                else if(snap==null||snap.metadata.isFromCache||snap.metadata.hasPendingWrites()) onOrders(null,false)
                else try {
                    onOrders(snap.documents.map { doc -> scope(doc); PmsPurchaseDecode.order(doc.id,requireNotNull(doc.data)) }
                        .sortedByDescending { it.serial },false)
                } catch(_:Exception) { onOrders(null,true) }
            },
            property.collection("stockControl").document("main").addSnapshotListener(MetadataChanges.INCLUDE) { snap,error ->
                if(auth.currentUser?.uid==uid&&error==null&&snap!=null&&!snap.metadata.isFromCache)
                    onStockRevision(snap.getLong("revision") ?: 0L)
            }
        )
    }

    suspend fun purchase(action:String,operationId:String?,fields:Map<String,Any?>):Any? {
        checkSession()
        val call=mapOf("hotelId" to hotelId,"propertyKey" to propertyKey,"action" to action) +
            (if(operationId==null) emptyMap() else mapOf("operationId" to operationId)) + fields
        return FirebaseFunctions.getInstance("asia-south1").getHttpsCallable("pmsFinancePurchaseServer").call(call).await().data
    }

    suspend fun people(action:String,operationId:String?,fields:Map<String,Any?> = emptyMap()):Any? {
        checkSession()
        val call=mapOf("hotelId" to hotelId,"propertyKey" to propertyKey,"action" to action) +
            (if(operationId==null) emptyMap() else mapOf("operationId" to operationId)) + fields
        return FirebaseFunctions.getInstance("asia-south1").getHttpsCallable("pmsFinancePeopleServer").call(call).await().data
    }

    suspend fun saveVendor(id: String, previous: PmsVendor?, name: String, phone: String,
                           types: Set<String>, archived: Boolean, reason: String) {
        checkSession()
        require(name.trim().length in 1..120 && phone.trim().length <= 40 && types.isNotEmpty())
        require(previous == null && !archived || previous != null && reason.trim().length in 5..240)
        val ref = vendors.document(id)
        firestore.runTransaction { tx ->
            checkSession()
            val existing = tx.get(ref)
            val revision = (previous?.revision ?: 0L) + 1L
            val fields = base() + mapOf(
                "name" to name.trim(), "phone" to phone.trim(), "typeCodes" to types.sorted(),
                "archived" to archived, "revision" to revision, "updatedAt" to FieldValue.serverTimestamp(),
                "updatedByUid" to uid, "changeReason" to reason.trim()
            )
            if (existing.exists()) {
                val old = vendor(existing)
                if (old.revision == revision && old.name == name.trim() && old.phone == phone.trim() &&
                    old.typeCodes == types && old.archived == archived) {
                    // Acknowledgement retry of the same immutable revision.
                } else {
                    check(previous != null && old.revision == previous.revision) { "Vendor changed on another device. Refresh." }
                    tx.update(ref, fields)
                }
            } else {
                check(previous == null) { "Vendor no longer exists" }
                tx.set(ref, fields + mapOf("createdAt" to FieldValue.serverTimestamp(), "createdByUid" to uid))
            }
            Unit
        }.await()
    }

    suspend fun createBill(id: String, selected: PmsBill, method: String, reference: String) {
        checkSession()
        require(selected.amount in 1..MAX_BILL_PAISE && selected.paid in 0..selected.amount)
        require(selected.vendorId != RANDOM_PURCHASE || selected.paid == selected.amount)
        require(selected.date <= LocalDate.now() && selected.date.year >= 2020)
        require(method in PmsFinanceLedger.methods && reference.length <= 240 && selected.notes.length <= 500)
        // Stockable bills use the same server transaction lock as month approval.
        if(selected.stockPending){
            purchase("CREATE_STOCK_BILL",id,mapOf("bill" to mapOf(
                "vendorId" to selected.vendorId,"vendorName" to selected.vendorName,
                "categoryCode" to selected.categoryCode,"typeCode" to selected.typeCode,
                "department" to selected.department,"amount" to selected.amount,"paid" to selected.paid,
                "date" to selected.date.toString(),"gst" to selected.gstBill,"notes" to selected.notes,"method" to method,"reference" to reference
            )))
            return
        }
        val ref = bills.document(id)
        firestore.runTransaction { tx ->
            checkSession()
            val existing = tx.get(ref)
            if (existing.exists()) {
                val prior = bill(existing)
                check(prior.copy(paid = selected.paid,revision=selected.revision) == selected.copy(id = id) && prior.paid >= selected.paid) {
                    "Expense ID already used"
                }
                return@runTransaction Unit
            }
            if (selected.vendorId != RANDOM_PURCHASE) {
                val supplier = vendor(tx.get(vendors.document(selected.vendorId)))
                check(!supplier.archived && selected.typeCode in supplier.typeCodes && supplier.name == selected.vendorName) {
                    "Vendor changed. Refresh."
                }
            }
            val initialId = if (selected.paid > 0L) id else ""
            tx.set(ref, base() + mapOf(
                "vendorId" to selected.vendorId, "vendorName" to selected.vendorName,
                "categoryCode" to selected.categoryCode, "typeCode" to selected.typeCode,
                "department" to selected.department, "amountPaise" to selected.amount, "paidPaise" to selected.paid,
                "date" to timestamp(selected.date), "gstBill" to selected.gstBill, "notes" to selected.notes,
                "stockPending" to selected.stockPending, "lastPaymentId" to initialId, "revision" to 1L,
                "createdAt" to FieldValue.serverTimestamp(), "createdByUid" to uid,
                "updatedAt" to FieldValue.serverTimestamp(), "updatedByUid" to uid
            ))
            if (initialId.isNotEmpty()) tx.set(payments.document(initialId),
                paymentFields(id, selected.vendorId, selected.paid, selected.date, method, reference))
            Unit
        }.await()
    }

    private fun paymentFields(billId: String, vendorId: String, amount: Long, date: LocalDate,
                              method: String, reference: String) = base() + mapOf(
        "billId" to billId, "vendorId" to vendorId, "amountPaise" to amount,
        "date" to timestamp(date), "method" to method, "reference" to reference,
        "createdAt" to FieldValue.serverTimestamp(), "createdByUid" to uid
    )

    suspend fun payBill(id: String, billId: String, amount: Long, date: LocalDate, method: String, reference: String) {
        checkSession()
        require(amount in 1..MAX_BILL_PAISE && date <= LocalDate.now() && method in PmsFinanceLedger.methods)
        require(reference.length <= 240)
        val paymentRef = payments.document(id)
        val billRef = bills.document(billId)
        firestore.runTransaction { tx ->
            checkSession()
            val current = tx.get(billRef)
            val prior = tx.get(paymentRef)
            if (prior.exists()) {
                check(payment(prior) == PmsPayment(id, billId, bill(current).vendorId, amount, date, method, reference))
                return@runTransaction Unit
            }
            val selected = bill(current)
            check(selected.vendorId != RANDOM_PURCHASE && amount <= selected.due && date >= selected.date) {
                "Payment exceeds outstanding or predates bill"
            }
            tx.update(billRef, mapOf(
                "paidPaise" to Math.addExact(selected.paid, amount), "lastPaymentId" to id,
                "revision" to Math.addExact(requireNotNull(current.getLong("revision")), 1L),
                "updatedAt" to FieldValue.serverTimestamp(), "updatedByUid" to uid
            ))
            tx.set(paymentRef, paymentFields(billId, selected.vendorId, amount, date, method, reference))
            Unit
        }.await()
    }
}
