# PMS Step 4 — native purchasing and monthly stock (staging)

Preserves the Step 3 native Finance workspace and booking flows. The approved global
catalog remains the only editable-by-release seed; the backend generated validation
projection is derived from exactly the same 1,318 items, default units, category/type codes
and mappings. No duplicate accounting journals, no database migration.

## Working flows
- Purchase dashboard: create placed order, pending delivery, short delivery, pending invoice,
  delivered (and cancelled if every item is confirmed unavailable). No saved draft orders.
  Sequential PO-0001-style display serials per property, UUIDs for identities, server-allocated
  transactionally. Share the order text via Android chooser.
- Vendor/type filters and the existing Hindi/English catalog search; actual selected purchase
  unit, quantity and explicit physical department per line. Known department defaults match
  frozen old Finance, no Shared stock bucket. Department corrections before recording a receipt.
- Record actual receipt quantities directly, leave missing quantities outstanding; on reopened
  short deliveries record supplementary goods or mark remaining unavailable. Optional invoice
  on final delivery, otherwise add from Pending invoice without a second receipt. Only verified
  invoice amount creates a bill; stable order ID links it to the vendor ledger. No automatic
  payment at receipt. Can pay invoice through the existing expense/vendor ledger.
- Manual stockable bill creates Stock Pending; complete its separate physical receipt, once.
  Stockable bill creation now uses the same authenticated server transaction as closing to
  avoid a race with late expenses. Direct client writes to stockable bills are denied; Step 3
  staging clients must upgrade before the new rules are deployed. Non-stockable bill/payment
  paths remain unchanged.
- Monthly Stock: explicit initial opening, then prior approved month carries positive closing
  forward. Show required available items grouped and filtered by physical department; combine
  kg/grams and litre/ml only where exact, no packaging conversion guessed. Opening + actual
  receipts - closing = quantity used (includes wastage). Inline numeric closing field, explicit
  zero, save revision-bound draft, final close on month end or later. Missing stockable bill
  quantities through the month block approval, late receipts/stockable bills into closed months
  are rejected. A physical receipt with a pending invoice enters stock without inventing costs.
- Monthly closure/receipts/serials and bill linkage are server-owned, not local preferences.
  All complex mutations use existing Firebase Callable architecture, no new login or
  dependency. Transaction validates membership, subscription, actual property, catalog,
  quantity bounds, workflow/revision and idempotency. Staging guard prevents production calls.

## Safety and limitations
- Existing rules for users, booking, rooms, revenue and other production collections unchanged.
- No changes to release signing or package. The new callable is restricted to staging
  (or isolated demo emulator). Prototype rules deny all client writes to new collections.
  Existing property and owner/manager read rules only; operation log server-private. Test
  unauthenticated/staff/cross-hotel queries, missed fields, schema pollution, overwrite/delete
  on server-only collections, invalid catalog/vendor, replay, multi-device revision and
  quantity/date/close guards. No real cloud data used in tests.
- Catalog items in this phase are physical (not service orders). Existing non-stockable service
  bills use normal Expenses. Stock does not infer purchase prices, transfers, returns, valuation,
  or wastage separately. Post-receipt department reallocation, supervised reopening/correction,
  manual-stock-to-PO link conversion, multi-invoice allocations/advances/credits and PDF/Excel
  exports remain later native slices; do not duplicate a PO invoice as a manual expense.
- No staging/production deployments, data imports, clearing data or device installation by CI.
  To use this APK on real staging, review and deploy ONLY the new staging callable and additive
  rules to booking-register-staging, then install the staging APK and test with existing owner
  login and two devices. Never deploy these experimental rules or functions to production.
- Automated build includes both Android variants, release compilation only, and TypeScript
  compile/catalog consistency + Firestore emulator backend transaction/rule tests.
