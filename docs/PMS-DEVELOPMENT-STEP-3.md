# PMS step 3 — native global catalog, vendors, expenses and vendor statements

The approved standalone Finance catalog and transaction concepts are reused inside the native
PMS footer host. Booking operations, revenue calculations, existing Room database and
production release configuration are unchanged.

- Common approved expense master (18 categories, 175 expense types), purchase catalog and
  stock unit defaults are bundled once. The original expense and purchase search policies,
  Hindi aliases, stockable expense defaults and departments are retained. Staff payroll is
  excluded from manual bills. The common catalog is read-only in this slice.
- Vendors, bills and payment records belong to the selected authorized property in the
  existing hotel namespace. Vendors are assigned permitted expense types, can be edited with
  a reason and archived without deleting history.
- Vendor invoices store paise, business date, category/type, department, GST invoice status,
  notes and immutable original amount. Payment status is derived from the sum of payments.
  Random external purchases must be fully paid. Bills and payments are not duplicated as
  expenses. Payments are limited to the outstanding invoice balance.
- Month/FY/custom expense view, settled and due amounts, stock-pending indicator, property
  vendor directory and chronological vendor statement with opening and closing balances.
- Transactions are idempotent by stable operation ID and reject invalid/stale updates.
  Server-confirmed snapshots reconcile payment histories and paid counters before displaying
  Finance records. Firestore candidate rules enforce owner/manager access, valid property,
  vendor/type scope, immutable monetary records, and atomic bill/payment counter changes.
- No production access, no schema migration, no data import, no deployment or APK replacement.
  Staging remains the only writable environment. Existing staging rules must be reviewed and
  deployed to the staging project before the newly added write paths can be exercised.
- This slice does not yet implement purchase orders, stock receipt/closing, payroll, recurring
  lease/tax calculations, vendor advances/credits, multi-invoice payment allocation, reversals,
  or statement exports. Stockable manual bills flag stock pending for the next slice;
  quantities and inventory consumption are not invented. GST invoice status is recorded;
  tax/ITC calculations remain a later slice. The frozen Finance application is the reference
  for these workflows.

## Verification
Android debug/staging unit tests include old-catalog search aliases and metadata, vendor
selection, exact paise, ledger reconciliation, partial/full payments and date-filtered opening
balance. Firestore demo emulator tests include cross-property and role isolation, atomic
bill/payment pairs, overpayment/orphan rejection and vendor revision validation.

On staging devices after rule deployment: confirm same chart is preserved when navigating;
add vendors to two different properties, create a partial bill, pay the remainder, verify
statements and same-account second-device sync, then confirm archived vendors are excluded
from new expenses. Test stock-mandatory bill flags and catalog searches.
