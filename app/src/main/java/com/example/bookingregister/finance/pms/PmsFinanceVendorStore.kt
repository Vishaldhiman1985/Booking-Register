package com.example.bookingregister.finance.pms

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import kotlinx.coroutines.tasks.await

/** First typed collection on the native Finance sync foundation.
 * Firestore is authoritative; server acknowledgement is required for creation.
 * No SharedPreferences ledger and no duplicate booking/account database. */
internal class PmsFinanceVendorStore(
    private val hotelId: String,
    private val uid: String,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    init {
        check(firestore.app.options.projectId == "booking-register-staging")
        require(hotelId.isNotBlank() && '/' !in hotelId)
    }

    data class Vendor(val id: String, val name: String)
    data class State(val vendors: List<Vendor>, val confirmed: Boolean, val error: Boolean = false)

    private fun collection(propertyKey: String) = firestore.collection("hotels")
        .document(hotelId).collection("financeProperties").document(propertyKey).collection("vendors")

    fun observe(propertyKey: String, onChange: (State) -> Unit): ListenerRegistration {
        check(auth.currentUser?.uid == uid)
        return collection(propertyKey).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            // Do not reveal persistent Firestore cache from another session or
            // represent an offline snapshot as a confirmed empty directory.
            if (auth.currentUser?.uid != uid || error != null || snapshot == null) {
                onChange(State(emptyList(), false, true))
            } else if (snapshot.metadata.isFromCache || snapshot.metadata.hasPendingWrites()) {
                onChange(State(emptyList(), false))
            } else {
                val records = snapshot.documents.mapNotNull { doc ->
                    val name = doc.getString("name")
                    if (doc.getString("hotelRemoteId") != hotelId ||
                        doc.getString("propertyKey") != propertyKey || name.isNullOrBlank()) null
                    else Vendor(doc.id, name)
                }.sortedBy { it.name.lowercase() }
                onChange(State(records, true))
            }
        }
    }

    suspend fun create(propertyKey: String, id: String, name: String) {
        check(auth.currentUser?.uid == uid)
        val displayName = name.trim()
        require(displayName.length in 1..120)
        require(id.matches(Regex("[a-f0-9-]{36}")))
        val reference = collection(propertyKey).document(id)
        // Online transaction; retries use the same immutable ID, never overwrite
        // a vendor. No pending offline writes can leak into a different session.
        firestore.runTransaction { transaction ->
            check(auth.currentUser?.uid == uid)
            val existing = transaction.get(reference)
            if (existing.exists()) {
                check(existing.getString("name") == displayName &&
                    existing.getString("createdByUid") == uid &&
                    existing.getString("propertyKey") == propertyKey &&
                    existing.getString("hotelRemoteId") == hotelId)
            } else {
                transaction.set(reference, mapOf(
                    "hotelRemoteId" to hotelId,
                    "propertyKey" to propertyKey,
                    "name" to displayName,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "createdByUid" to uid,
                    "revision" to 1L
                ))
            }
            Unit
        }.await()
    }
}
