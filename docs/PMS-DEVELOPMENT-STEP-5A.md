# PMS Step 5A — native payroll and recurring-cost calculation foundation

Port the frozen Finance DEV pure policies and their existing regression tests into the
native PMS package, without importing the old Activity, databases, or storage layer.
This checkpoint does not expose new write paths or screens.

- Calendar-day salary proration on joining and departure, exact integer paise; company
  leave credit tracking remains independent from statutory leave and does not automatically
  deduct regular salary for absence.
- Salary advance eligibility and allocation are deterministic, bounded by the amount due.
- Recurring expense due dates clamp to the month's last day; revisions cannot alter
  previously issued amounts.
- Declared lease tax split distinguishes landlord GST and RCM payable to the government;
  no determination of legal liability or ITC.
- Existing property-scoped ledger and booking operations remain untouched.

Next implementation slice: server-owned property employee directory, revisioned terms,
immutable monthly salary and recurring bills, atomic salary advance/payment allocation,
approval and audit trail, native screens and second-device validation. Do not post a
salary or lease charge from these pure preview calculations alone.
