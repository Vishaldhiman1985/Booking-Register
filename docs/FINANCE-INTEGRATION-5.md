# Finance Integration 5 — Independent property workspaces

Only the staging and isolated Finance module are affected. The production app and
Booking Register calculation paths are unchanged.

- The existing owner gate and PMS property IDs determine the property directory.
- Choose a property when entering Finance, and switch using the selector visible
  on all operational tabs. A new activity instance binds each property immutably.
  All Properties is report-only; operational tabs require an actual property.
- Existing financial stores retain their current schema, engine and behaviors;
  operational file names are uniquely namespaced by hotel and property ID.
- Only catalog definitions, catalog audit and default purchase units are shared.
  Vendor lists, payroll, bills, payments, orders, stock, locks, tax evidence,
  fixed contracts and operational configuration are independent.
- Demo financial data in the old unscoped files remains untouched and is excluded
  from the new workspaces. No migration, clearing, or uninstallation is required.
  The standalone Finance DEV application still uses its original file names.
- Reports read scoped payable registers, with explicit workspace attribution,
  including previously opened archived property identities, and preserve the
  existing read-only Booking Register revenue source. No duplicate accounting
  records are written for aggregate reporting. Historical records are not
  silently assigned to another property.
- Local storage only in this phase; Finance cloud synchronization, shared kitchen
  attribution, and production release remain separate work.

## Device acceptance checklist
1. Open Finance as staging owner. Select property A. Create a vendor, then an
   employee and a stockable expense or PO. Switch to property B; none should appear.
2. Add a different vendor, employee, expense and purchase in B. Switch back.
   Verify A's dues, payment allocation, stock count, and manpower are unchanged.
3. Create a global catalog item in A; verify it is available in B and that each
   property has its own quantities and stock history.
4. Confirm each property's monthly fixed expenses, GST/RCM, payroll and stock close
   are independent. Change a property name in PMS; verify Finance identity remains.
5. Open Reports and select each property, then All Properties. Reconcile the
   consolidated displayed bills to the sum of individual property bills. Verify
   revenue and room-night figures still use the existing Booking Register source.
6. Exit/reopen Finance, rotate the phone and revisit each operational tab; the
   chosen property should remain explicit and stable.
