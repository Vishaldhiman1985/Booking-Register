# Finance integration — Phase 1: staging navigation checkpoint

## Source checkpoints
- Booking Register recovery/Play Store base: 6e7735c7808b56e0c2080e50199ec20e9ba0e2d5 (code 20, 1.0.19-recovery-test).
- Finance DEV source: 96753afcf68b7f5d3c20c17100dbea088441c130.
- Branch: working-integrated-finance-1.

This is deliberately a staging-only navigation preview, not a production-ready financial ledger or a data migration. Release still has its original launcher, application ID, database, billing, revenue, Firebase and synchronization logic; the Finance tile is GONE outside staging. Standalone Finance DEV retains its original offline safety gate and package. Only the Java/Kotlin, assets and resources of Finance DEV are included in the staging source set; the standalone Finance application and launcher manifest are not merged into staging.

## Validation
The staging APK is com.bookingregister.app.staging. Sign in with a staging owner account to show Finance beside Revenue; tapping it re-verifies current hotel access and opens Finance inside the same app. Back returns to the existing chart. Initially the local preview is bound to one verified owner/hotel to prevent a different account opening the unscoped local Finance stores. After process death, reopen through the Booking Register dashboard. The preview requires an online access check on entry. It is not safe for production or shared staff use.

The existing production and standalone DEV APKs have different application IDs and must not be uninstalled or cleared. Existing standalone DEV records are not silently imported. Staging data stays local pending the approved property/sync work. The GitHub Actions workflow builds and tests this checkpoint only and uploads only the staging APK; it does not deploy Firebase or publish to Play Store.

## Deferred phases
1. Replace local preview scope with verified account/property ownership, using Booking Register managed-property IDs and the existing login.
2. Read existing revenue/occupancy/OTA/GST/TDS/TCS reporting facts; no new booking calculation or duplicate revenue/expense entry.
3. Finance-specific record sync, authorization, transactional conflict/idempotency handling and offline outbox.
4. Connect existing approved Finance analytics and verify reconciliation across devices/properties.
5. Plan any DEV record migration separately; no destructive migration or production deployment is authorized.
