# Finance integration 2 — reporting data bridge (staging only)

Base: owner-tested working-integrated-finance-1, commit 055ac1d9b323697f94bb2ba42a342f8474d48b28.
The production Booking Register build, Firebase environment and signing remain unchanged.

## Data flow

- Existing staging owner session authorizes a single hotel ID. The Finance reporting adapter reads its existing Room database in a read transaction.
- Property remote IDs come directly from the PMS. Legacy main property uses the existing property policy key. The Finance report selector does not change booking navigation or transaction ownership.
- Room revenue (net of GST), room-night and inventory measures, GST, OTA commission, commission GST, source fee, TDS and TCS reuse the existing property reporting builders. Taxes and settlement facts are displayed separately; no new ledger postings.
- Food and other-service revenue uses issued, non-deleted invoice lines (invoice date, excluding GST). Combined final invoices exclude room/stay lines because the room-revenue engine already owns those amounts. Unknown or incomplete invoice lines make that period's food/service totals unavailable. Cancelled invoices are excluded.
- Local PMS records may not include the entire remote archive. This phase reports available local data, not guaranteed historical completeness.
- The four dashboard ratios use existing recorded Finance bills, not actual stock consumption. Revenue less bills is explicitly not final profit. Unassigned or unmatched Finance expenses remain in All Properties; property-level cost ratios are suppressed when those bills exist in the period.
- Standalone Finance continues to use its existing offline ledger-only projection.

## Boundaries

No database schema migration, Finance cloud sync, automatic historic expense reassignment, shared-kitchen allocation, statutory tax posting or production release is performed in this checkpoint. Finance property linkage across purchases, stock, payroll, vendors and fixed rules must be made consistent before multidevice sync is enabled. Shared kitchen mapping and valuation need separate tests and review. Food/service invoice dates, PMS stay dates and Finance accounting periods are explicit bases, not payment dates.

## Verification

GitHub Actions builds staging, standalone Finance and compiles release. It runs existing debug/PMS, staging, standalone Finance and finance-domain tests plus the new reporting tests.
On the device verify owner entry, current period and historic reports against PMS Revenue/Occupancy, property totals and combined totals, issued food bill totals, one new expense reflected once, and OTA/tax breakdown. Verify production app remains installed and untouched.
