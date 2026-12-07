# PMS native rebuild roadmap — v1.1
Governing document: DEVELOPMENT_CONSTITUTION.md. Product owner approves each detailed scope and acceptance criteria before coding. No skipping dependencies. Reuse previous Finance logic selectively; never import the old embedded workspace. All milestones are staging-only until separately approved production release. Physical verification is consolidated per Constitution v1.1 section 10.1; automated and financial/security acceptance gates remain mandatory in sequence.

| Step | Scope | Acceptance gate |
|---|---|---|
| 0 | Safety refs; staging package/Firebase isolation; baseline APK and original booking flows; performance baseline of original and previous integration where feasible | Backups verified, runtime staging isolation verified, physical baseline and evidence recorded |
| 1 | Native shell, independent destinations, permanent ribbon/menu/footer, shared property/session/navigation state, initial design tokens; undeveloped tabs empty | Original booking UI/logic and report outputs preserved; no embedded Finance; tab/state restoration, access and navigation benchmark tests |
| 2 | Audit booking/food/service revenue, tax and OTA facts; one authoritative financial model, posting/reversal and payment policies, exact money, date/period rules, property repositories and reconciliation | Approved financial/data contract, invariant tests, no duplicate authorities; statutory policy/CA review as applicable |
| 3 | Global master catalogue: fixed/variable, categories, expense types, items, units, departments, stockable flags, stable codes and property activation | Reuse vetted catalogue; classification/history and property isolation tests |
| 4 | Property-wise vendor master, contacts, GST details, classifications, active/archive, opening balance/advance structure | Vendor validation, isolation and preservation of historical references |
| 5 | Recurring expense master: leases, Wi-Fi, DTH, subscriptions, contracts, frequency, start/end, due dates, GST/RCM config | Scheduling/config tests; no automated postings yet |
| 6 | Add Expense: direct non-stockable bills, vendor/random purchase, date/category/type/department/amount/tax, correction, recent activity, summary and due balance | End-to-end bill posts once to common engine; exact balances and permissions; no duplicate expense |
| 7 | Payments/vendor accounts: paid/partial/unpaid, multiple payments, advances/allocations, statements, reversals, PDF/Excel | Settlement is not new expense; ledger reconciliation, retry and reversal tests |
| 8 | Recurring automation: scheduled bills through same engine, tax obligations and payment integration, contract revision | No duplicate scheduled bill, correct dates/liabilities and historical treatment |
| 9 | Purchase orders: items/quantities, pending, partial delivery, pending invoice, final invoice, vendor posting | Order alone not expense; exact quantities, duplicate-safe posting, same vendor account |
| 10 | Stock: opening, receipt, consumption, closing, verification, waste/corrections, valuation and allocation | Stock reconciliation, agreed recognition policy and no inventory/expense double counting |
| 11 | Independent Manpower: staff, attendance, salary, weekly offs/leaves, advances, adjustments, bill/payment, statements/slips | Same financial engine; payroll/advance/liability reconciliation, isolation |
| 12 | Revenue/OTA settlement, commissions, GST/RCM, ITC, TDS/TCS, payables/receivables, adjustments, CA exports | CA-reviewed statutory rules; reconcile source facts, no duplicate deductions |
| 13 | Reporting after verified sources | Six reports below, read-only financial source, period and property accuracy, original booking reports untouched |
| 14 | Performance, memory, accessibility, offline/slow network, security/regression, physical acceptance, internal testing, migration/release planning | Measured performance, verified integrity/security, explicit release approval |

## Physical acceptance schedule (owner-approved 2026-12-07)
| Group | Physical review at group end |
|---|---|
| Steps 2–5 | Financial foundation and masters |
| Steps 6–8 | Expense module |
| Steps 9–10 | Purchase and Stock |
| Step 11 | Manpower |
| Steps 12–13 | Financial and business reports |
| Step 14 | Full PMS and final acceptance |

Automated evidence at each code checkpoint; carry unperformed physical checks explicitly to group end. Earlier physical testing when significant defect or security/financial-integrity risk requires it. No change to approved feature sequence, individual scope approval, statutory review, or production release gate. Step 2B standalone installation deferred; Step 1 quantitative checks remain deferred to Step 14.

## Reporting scope
Initial six cards: Overall Business Health; Kitchen Business Health; Other Services Business Health; Expenses made to earn ₹100 in room revenue; Overall Kitchen Expenses; Expenses made to earn ₹100 in the Kitchen. Business summary order Revenue, Expense, Profit/Loss; green, red, blue respectively for curves. Numerical Y-axis, spaced X-axis, no values printed on curves; exact values on demand; losses below zero. Annual, monthly and weekly; gaps for unavailable values. No operational expense per occupied room night or average food order per occupied room. Clearly label estimates and approved cost-allocation basis. No change to existing booking revenue/occupancy/balance reports. Additional analysis, guest services, departmental access and channel manager require separate plans.

## Step 0 immediate work
1. Verify backup and current heads and record baseline.
2. Inspect build variants, Firebase config and all environment-dependent code paths.
3. Establish a reproducible staging-only verification workflow (reuse vetted CI approach where safe).
4. Build baseline staging APK, verify manifest/project identity, test original functionality and install with existing signing key without clearing data.
5. Measure original startup/navigation and previous integration where feasible on the same device/dataset/network; record p95 and limitations. Do not destroy prior staging data for benchmarking; use isolated fixtures/test account or alternate controlled environment if necessary.
6. Review/approve Step 1 design before modifying app code.
