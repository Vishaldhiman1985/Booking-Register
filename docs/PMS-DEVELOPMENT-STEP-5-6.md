# PMS Step 5B and 6 — integrated development candidate (staging only)

The existing native PMS footer, global catalog, property vendor/expense ledger and
purchase and monthly-stock workflows are preserved. This candidate adds:

* Manpower: property employee directory, designation/department, joined/last working
  dates, effective-dated salary terms, leave credits (unresolved days not automatically
  deducted), advances, month-end salary issue, partial payments, employee statement.
* Recurring contracts: property-specific payee label, supported fixed cost type, term
  revisions, end month, month issue, declared property/landlord GST status and tax
  mode, separate government RCM settlement and payee balance. Amount and historical
  terms are immutable after issue. Explicit issue, never duplicate a manual supplier bill.
* Business Health: from existing Reports footer or Finance. Room revenue/occupancy uses
  the existing Booking Register engines. Issued property food bill taxable amount, no
  PII returned. Booked room revenue + food minus recorded bills, issued salaries and
  recurring liabilities; no payments counted a second time. Week, month, Indian FY,
  lifetime-to-selected-date; monthly comparison to last month and configurable April
  base; expense analysis by department/category/type, relative food vs occupancy trend,
  per-100 food revenue, per-room housekeeping/utilities/salary metrics. Missing
  denominator displays unavailable. Supplier bills are gross, not valued stock
  consumption or statutory P&L; booking deductions displayed separately for reconciliation.
* Vendor statement shares local paginated PDF and actual XLSX with custom range,
  opening balance, signed movements and running balances; no automatic external send.

## Safety
New records are in six private collections below the existing validated property:
peopleEmployees, peopleContracts, peopleCharges, peopleAdvances, peoplePayments,
peopleOperations. No direct client access is granted by the existing Firestore rules.
The callable reuses the purchase handler's authenticated membership, subscription,
hotel and property checks, permits only staging or the isolated demo emulator, and
validates type/range, dates, method, revision, deterministic monthly identity, and
stable idempotent operation ID. Records are created or updated transactionally, with
server timestamps and actor. No direct rules, production backend, release package
or data migrations changed. Tests exercise direct-read/write denial, scope and
role isolation, invalid dates, replay, duplicate issue, overpayment, and tax split.
No real user data or Firebase deployment used.

## Verification and remaining release gates
The build workflow runs Kotlin debug/staging tests, staging APK and release
compilation, TypeScript compile and emulator tests for people/stock/rules.
Local dependency downloads are unavailable; local isolated payroll policy tests
and TypeScript syntax parsing are not equivalent to those full checks.
Before staging use review the callable/rules and deploy only to staging, install
candidate APK and verify device UI, real network failure/retry, and two-device
concurrency. No release until these are green.

Known boundaries: no automatic statutory liability determination, salary deductions,
exit settlement, earned-leave forfeiture, inventory valuation, cross-property cost
allocation, vendor credits/advances, multi-invoice allocations, reversal process or
migration of old Finance data in this candidate. Historical recurring amounts are
declared by contract, not automatic tax assessments. Fixed expenses and salaries have
their own payment ledgers and must not be entered as another supplier bill. Report
data is currently fetched as a bounded snapshot; pagination and live invalidation
are needed before large-scale operation, and reports depend on properly attributed
booking and food records. Existing rules remain a prototype to review in staging.
