package com.example.bookingregister.vendor

import com.example.bookingregister.catalogue.Activation
import com.example.bookingregister.catalogue.CataloguePolicy
import com.example.bookingregister.catalogue.CatalogueScope
import com.example.bookingregister.catalogue.CatalogueSeed
import com.example.bookingregister.catalogue.ScopedCatalogueSettings
import com.example.bookingregister.finance.core.FinanceWireContract
import java.text.Normalizer
import java.util.Locale

internal enum class VendorGstStatus { UNKNOWN, UNREGISTERED, REGISTERED }

internal data class VendorKey(val scope: CatalogueScope, val id: String) {
    init {
        FinanceWireContract.id(id)
        require(Regex("vendor_[a-z0-9][a-z0-9_-]{0,79}").matches(id)) { "Invalid vendor ID" }
    }
}

/** Reference metadata only. Financial facts and restricted opening drafts are separate. */
internal data class VendorProfile(
    val name: String,
    val contactPerson: String = "",
    val mobile: String = "",
    val alternateMobile: String = "",
    val email: String = "",
    val address: String = "",
    val state: String = "",
    val gstStatus: VendorGstStatus = VendorGstStatus.UNKNOWN,
    val gstin: String = "",
    val pan: String = "",
    val creditDays: Int? = null,
    val notes: String = "",
    val typeCodes: Set<String> = emptySet()
) {
    override fun toString(): String = "VendorProfile(redacted)"
}

internal object VendorPolicy {
    private val panShape = Regex("[A-Z]{5}[0-9]{4}[A-Z]")
    private val gstShape = Regex("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][0-9A-Z]Z[0-9A-Z]")
    private val phoneShape = Regex("\\+?[0-9() -]+")
    private val emailShape = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")

    private fun text(value: String, max: Int, required: Boolean = false): String {
        require(value.length <= max && value == value.trim() &&
            value.none { Character.isISOControl(it) } && (!required || value.isNotBlank())) {
            "Invalid vendor text"
        }
        return value
    }

    fun normalizedName(value: String): String =
        Normalizer.normalize(value,Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace(Regex("[\\s\\p{Z}]+")," ").trim()

    fun phoneKey(value: String): String {
        if (value.isEmpty()) return ""
        text(value,32)
        require(phoneShape.matches(value)) { "Invalid phone format" }
        return value.filter { it in '0'..'9' }.also {
            require(it.length in 7..15) { "Invalid phone length" }
        }
    }

    fun metadata(profile: VendorProfile) {
        text(profile.name,100,true)
        require(normalizedName(profile.name).isNotBlank())
        text(profile.contactPerson,100)
        phoneKey(profile.mobile)
        phoneKey(profile.alternateMobile)
        text(profile.email,254)
        require(profile.email.isEmpty() || emailShape.matches(profile.email)) { "Invalid email format" }
        text(profile.address,500)
        text(profile.state,100)
        text(profile.notes,500)
        require(profile.creditDays == null || profile.creditDays in 0..3650)
        require(profile.pan.isEmpty() || panShape.matches(profile.pan)) { "Invalid PAN format" }
        when (profile.gstStatus) {
            VendorGstStatus.REGISTERED -> require(gstShape.matches(profile.gstin)) { "Registered vendor needs a GSTIN" }
            else -> require(profile.gstin.isEmpty()) { "GST registration status must be resolved" }
        }
        require(profile.pan.isEmpty() || profile.gstin.isEmpty() ||
            profile.gstin.substring(2,12) == profile.pan) { "GSTIN and PAN do not match" }
        require(profile.typeCodes.size <= 175)
    }

    /** Assignment is deliberately distinct from ordinary transaction visibility. */
    fun assignable(seed: CatalogueSeed, scope: CatalogueScope, settings: ScopedCatalogueSettings, code: String): Boolean {
        require(scope == settings.scope) { "Catalogue scope mismatch" }
        val (category, _) = seed.typesByCode[code] ?: return false
        return category.code != "HC01" &&
            CataloguePolicy.active(settings.categories[category.code] ?: Activation.DEFAULT,category.visibleByDefault) &&
            CataloguePolicy.effectiveType(seed,code,settings).activation != Activation.OFF
    }

    fun validateAssignments(seed: CatalogueSeed, key: VendorKey, settings: ScopedCatalogueSettings,
                            next: Set<String>, previous: Set<String> = emptySet()) {
        require(key.scope == settings.scope) { "Catalogue scope mismatch" }
        require(next.size <= 175 && next.all { seed.typesByCode[it]?.first?.code?.let { c -> c != "HC01" } == true })
        require((next - previous).all { assignable(seed,key.scope,settings,it) }) { "Expense type unavailable" }
    }

    fun selectable(seed: CatalogueSeed, key: VendorKey, settings: ScopedCatalogueSettings,
                   profile: VendorProfile, archived: Boolean, code: String): Boolean {
        require(key.scope == settings.scope) { "Catalogue scope mismatch" }
        return !archived && code in profile.typeCodes && code in seed.typesByCode &&
            CataloguePolicy.selectable(seed,code,settings)
    }

    /** Duplicate detection is a review prompt, not identity equivalence. */
    fun duplicate(a: VendorProfile,b: VendorProfile): Boolean {
        val phones = setOf(phoneKey(a.mobile),phoneKey(a.alternateMobile)) - ""
        val other = setOf(phoneKey(b.mobile),phoneKey(b.alternateMobile)) - ""
        return normalizedName(a.name) == normalizedName(b.name) ||
            phones.intersect(other).isNotEmpty() ||
            (a.gstin.isNotEmpty() && a.gstin == b.gstin)
    }

    fun auditReason(reason: String, creating: Boolean): String =
        text(reason,300,!creating).also { require(creating || it.length >= 5) }
}
