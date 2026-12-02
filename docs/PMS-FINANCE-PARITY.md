# Finance parity restoration — checkpoint 1

## Immutable behavior reference
Finance DEV commit `96753afcf68b7f5d3c20c17100dbea088441c130` is the source checkpoint documented by FINANCE_INTEGRATION_PHASE_1.md. The integration-5 implementation supplies a scoped reference for the same local workflows. Do not use the old local database or second activity in PMS. The current PMS branch starts from `7941db4ce33bbe321bdcd705c86455d2794b01b9`. Keep the existing native host, theme, property identity, owner authorization and read-only Booking Register revenue.

Four original domain policy blobs are copied byte-for-byte (verified against source commit):
- FinanceActivityPolicy: 7aaeeaf0f2935eccae339f3cfde31523d881c253
- FinancePayeeAllocationPolicy: ae784b4682e9854159761a085a597dfc746df524
- FinanceUnifiedStatementPolicy: 639b3f7315593f4d6d49bb2cdd63fd368f5b5e2b
- FinanceMonthlyExpenseReportPolicy: 2b6ef8abe9e5eb1ceae0daea3b5e0d189e93f4a5

This checkpoint only wires original bill balance, settlement guard, exact totals and chronology to the existing native supplier ledger; fixes independent FY selection and canceled custom selection. It restores three original unit-test files. It does **not** claim full page parity. The preserved allocation and report policies are not yet wired to financial writes/reports. No Firebase deployment or schema migration is part of this checkpoint.

## Page-level acceptance contract and gaps
| Legacy entry | Invariant | Outstanding parity |
|---|---|---|
| V25 Expenses | Accounting period for M/FY, actual bill dates for custom; exclude future bills; tax outside total bills; owed salary, vendor, tax; historical advance availability by allocation date; one cash event per actual payment | Native supplier-only projection; accounting period metadata, integrated payroll/rent/tax, activity history, historical advance and corrections absent |
| Add expense | Original smart search, vendor/type constraints, default accounting rules, direct purchase and pending quantity task | Native form and storage differ; audit each original field, status and correction |
| Payments & Dues | Lifetime, not selected month; group by payee; oldest bill date/due date/id; one cash payment for multiple allocations; tax separate; validate unassigned payees | Native individual-bill payment; original payee allocation needs atomic server transaction and payment identity |
| Vendor | Vendor directory, bank-style ledger, advances and allocated balance; original approved PDF/Excel export and range | Native statement supports export but no vendor advance and multi-invoice payment identity |
| Purchase | Vendor restricted item catalogue, unit rules, ordered vs received, short/unavailable, optional invoice, physical receipt dates unchanged, single bill on completion and editable correction | Native purchase flow exists but parity of state transitions and corrections unverified |
| Draft orders | The source checkpoint contains Drafts, while later user instructions explicitly remove Draft Orders. Do not reintroduce it based solely on the source snapshot. | Retain explicit approved removal |
| Monthly stock | Opening, physical receipts, count, consumption, carry-forward, pending quantity gate and approval | Native stock exists; correction/history/valuation and lock semantics unverified |
| Manpower | Department directory, employee detail, original calendar tap/double-tap/hold, salary terms, bonus, advance, leave, final settlement | Native inputs differ; automatic scheduled salary and dated advance reconciliation not established |
| Recurring expenses | Original contract changes, due dates, month issue, stop/revision and history | Native manually issued liabilities; old automation and histories missing |
| Rent GST/RCM | Original declaration, issue, distinct tax due/settlement history | Native bundled landlord GST and separate RCM; old tax representation must be mapped before combining totals |
| Global catalog | Original hierarchy, item search, item/unit settings and globally shared definition | Native catalogue and edits need parity review |
| Settings | Original accounting-rule history and expense visibility, master behavior; respect user removal of duplicate vendor/employee masters | Native settings incomplete |
| Reports | Original report engine and period filters, monthly expense report, unified dashboard, performance comparisons; read Booking Register revenue without duplicate entry | Native Business Health is not same engine; port report source and preserve approved later report features |
| Tax evidence, stock valuation, profit bridge, audit integrity | Original evidence lifecycle, valuation, exact profit bridge, controls and reconciliation | Not restored |

## Release gates
No port may silently reinterpret a liability or invent a settlement. Compare original and PMS with identical fixtures, exact paise, event IDs, source dates and state transitions. Test cross-property isolation and shared catalogue, one cash movement and allocation atomicity, closed periods and corrections, and booking regression. Run existing and original tests, then compare on staging device page by page. Do not install or publish an unverified build as a completed parity release.

