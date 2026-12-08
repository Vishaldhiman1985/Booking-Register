package com.example.bookingregister.vendor

import com.example.bookingregister.catalogue.CatalogueScope
import com.example.bookingregister.catalogue.CatalogueSeed
import com.example.bookingregister.catalogue.ScopedCatalogueSettings
import com.example.bookingregister.finance.core.FinanceWireContract
import java.util.Collections

internal data class VendorRecord(
    val key: VendorKey, val revision: Long, val profile: VendorProfile, val archived: Boolean
)
internal data class VendorDuplicate(val key: VendorKey, val revision: Long, val archived: Boolean)
internal data class VendorDuplicateReview(val candidates: Set<VendorDuplicate>, val reason: String)
internal sealed interface VendorMutation {
    data class Save(val profile: VendorProfile, val review: VendorDuplicateReview? = null) : VendorMutation
    data class Archive(val archived: Boolean) : VendorMutation
}
internal data class VendorRevision(
    val record: VendorRecord, val operationId: String, val reason: String,
    val duplicateReview: VendorDuplicateReview?
) {
    override fun toString() = "VendorRevision(redacted)"
}
internal enum class VendorArchiveDependency { CLEAR, ACTIVE_AGREEMENT, UNKNOWN }
internal enum class VendorVisibility { ACTIVE, ARCHIVED, ALL }
internal data class VendorPage(val rows: List<VendorRecord>, val nextAfterId: String?)
internal data class VendorHistoryPage(val rows: List<VendorRevision>, val nextAfterRevision: Long?)

/**
 * Synthetic process-local repository only. The allowed fixture scopes are not real authorization.
 * No disk, network, ledger, or current hotel data. Calls serialize preview writes and exact replay.
 */
