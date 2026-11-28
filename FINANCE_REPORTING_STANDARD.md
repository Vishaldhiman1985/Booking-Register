# Booking Register Finance — Reporting Standard

**Status:** Permanent project rule for Finance DEV reports. Before changing financial
calculations, reports, charts, exports or PMS imports, verify compliance with this file.

## Reporting basis

- Model hotel management reporting on the *Uniform System of Accounts for the Lodging
  Industry (USALI), 12th Revised Edition* (effective 1 January 2026), **where applicable**.
  An aligned management presentation is **not** a claim of full USALI compliance.
- Keep Indian statutory reporting separately reconcilable to applicable accounting
  standards, GST, income tax and other rules. Obtain professional review before
  labelling anything an audited P&L, tax filing or statutory statement.
- Distinguish *operating departmental profit*, *Gross Operating Profit (GOP)*,
  *result after rent/management fees*, and *statutory net profit*. Show a metric only
  when all required inputs are complete and classified.

## Data integrity

1. One purchase order, delivery, bill and cash payment represents its own business
   event. Never double count an invoice or duplicate stock when connecting events.
2. Vendor payments settle liabilities; **a payment itself is not another expense**.
   One actual payment must remain one cash-movement line even if split internally
   across multiple bills. Advances are not expenses until correctly applied.
3. A bill is not always an expense for the period on its invoice date. Period-of-service,
   accruals, prepayments and adjustments must be identified before publishing P&L.
4. Inventory purchases are **not** food consumption. Value consumed stock using
   approved opening stock + net receipts - closing stock, adjusted for documented
   returns, transfers, waste and complimentary/staff meals, with reliable valuation.
5. Recoverable GST must not inflate expense cost; non-recoverable taxes, lease GST/RCM,
   TDS, asset acquisitions and depreciation require their proper classifications.
6. Shared expenses need justified room/kitchen/service allocations; do not silently
   assign a cost based on vendor name or a guessed category.
7. Historical dates/times, occupancy, payment dates and revenue must not be invented.
   Missing sources show as **Not available / Pending verification**, not as zero profit.
8. Retain original record IDs, reasons, audit timestamps, reversals and locked periods.
   Reporting consumes ledger data; it must not silently rewrite it.

## Time periods and comparison

- Weekly: Monday–Sunday. Monthly: calendar month. Annual: Indian financial year,
  April 1–March 31; optional calendar year can be clearly labelled separately.
- Comparisons use the same period basis, and identify incomplete current periods.
- A vendor bill dated in a selected period can be paid in a later period: label
  **settled to date** separately from **cash paid during the period**.
- Use immutable source records and proper as-of balances for exports.

## Occupancy-linked reports (only after validated read-only PMS import)

- Property and date alignment are mandatory. Exclude invalid/cancelled booking nights
  appropriately; account for room inventory and out-of-order rooms when calculating
  occupancy and cost-per-available-room metrics.
- Electricity: show bill amount *and* kWh (if known), cost/kWh and cost per occupied
  room-night. Review tariff, weather, base load, billing dates and non-room usage.
- Food/grocery: use **approved consumption**, not grocery purchase orders. For better
  denominators use covers/meals served, staff meals and complimentary breakfasts.
- Cooking gas: cost per meal served or kg per meal when usage quantity is known;
  never imply occupancy alone explains kitchen gas use.
- RevPAR, ADR, GOPPAR and all occupancy ratios must show their definitions, denominators
  and data-completeness flags.

## Phase gate

The current read-only *Performance Dashboard Preview* displays recorded bills and
payment status by period, a bill comparison curve and bill-category distribution.
These are **payables-register** charts, not a verified revenue, cash, kitchen-profit or
property-profit report. Before exposing a full P&L, require validated PMS revenue,
approved stock valuation, cost-centre classification, property mapping, lease/tax
classification and accounting reconciliation.
