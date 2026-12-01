# Native Finance foundation — staging only

Based on PMS step 1. Booking screen and booking transaction/calculation paths are unchanged.
Finance is a native view inside the footer host; no second Activity, alternate login, copied
booking database or duplicated booking revenue.

- Same Firebase account and backend access check. Owners/managers with VIEW_REPORTS and active access.
- Same managed-property remote IDs. Original single-property accounts use BookingPropertyPolicy's
  reserved __MAIN_PROPERTY__ identity. Legacy/unassigned is separate and not writable from a
  multi-property selector. Never guess a property's identity from its name. Server property IDs
  must agree with local synced property IDs before displaying or saving.
- The read-only monthly room revenue, GST, commission, commission GST, fees, TCS, TDS and occupancy
  adapter uses PropertyRevenueReportEngine and PropertyOccupancyReportBuilder. Full month basis
  matches the existing booking revenue page (not a through-today slice). No food/other revenue
  or final profit is inferred; those will be connected when their matching authoritative sources
  are implemented in Reports.
- First functional sync slice: vendor directory by hotel and property. Persistent Firestore
  data, realtime server-confirmed listing; online transaction, fixed UUID for same retry,
  no offline queued writes or production Firebase access. Existing booking rules unchanged.
  Vendor create only, no bill/payment/catalog writes yet, no edits/deletes. The vendor store and UI
  are intentionally small; the frozen old Finance design remains the reference for full vendor master.
- Future global catalog: common immutable approved seed, not duplicated per property. User custom
  catalog changes must be organization-scoped; each property maintains independent operational
  data. No new permissive generic write path. Future expense/PO/stock/manpower collections
  require typed validation and audit/transaction rules.
- No Room schema migration and no change to the official Play Store app/version or configurations.
  All new app behavior is guarded by staging package; new vendor store verifies staging project.
- Security rules source is an additive candidate, tested in Firestore demo emulator. It is not
  deployed automatically. Existing real staging rules may not allow vendor directory until the
  additive rules are reviewed and deployed to booking-register-staging only. No production deploy.

## Staging device test
1. Sign into the existing staging owner account, open Finance, select a property. Compare
   full-month room revenue/nights/occupancy to Booking Register's existing reports for the same
   property/date.
2. After the staging rules are safely deployed, add a vendor under property A and check that it
   does not appear under property B. Open another staging device on the same account and confirm
   it appears in property A. Turn off network and verify new saves aren't represented as synced.
3. Switch to Bookings and confirm the same booking chart remains mounted.
4. Confirm staff cannot open Finance, and another hotel account cannot access these records.
5. Only after visual/device verification, extend approved global catalog and vendor/expense flows.