## Checkpoint 2 — lifetime dues and supplier payment allocation (not deployment)
- The native Expenses screen opens a lifetime outstanding register independent of the selected month. It exposes supplier, issued salary/recurring, and separate government balances, and reports when the people snapshot is unavailable. Unissued obligations and the original separate landlord tax ledger are still missing; displayed totals are explicitly recorded liabilities only.
- The supplier payment dialog uses the original FinancePayeeAllocationPolicy directly to review the oldest-first plan (supplier due dates equal bill dates in the old store). Confirmed allocations are independently recalculated in a property-authorized transaction. An operation ID makes retries safe; changed allocation plans are rejected, and one group identity yields one vendor statement movement even when many bills are settled. Existing individual bill payments remain supported as in the original activity actions.
- New tests cover exact allocation, partial payment, chronological statement grouping, property isolation, stale review and idempotency.
- This requires a staging callable deployment after tests; do not deploy or install this intermediate checkpoint. Salary/recurring payee grouping, advances, historical activity, corrections and original tax modeling are not yet parity-complete.

## Checkpoint 3 — restore original Reports engine and dashboard
The source directory from integration-5 contains the verified original ReportEngine, CostControl, ControlMapping, PmsReportSource, RecordedLedger and UnifiedReportMetrics. These are imported without calculation modifications, along with the original reporting views and five original test files. The view-only changes use the native PMS palette, one selected property and wrap-content hosting inside the existing PMS scroll area (no second activity). The original booked-room/issued-food-and-services source checks the actual PMS Room tables, including source-line completeness; it does not infer revenue from manual Finance food totals or duplicate room sales. The dashboard is bound to the selected property's recorded payable register and retains the old protection against interpreting purchased stock or unknown inputs as verified profit. Bill-date and accounting-month are identical for historical supplier rows in the present schema; existing charge periods are explicit. The current landlord-tax representation and automatic issuance still require parity work. No aggregate across unselected property records is synthesized.

## Checkpoint 4 — vendor advances
Restore recording a real vendor advance separately from its application to a specific bill. The server verifies property and vendor, rejects duplicate references and over-allocation, and atomically records an allocation without a new cash movement. Original historical availability is reconstructed from dated allocations; vendor profile distinguishes unpaid bills from available advances, and the statement/export contains one advance cash movement plus zero-cash adjustment history. The new server-only advance collection has explicit read rules and no client mutation. Original reversal and provisional month-lock workflows still require restoration.

## Checkpoint 5 — recurring issue-through
Original fixed-cost issuance catches up from the contract start (subject to the original twelve-year bound) through the current month, applying effective revisions and clamped due dates and respecting the last month. Stable charge IDs, transaction reads and bounded batches prevent duplicate liabilities when refreshing. Writable Finance account views call the server sync before reading; read-only views never issue liabilities. The existing lease tax split is retained pending separate tax-model restoration; this does not claim original salary automation or full recurring-edit history.

## Checkpoint 6 — attendance calendar and leave-bank separation
The native employee card now restores the original calendar gestures (single-tap present, double-tap absent, hold clear), explicit bulk present for unmarked elapsed employed days, reason for correcting a completed month's recorded day, and a property-authorized server transaction with stale-state rejection and audit history. Leave credits use the original FinanceLeaveBankPolicy only for fully marked completed employment months; issued salary is no longer treated as evidence of attendance. Historic manual leave approvals, approved extra days and immutable exit settlement still require restoration.

## Checkpoint 7 — bonus register
Restore dated positive employee bonuses with manager approval, cancellation with detailed reason before issuance, retained cancellation history, and defaulting the salary review adjustment to the active recorded bonuses. The server rechecks the reviewed total and forbids edits to the bonus register once salary has issued. The salary bill date for departure in the earning month is the last worked day as in the original. The original automatic salary due-date scheduler and final settlement are still pending.

## Checkpoint 8 — salary due scheduler
A property-scoped activation record preserves the original first activation month, and only the preceding earning month and subsequent eligible months are scheduled when their contracted next-month payment dates arrive. The server uses existing calendar proration, active bonus records, duplicate fixed-salary checks, and eligible dated advance allocations without recording new cash. Stable IDs and bounded transaction batches make refresh safe. This is called from authorized Finance account loads, including Expenses. The native manual path currently issues directly rather than storing customized review drafts; reconciliation of advances paid after issued salary, approved exit settlements, tax separation, and full original audit/period-lock semantics remain outstanding.

## Checkpoint 9 — company exit review
Restore the original discretionary leave-benefit review, notice decision, missing-attendance guard, exact paise calculation, immutable approved exit record and independent benefit liability. The server recomputes the estimate and refuses a stale review; approved attendance cannot be edited, and the exit benefit does not prevent issuing the regular last-month salary. Statutory entitlements remain outside this company policy. Approved exceptional extra leave days and the original historical manual leave-month editor still need restoration.

## Checkpoint 10 — separate lease tax and expense overview
New recurring lease issuance writes the base rent separately from the landlord GST or RCM obligation. Payments against tax require a reference, and reports exclude tax obligations from operating bills. Expenses now includes recorded payroll/fixed bills using original period predicates, with tax due separate from total bills. Existing earlier staging bundled landlord GST records are preserved, explicitly identified and not retrospectively split or migrated (the original tax-versus-rent allocation cannot be inferred from payment totals). Manual tax declarations and tax evidence history beyond these records remain outstanding.

