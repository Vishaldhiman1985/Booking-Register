# Native PMS development — step 1

Baseline: the verified Play Store recovery branch at commit
6e7735c7808b56e0c2080e50199ec20e9ba0e2d5 (version code 20, version
1.0.19-recovery-test).

The four-button footer is enabled only in the existing isolated staging package.
The chart and current summary tiles remain mounted and functional, with their
existing observers, calculators and data sources. The Finance section is a native
empty view for the next approved implementation step; no standalone finance
activity, database or calculations are imported. Reports invokes the existing
revenue, occupancy and balance screens. More invokes the existing Menu.

A normal tab switch does not restart the dashboard or recreate the chart.
Existing behavior on activity or process recreation is unchanged. The original
header and Menu remain available, and production UI is unchanged.

## Device review
- Login using the existing staging account.
- Confirm the four labelled icons are visible above the system navigation.
- Scroll the booking chart to a different date and room; switch to Finance,
  Reports and back. Verify the booking chart retains its position.
- Check existing Revenue, Occupancy and Balance tiles and the same reports
  through the Reports footer action.
- Verify More opens the unchanged menu, and Android Back returns to Bookings
  from the native Finance/Reports sections.
- Verify room selection, booking creation/editing, sync and food flows behave
  exactly as before.
