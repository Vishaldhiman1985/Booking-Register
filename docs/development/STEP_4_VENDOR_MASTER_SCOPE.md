# Step 4 — Property-wise Vendor Master
Owner approved 2026-12-08, Constitution v1.1. Step 3 accepted for development progression only with all limitations in STEP_3E_CONSOLIDATED_VERIFICATION.md. Verified application 5c9980d109fb1b1d33af4d4994a9836e1379c9f0, CI 48009267323, 574 tests. Physical acceptance at end of Step 5.

## Approved policies
- Stable generated property-scoped vendor ID, organization/property isolation; no move/reuse/merge/hard delete. Same supplier across properties permitted. All Properties authorized read only, concrete property for writes.
- Mandatory name and property. Optional contact person, mobile, alternate mobile, email, address, state where applicable, credit days, notes, multiple expense classifications. GST registration REGISTERED/UNREGISTERED/UNKNOWN; GSTIN mandatory if registered. Optional PAN restricted. Active/archive/reactivate. No bank details yet. Format checks not statutory verification.
- Catalogue stable type codes; exclude HC01 Manpower, respect category activation and explicit type OFF; allow default-hidden types for deliberate vendor assignment if parent active. Preserve historical references when disabled; reconcile preview/backend eligibility before downstream use.
- Duplicate ID rejected; same normalized name, phone or GSTIN within property prompts explicit review, archived match offers reactivation. No blanket uniqueness on those fields, no automatic merge. Archive blocks new transactions but preserves historical references and legitimate settlement.
- Active OWNER/MANAGER with explicit property READ/MANAGE grants, separate restricted tax identifier grant and financial grant for opening preparation; other staff denied until later approval. Transactional reauthorization, exact replay, revision conflict, audit history, bounded inputs/reads, direct-client deny. No implicit grant escalation.
- Opening preparation only, separate from master: unknown vs explicit zero, exact nonnegative paise, liability and advance separately, effective date, reference and audit reason. No ledger posting, running editable balance, payment, tax or expense creation. Common financial engine remains sole authority.
- Native Views in existing shell universal menu, unchanged five footer destinations, lazy synthetic DEMO preview, search name/mobile/authorized GSTIN, active/archive/classification filters, bounded pagination, detail/add/edit/archive/history, opening preparation, state/rotation/draft/scroll restoration, accessible controls. No actual hotel writes, statements/payments reserved Step 7.
- Demo Auth/Firestore loopback emulator only. Real grants/session/cache isolation, reviewed API/repository, migration/rollback, Step 2 financial prerequisites and operational rollout remain separate. No deployment or production changes.

## Checkpoints
4A Resolve and inspect legacy sources/tests and financial contracts; document reuse and deviations and DTO/identity/permission/history contract before application coding. Stop if reference unavailable.
4B Pure vendor domain and scoped preview, validation, duplicate acknowledgment, catalogue eligibility, revision/archive/history tests.
4C Authenticated emulator repository, transactional grants, replay/revision, duplicate safety, redaction, bounded reads/history/default deny.
4D Opening preparation exact money, separate financial grant, unknown/zero/liability/advance, no posting.
4E Native staging preview, lazy shell, UI/state/search/performance/regression.
4F Consolidated automated evidence, downloaded XML/logs/APK checksums/package/project/signature, scope/protected refs, limitations and owner progression acceptance. Physical group review after Step 5 unless earlier risk requires it.

Owner explicitly approved complete scope, all internal implementation/testing/debugging, meaningful updates without intermediate approvals except genuine blockers. No Step 5 implementation or release authorization.