internal class VendorPreviewRepository(
    private val seed: CatalogueSeed,
    fixtureScopes: Set<CatalogueScope>,
    private val catalogue: (CatalogueScope) -> ScopedCatalogueSettings = { ScopedCatalogueSettings(it) },
    private val archiveDependency: (VendorKey) -> VendorArchiveDependency = { VendorArchiveDependency.UNKNOWN },
    private val classificationRemoval: (VendorKey, Set<String>) -> Boolean = { key, _ -> archiveDependency(key) == VendorArchiveDependency.CLEAR }
) {
    private val scopes = fixtureScopes.toSet()
    private val current = mutableMapOf<VendorKey,VendorRecord>()
    private val revisions = mutableMapOf<VendorKey,MutableList<VendorRevision>>()
    private data class Operation(val key: VendorKey, val expected: Long, val reason: String,
        val mutation: VendorMutation, val result: VendorRevision)
    private val operations = mutableMapOf<Pair<String,String>,Operation>()

    init {
        require(scopes.isNotEmpty() && scopes.all {
            it.organizationId.startsWith("demo-") && it.propertyId.startsWith("demo-")
        }) { "Synthetic fixture scopes only" }
    }
    private fun checkScope(scope: CatalogueScope) {
        require(scope in scopes) { "Unknown preview scope" }
    }
    private fun <T> frozen(values: Set<T>): Set<T> =
        Collections.unmodifiableSet(LinkedHashSet(values))
    private fun copyMutation(value: VendorMutation): VendorMutation = when(value) {
        is VendorMutation.Save -> value.copy(profile=value.profile.copy(typeCodes=frozen(value.profile.typeCodes)),
            review=value.review?.let { it.copy(candidates=frozen(it.candidates)) })
        is VendorMutation.Archive -> value
    }

    @Synchronized fun get(key: VendorKey): VendorRecord? {
        checkScope(key.scope)
        return current[key]
    }
    @Synchronized fun duplicates(key: VendorKey, profile: VendorProfile): Set<VendorDuplicate> {
        checkScope(key.scope)
        VendorPolicy.metadata(profile)
        return current.values.asSequence().filter {
            it.key.scope == key.scope && it.key != key && VendorPolicy.duplicate(it.profile,profile)
        }.map { VendorDuplicate(it.key,it.revision,it.archived) }.toSet()
    }

    @Synchronized fun save(key: VendorKey, operationId: String, expectedRevision: Long,
                           reason: String, mutation: VendorMutation): VendorRevision {
        checkScope(key.scope)
        FinanceWireContract.id(operationId)
        require(expectedRevision in 0 until 9_007_199_254_740_991L)
        val change = copyMutation(mutation)
        VendorPolicy.auditReason(reason,expectedRevision == 0L)
        val opKey = key.scope.organizationId to operationId
        operations[opKey]?.let {
            require(it.key == key && it.expected == expectedRevision && it.reason == reason &&
                it.mutation == change) { "Operation already used with different payload" }
            return it.result
        }
        val old = current[key]
        require((old?.revision ?: 0L) == expectedRevision) { "Vendor revision changed" }
        val next: VendorRecord
        val review: VendorDuplicateReview?
        when (change) {
            is VendorMutation.Save -> {
                require(old?.archived != true) { "Restore archived vendor before editing" }
                VendorPolicy.metadata(change.profile)
                VendorPolicy.validateAssignments(seed,key,catalogue(key.scope),change.profile.typeCodes,
                    old?.profile?.typeCodes.orEmpty())
                val removed = old?.profile?.typeCodes.orEmpty() - change.profile.typeCodes
                require(removed.isEmpty() || classificationRemoval(key,removed)) {
                    "Close dependent recurring agreements before removing classifications"
                }
                val matches = duplicates(key,change.profile)
                review = change.review
                require(if (matches.isEmpty()) review == null else review != null && review.candidates == matches) {
                    "Review current duplicate candidates before saving"
                }
                review?.let { VendorPolicy.auditReason(it.reason,false) }
                next = VendorRecord(key,expectedRevision+1,change.profile,false)
            }
            is VendorMutation.Archive -> {
                require(old != null && old.archived != change.archived) { "Invalid vendor status transition" }
                if (change.archived) require(archiveDependency(key) == VendorArchiveDependency.CLEAR) {
                    "Check active recurring agreements before archiving"
                }
                review = null
                next = old.copy(revision=expectedRevision+1,archived=change.archived)
            }
        }
        val result = VendorRevision(next,operationId,reason.ifEmpty { "Create vendor" },review)
        current[key] = next
        revisions.getOrPut(key) { mutableListOf() }.add(result)
        operations[opKey] = Operation(key,expectedRevision,reason,change,result)
        return result
    }

    /** Bounded returned page, not a production indexed query. No cross-page snapshot guarantee. */
    @Synchronized fun page(scope: CatalogueScope, query: String = "",
                          visibility: VendorVisibility = VendorVisibility.ACTIVE,
                          typeCode: String? = null, afterId: String? = null, limit: Int = 50): VendorPage {
        checkScope(scope)
        require(query.length <= 100 && limit in 1..100)
        require(typeCode == null || typeCode in seed.typesByCode)
        afterId?.let { VendorKey(scope,it) }
        val needle = VendorPolicy.normalizedName(query)
        val phoneNeedle = if (query.matches(Regex("[+0-9() -]+"))) query.filter { it in '0'..'9' } else ""
        val rows = current.values.asSequence().filter {
            it.key.scope == scope && (afterId == null || it.key.id > afterId) &&
                (visibility == VendorVisibility.ALL || it.archived == (visibility == VendorVisibility.ARCHIVED)) &&
                (typeCode == null || typeCode in it.profile.typeCodes)
        }.filter {
            val p = it.profile
            needle.isEmpty() || VendorPolicy.normalizedName(p.name).contains(needle) ||
                p.gstin.lowercase(java.util.Locale.ROOT).contains(needle) ||
                (phoneNeedle.isNotEmpty() && listOf(p.mobile,p.alternateMobile).any { phone ->
                    VendorPolicy.phoneKey(phone).contains(phoneNeedle)
                })
        }.sortedBy { it.key.id }.take(limit+1).toList()
        val visible = rows.take(limit)
        return VendorPage(visible,if (rows.size > limit) visible.last().key.id else null)
    }

    @Synchronized fun history(key: VendorKey, afterRevision: Long = 0, limit: Int = 50): VendorHistoryPage {
        checkScope(key.scope)
        require(afterRevision >= 0 && limit in 1..100)
        val rows = revisions[key].orEmpty().asSequence().filter { it.record.revision > afterRevision }
            .take(limit+1).toList()
        val visible = rows.take(limit)
        return VendorHistoryPage(visible,if (rows.size > limit) visible.last().record.revision else null)
    }
}