## Checkpoint 11 — provisional period entry controls
Past months can be provisionally locked or reopened after a server-computed record fingerprint and reason. Manual direct bills and dated payment creation are guarded by Firestore rules; authorized server manual stock bills, vendor payments/advances, staff advances and fixed/tax payments check the same property lock transactionally. The operation record retains the review evidence. This intentionally is not a final close of booking revenue, stock, purchase orders, payroll issuance or statutory books. Correction/reversal workflow and detailed original controls reporting remain separate.

## Checkpoint 12 — supplier cash reversals
Original reasoned correction semantics for supplier payments and unallocated advances are restored. A grouped payment is reversed atomically across all invoices; original records and reasoned dated reversal remain visible, while current balances exclude reversed settlements. An allocated advance cannot be reversed. Historical advance availability remains as-of the selected date. No bank transfer or refund is initiated. Existing random cash purchases, people/tax payment corrections and bill edits require distinct original-source treatment.

## Checkpoint 13 — oldest-first employee/recurring payee settlement
Lifetime dues now groups non-tax charges by stable employee or recurring contract identity. The original oldest-first policy previews allocation and an atomic server transaction independently checks the same date/due-date/id order. One cash identity spans all applied invoices; employee and recurring statements group that identity once. Tax stays in its dedicated payment register. Distinct recurring contracts with the same free-text name are not silently merged.

## Checkpoint 14 — dated salary advance reconciliation
Recording an eligible employee advance after salary issuance applies it to the already-issued salary atomically using the original same-month/partially-used carry-forward rule; no second cash payment is made. All new salary allocation events carry the actual allocation date. Historical staff advance balances use those dates; older staging records with undated allocations explicitly report unavailable historical data rather than inventing a date. The manual salary path now retains its next-month contracted due date.

## Checkpoint 15 — manual bill correction
Restore manual expense long-press correction with mandatory reason, revision check, original and corrected entry evidence and date-lock checks. Amount, date, GST status and notes may be corrected without erasing payments; received stock locks amount/date, and PO bills are source-locked. Only unpaid unlinked bills without any payment history can be discarded; original data is retained in the server. Reassignment of vendor/classification and correction of linked receipts require additional original-source treatment.

## Checkpoint 16 — dated activity stream
Expenses now includes the original All/Bills/Payments/Advances view with six newest activity rows by default and expansion. Cash movements are grouped by payment identity, reversals retain the original and correction entries, and advance applications are labelled non-cash. Bill and stock actions remain accessible. Revenue stays in PMS Reports rather than manual finance activity. The Bills view retains the accounting-period and separate tax obligation details.

## Checkpoint 17 — original stock amendments
Initial opening may be corrected only before any stock month approval; approved closing counts may be amended only for the latest approved month with manager and reason. Both require current revision, preserve before/after evidence in the operation record, and obey the period lock. Closing corrections verify current receipt quantities; approvals created from this checkpoint also retain sorted receipt identities. Corrected closing carries forward to the next month's opening and invalidates stale drafts.

## Checkpoint 18 — original V22 stock cost evidence
The original pure periodic weighted-average stock cost policy and tests are included unchanged. Native Monthly Stock now opens a cost evidence review for approved quantities only. Supporting references and reason are mandatory as in original; evidence is property/month/item scoped, audit-preserved, validated against the authoritative physical approval and receipt fingerprint, and blocked for locked periods. An amendment makes previous evidence stale. Monetary totals are withheld until all items are valid. Indicative consumption is review-only, never posted twice as an expense.

## Checkpoint 19 — original V21 documentary tax register
The unchanged V21 policy and tests now drive native Expenses > Tax evidence register. The five original types, required document references and TDS/TCS sections, partial settlements, duplicate prevention, cancellation and settlement void with mandatory reasons are server-validated. The selected property is the scope, not free-text identity. Historical payments and audit events remain visible; period lock applies to the same dates as the original. Rent GST/RCM stays in its original dedicated ledger, and the evidence register makes no tax or cash ledger postings.

## Checkpoint 20 — original manager-paid extra leave
Completed attendance months now permit the original manager-approved extra paid days with a reason, bounded by excess non-working days. Reopened/incomplete months earn no credits; subsequent completed corrections retain only still-valid approved extra days. The exact leave balance and exit benefit calculation include these approvals. Salary issue requires a reason for extra days or adjustments, rejects zero salary, and issued salary is never rewritten by leave corrections. The exception remains discretionary company leave, not a statutory calculation.

## Checkpoint 21 — payee source payment corrections and statements
Native employee/recurring/tax source payments can be corrected by the original reasoned reversal principle, in an atomic transaction at the actual reversal date. One grouped payment reverses all allocations together. Unallocated employee advances can be reversed; allocated advances require accountant review. Original records remain visible, no bank transfer is triggered, and subsequent salary allocation excludes reversed advances. The employee/recurring statement uses a single dated cash identity and includes reversals, opening/closing balances, custom dates and PDF/XLSX export. The original activity store prohibits reversing legacy fixed-source payments through the generic activity layer; this implementation corrects the new native source itself, never an imported legacy record.
