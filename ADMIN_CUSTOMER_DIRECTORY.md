# Booking Register — add information to the existing admin

Owner scope: retain the real admin's current design and controls. Add organisation
name, registered owner/contact, managed property names and room counts, contact/
property search and a manual WhatsApp button to the existing hotel cards.
Mandatory registration and custom-domain setup are deferred.

## Safety boundary

Baseline: original Play Store default branch commit
`6e7735c7808b56e0c2080e50199ec20e9ba0e2d5`.
Feature branch: `codex/admin-customer-directory`.

The only changed original files are `admin/index.html` (extra fields inside the
existing card) and `admin/app.js` (optional asynchronous read-only enrichment).
The original `admin/styles.css`, Android app, existing functions, subscription
write/import controls and their endpoint payloads, Firestore rules, data model,
project aliases and existing deployment config are unchanged. No redesign,
extra admin application or existing code replacement. The original account
list remains authoritative and usable if the new module or endpoint fails.
Details are painted in place without reinitialising an existing subscription
form; logout and refresh cancel stale requests. No auto-send or data import
is introduced.

## Additional files and data contract

- `admin/customer-details.mjs`: optional rendering, search fields and paginated
  loading of new fields, on existing admin cards. No direct database access.
- `admin-directory-functions/`: independent callable,
  `listAdminCustomerDirectory`. No existing functions are edited.
- `firebase.admin-directory.emulator.json`: local-only demo Functions/Auth/
  Firestore configuration. Explicit demo project required; no Hosting config.

Existing Android source establishes that:
- `hotels/{hotelId}.hotelName` is the Organisation Name field; `phone` is
  organisation contact, not necessarily the registered owner's mobile.
- `hotelAccounts/{hotelId}` is the existing customer account, which can have
  multiple properties. Owner email/UID are from current account records;
  Auth displayName/phoneNumber and existing owner member displayName are used
  when present. Owner mobile and organisation contact are separately labelled.
- Non-deleted `managedProperties` and `rooms` under the corresponding hotel
  document establish actual property names and room counts via propertyRemoteId.
  Listed rooms exclude retired/deleted rooms, include disabled rooms (labelled),
  and show unmatched/legacy rooms separately. An unknown number is not zero.
  The directory never creates properties, merges accounts by name, or imputes
  missing customer details.
- WhatsApp button uses valid stored international or Indian mobile numbers
  (ten-digit Indian format assumes +91). The registered owner number takes
  precedence; the organisation contact is the separately labelled fallback.
  Clicking opens a chat with no automatic message or pre-filled text; the
  administrator manually chooses and sends a message. Missing/invalid numbers
  disable the button. WhatsApp registration/consent cannot be inferred.

## Access and production guard

The new callable requires the signed platformAdmin boolean claim, the current
Auth user's matching live claim, enabled state and token-revocation check.
Regular hotel owner/manager/staff and revoked administrators are denied.
Existing email-allowlisted admins may require a separately authorised claim;
that does not alter their existing admin login. No claims were changed.

The declared dedicated staging service account must be provisioned and
independently verified to have read-only Firestore and necessary Auth lookup
permissions (never Editor/Owner, writer or Auth admin). Server SDK bypasses
Firestore rules; read-only IAM is mandatory before a real deployment.
The code projects only required fields, limits/paginates reads and has no
database/auth mutation, bookings, payments or guest data access.

Both the demo integration test and function have strict runtime project guards:
only local demo emulators or the explicit staging project can run the new
callable. Production is blocked. The existing admin app.js production web
configuration is unchanged, so **do not open or deploy an unstaged copy for
staging tests**. The DOM test replaces every Firebase adapter with a synthetic
fixture; it never loads the original CDN imports or connects to any cloud.

## Verified local tests (2026-12-08)

From the repository root:
```sh
cd admin-directory-functions
npm ci --ignore-scripts
npm test
npm run check
cd ..
ADMIN_DIRECTORY_DIRECT_HANDLER=1 npx -y firebase-tools@latest emulators:exec --project demo-booking-register-admin-directory --config firebase.admin-directory.emulator.json --only auth,firestore "node admin-directory-functions/test/emulator.integration.js"
```

- Sixteen unit/DOM tests passed. Existing list renders before details;
  optional-report errors or absent module do not break it; subscription edits
  remain; original synthetic Save payload preserved; search, safe text/URLs,
  missing mobile, unavailable counts, stale logout, pagination, permissions,
  runtime isolation and room lifecycle counts verified.
- Real callable's direct handler passed with isolated local Auth/Firestore
  emulators, 21 synthetic accounts, two pages, denied ordinary and revoked
  administrators, unchanged synthetic account and inventory records.
  Functions HTTP emulator registered the callable but runtime Unix socket
  creation was blocked by this environment, so HTTP transport is not verified.
- Node syntax/SDK import passed; dependency audit reported zero known
  vulnerabilities. Tests used local Node 24; target is Node 22, so exact
  runtime and full browser/HTTP checks remain release gates.
- No cloud access, real customer records, live WhatsApp, deployment, DNS
  change, Android build/install or production/default/safety-branch changes.

## Release gates

1. Verify isolated branch and local regression evidence.
2. Before any staging cloud deployment, explicitly configure a verified staging
   web-app only, and provision the dedicated read-only IAM identity; confirm
   scoped admin claims and negative access cases. Run actual client/HTTP and
   browser tests using synthetic records and both admin versions.
3. Only after the above succeeds and a production release is deemed safe,
   review production-specific project guard and read-only runtime IAM. Deploy
   only the named new callable and the existing Hosting site with the narrow
   approved admin changes (never generic functions/rules deployment). Do not
   change Android or migrate/import customer records. Retain a previous Hosting
   release for rollback; first verify original login, account list/control
   functionality, and extra detail availability. Do not introduce mandatory
   registration requirements or force app updates.
4. Domain setup is separate.

This increment is not deployed.
