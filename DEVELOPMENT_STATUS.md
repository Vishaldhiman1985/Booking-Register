# Development status — 2026-12-07
Constitution v1.0. Owner initiated planned rebuild; this initial checkpoint establishes documentation only. No feature code authorized by this checkpoint.

## Verified baseline
- Repository Vishaldhiman1985/Booking-Register.
- Default and default safety ref: 6e7735c7808b56e0c2080e50199ec20e9ba0e2d5.
- Prior integration and its safety ref: 9c635d9527f71b891fc4b61afb9cec8d59589448.
- Independent Finance reference: 96753afcf68b7f5d3c20c17100dbea088441c130.
- New development branch codex/pms-native-rebuild-v2 started at original baseline 6e7735c7808b56e0c2080e50199ec20e9ba0e2d5. The current documentation commit is obtained from the actual branch head, not guessed.
- Source inspection: app/build.gradle.kts defines staging suffix .staging (base com.bookingregister.app, version code 20); staging google-services.json selects booking-register-staging and com.bookingregister.app.staging; staging manifest labels Booking Register Staging. Main config and .firebaserc default select production booking-register-aadd3. Explicit project selection required; source verification is not runtime verification.

## Current milestone
Step 0 in progress. Safety branches verified and documentation established. Original application source, Firebase rules, functions and deployments unchanged. No new Android tests, runtime checks, performance measurements, APK build, device installation or owner device acceptance in this documentation checkpoint. Previous integration CI is not evidence for this new branch.
Files added: AGENTS.md, DEVELOPMENT_CONSTITUTION.md, DEVELOPMENT_ROADMAP.md, DEVELOPMENT_STATUS.md.
Detailed architecture, design, financial and performance specifications to be approved at corresponding milestones; initial engineering budgets are proposals subject to measured baseline.
Risks: production is CLI default; previous staging data must not be destroyed; existing auth, data scope and booking behavior need runtime verification. No direct device access assumed.

## Next action
Complete Step 0: inspect environment-dependent code, establish staging verification workflow, build and verify baseline APK, request Moto G64 connection and in-place installation, verify original flows and baseline performance without destructive changes. Then present Step 1 shell architecture and acceptance criteria for owner approval. Do not import previous Finance workspace. No production deployment.
Recovery point: safety/default-before-native-rebuild-2026-12-07; prior Finance reference safety/finance-native-parity-2026-12-07.
