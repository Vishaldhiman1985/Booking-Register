package com.example.bookingregister.finance.core

/** Generic accounting primitives; no chart of accounts or recognition policy is selected here. */
internal enum class PostingSide { DEBIT, CREDIT }

internal data class PostingLine(
    val accountId: String,
    val side: PostingSide,
    val amount: InrMoney
) {
    init {
        requireId(accountId)
        require(amount > InrMoney.ZERO)
    }

    fun opposite() = copy(side = if (side == PostingSide.DEBIT) PostingSide.CREDIT else PostingSide.DEBIT)
}

internal data class FinancialPosting(
    val id: FinancialEventId,
    val operationId: String,
    val dates: FinancialDates,
    val policyVersion: String,
    val actorId: String,
    val lines: List<PostingLine>,
    val evidence: FinancialEvidence,
    val reverses: FinancialEventId? = null,
    val reason: String? = null
) {
    init {
        requireId(operationId)
        requireId(policyVersion)
        requireId(actorId)
    }
}

/**
 * In-memory invariant checker for synthetic, already-classified postings.
 * Not persistence, an authenticated server, or an actual posting endpoint.
 * A reversal here is full and exact; partial corrections require a later policy.
 */
internal object PostingInvariants {
    private fun validate(posting: FinancialPosting) {
        require(posting.evidence == FinancialEvidence.CONFIRMED) { "Posting is not confirmed" }
        val debits = InrMoney.sum(posting.lines.filter { it.side == PostingSide.DEBIT }.map { it.amount })
        val credits = InrMoney.sum(posting.lines.filter { it.side == PostingSide.CREDIT }.map { it.amount })
        require(debits > InrMoney.ZERO && debits == credits) { "Unbalanced posting" }
        require((posting.id.source == FinancialSource.CORRECTION) == (posting.reverses != null))
        if (posting.reverses != null) {
            require(!posting.reason.isNullOrBlank()) { "Reversal reason required" }
            require(posting.reverses.scope == posting.id.scope)
            require(posting.reverses != posting.id)
        }
    }

    private fun canonical(posting: FinancialPosting): FinancialPosting =
        posting.copy(lines = posting.lines.sortedWith(
            compareBy<PostingLine> { it.accountId }.thenBy { it.side.name }.thenBy { it.amount.paise }
        ))

    private fun validateNew(previous: List<FinancialPosting>, posting: FinancialPosting) {
        validate(posting)
        require(previous.none { it.id == posting.id }) { "Duplicate financial event" }
        require(previous.none { it.id.scope.organizationId == posting.id.scope.organizationId &&
                it.operationId == posting.operationId }) { "Operation identity already used" }
        posting.reverses?.let { target ->
            val original = previous.singleOrNull { it.id == target }
                ?: throw IllegalArgumentException("Original posting missing")
            require(original.reverses == null) { "Reversing a reversal requires a separate policy" }
            require(previous.none { it.reverses == target }) { "Original already reversed" }
            require(posting.dates.postingDate >= original.dates.postingDate)
            require(canonical(posting).lines == canonical(original.copy(
                lines = original.lines.map { it.opposite() }
            )).lines) { "Reversal must exactly oppose original lines" }
        }
    }

    /**
     * Returns a new validated snapshot; existing entries are not changed.
     * An exact canonical replay is a no-op. A changed payload is rejected.
     * The caller must later enforce this atomically on the server.
     */
    fun append(history: List<FinancialPosting>, candidate: FinancialPosting): List<FinancialPosting> {
        val verified = mutableListOf<FinancialPosting>()
        history.forEach { entry ->
            val normalized = canonical(entry)
            validateNew(verified, normalized)
            verified.add(normalized)
        }
        val proposed = canonical(candidate)
        validate(proposed)
        val sameOperation = verified.singleOrNull {
            it.id.scope.organizationId == proposed.id.scope.organizationId && it.operationId == proposed.operationId
        }
        if (sameOperation != null) {
            require(sameOperation == proposed) { "Operation replay has a different payload" }
            return verified.toList()
        }
        validateNew(verified, proposed)
        return verified + proposed
    }
}
