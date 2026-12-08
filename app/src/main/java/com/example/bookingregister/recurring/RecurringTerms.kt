package com.example.bookingregister.recurring

import java.time.LocalDate

internal enum class RecurringTaxTreatment { UNKNOWN, REVIEW_REQUIRED, NON_GST, FORWARD_CHARGE, REVERSE_CHARGE }
internal enum class RecurringAmountBasis { UNKNOWN, NOT_APPLICABLE, EXCLUSIVE, INCLUSIVE }

/** Declarations only, never a statutory determination or computed tax. */
internal data class RecurringTaxDeclaration(
    val treatment: RecurringTaxTreatment,
    val amountBasis: RecurringAmountBasis,
    val declaredRateBps: Int?,
    val sacHsn: String = "",
    val reviewNote: String = ""
) {
    init {
        require(declaredRateBps == null || declaredRateBps in 0..10000)
        require(sacHsn.isEmpty() || Regex("[0-9]{4,8}").matches(sacHsn))
        RecurringTermsPolicy.text(reviewNote,500)
        when(treatment) {
            RecurringTaxTreatment.UNKNOWN, RecurringTaxTreatment.REVIEW_REQUIRED ->
                require(amountBasis == RecurringAmountBasis.UNKNOWN && declaredRateBps == null)
            RecurringTaxTreatment.NON_GST ->
                require(amountBasis == RecurringAmountBasis.NOT_APPLICABLE && declaredRateBps == null)
            else -> require(amountBasis != RecurringAmountBasis.NOT_APPLICABLE)
        }
    }
    override fun toString() = "RecurringTaxDeclaration(redacted)"
}
internal data class RecurringTerms(
    val effectiveDate: LocalDate,
    val amountPaise: Long,
    val tax: RecurringTaxDeclaration,
    val reference: String
) {
    init {
        RecurringAmountTerm(effectiveDate,amountPaise)
        RecurringTermsPolicy.text(reference,200)
    }
    fun amountTerm() = RecurringAmountTerm(effectiveDate,amountPaise)
    override fun toString() = "RecurringTerms(redacted)"
}
internal object RecurringTermsPolicy {
    fun text(value: String,max: Int,min: Int=0) {
        require(value == value.trim() && value.length in min..max && value.none { Character.isISOControl(it) })
    }
    fun validate(schedule: RecurringSchedule,terms: List<RecurringTerms>) {
        require(terms.size in 1..1000 && terms.first().effectiveDate==schedule.firstDueDate)
        require(terms.zipWithNext().all { (a,b)->a.effectiveDate<b.effectiveDate })
        require(terms.all { schedule.isBoundary(it.effectiveDate) })
    }
    private fun cutoff(schedule: RecurringSchedule,value: LocalDate?) {
        value?.let { RecurringForecast.validDate(it); require(schedule.isBoundary(it)) }
    }
    /** Pure proposal; caller must authorize, compare expected revision and append audit atomically. */
    fun revise(schedule: RecurringSchedule,terms: List<RecurringTerms>,replacement: RecurringTerms,
               today: LocalDate,reason: String,stopFrom: LocalDate?=null): List<RecurringTerms> {
        validate(schedule,terms); RecurringForecast.validDate(today); text(reason,300,5); cutoff(schedule,stopFrom)
        require(terms.size<1000 && (terms.size==1 || terms.last().effectiveDate<=today)) { "Review pending revision first" }
        require(replacement.effectiveDate>today && replacement.effectiveDate>terms.last().effectiveDate &&
            (stopFrom==null || replacement.effectiveDate<stopFrom)) { "Choose a future eligible occurrence" }
        return (terms+replacement).also { validate(schedule,it) }
    }
    /** Removing pending terms from the effective projection never deletes immutable repository history. */
    fun cancelPending(schedule: RecurringSchedule,terms: List<RecurringTerms>,today: LocalDate,reason: String): List<RecurringTerms> {
        validate(schedule,terms); RecurringForecast.validDate(today); text(reason,300,5)
        require(terms.size>1 && terms.last().effectiveDate>today) { "No cancellable future revision" }
        return terms.dropLast(1)
    }
}
