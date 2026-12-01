# Finance integration 3 — align report periods with Booking Register

Phase 2 is preserved at 848fe4a7d2dc44cba7f51ae9b5496fa3619e1536.

Device review 1 December 2026: Pushpa annual/December room revenue showed approximately ₹259,220/₹46,929 in PMS but ₹232,493.34/₹20,202.43 in Finance. PMS counts the full fiscal year/month; Finance previously capped those periods at today. Room-night and occupancy denominators differed for the same reason.

- In connected staging reports, Finance reuses PMS RevenuePeriod for full fiscal year, month and week.
- Overview room revenue, booked nights, room occupancy and existing OTA/tax settlement facts use full PMS period. Food/service sales remain issued-to-date. Total revenue includes both; exact room subtotal is visible if the sources differ.
- Expense, balance, kitchen and cost-efficiency measures use elapsed period only. No future issued-bill amount or future room-booking denominator enters these measures. Open months are not ranked as complete efficiency comparisons.
- Cumulative chart distinguishes full-period revenue from revenue, recorded bills and balance to date. Historical periods are unchanged. Occupancy display rounds to the same percentage as PMS.
- Standalone Finance remains elapsed-only, with no PMS dependency at runtime. No change to Booking Register features, schema, user data, authentication, sync, production build or financial posting.
- Regression tests cover the screenshot-style amounts, full period days, forecast exclusion from cost measures, outright future periods, current-month comparison, and a real PMS engine/booking record fixture.
