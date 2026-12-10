# Checkpoint 3D — Account deactivation candidate

**Current status (10 December 2026):** This guide is historical increment evidence. The complete 3A–3D candidate passed 73 tests, V1–V7 migrations and isolated packaged runtime verification; owner approved the technical review and final verification. Use [Checkpoint 3 verification record](checkpoint3-verification.md) for current evidence and restrictions. Do not reapply earlier patches or rerun bootstrap. The owner formally accepted checkpoint 3 on 10 December 2026 at implementation commit `acc432e0eeb56fe0cc8af32151b7dd737b3c4cb4`, with the documented findings and limitations; checkpoint 4 is unopened and requires separate authorization. Earlier instructions and pending statements below describe their original increment gate only.

Owner verified 64/64 3C tests on 10 December 2026. This increment is not accepted. Apply only over the exact uncommitted 3C tree at accepted HEAD `263d9857cd53b783d368a81e8b58887836ef6eeb`.

`PATCH /api/v1/platform/accounts/{u}` accepts exactly `{"active":false}` with the existing Origin, CSRF and session requirements. Only SUPER_ADMIN can perform it. The target UUID is explicit; caller comes from the verified session. No reactivation or deletion endpoint. 200 returns `{id,active:false}`; retries on inactive accounts are no-ops. Wrong role is 403, missing target 404, self-lockout or last-admin violation 409 LAST_ADMIN. Malformed input 400, missing/invalid session 401, invalid Origin/CSRF 403, wrong media 415, storage/audit failure 503.

Application transaction takes advisory lock 73921001 before actor/target/hospital locks and rechecks the actor's version/grants. The narrow V7 function rechecks the actual actor and target and locks the affected hospitals in UUID order. Every active HOSPITAL_ADMIN membership of the target must have another active password-backed administrator, including inactive hospitals. Self-deactivation is always denied, and the last active platform administrator cannot be disabled. Membership rows remain unchanged for history. The account active change invokes the existing V6 version trigger. Audit DEACTIVATE_ACCOUNT commits atomically with that change. Inactive repeat does not add an event or change version. PUBLIC EXECUTE is revoked; no active-column UPDATE grant.

Trade-off: coarse locking serializes privileged administrative writes across tenants but makes cross-hospital invariants straightforward. This is not RLS, nor a guarantee against direct owner SQL or compromised runtime credentials. Sessions are rejected on next request; no eager cancellation/socket revocation. Future clinical unresolved-commitment guards must be added before scheduling/booking ships. Hosted CI, dependency scanning, deprecation diagnostics, full packaged runtime and final security review remain pending.

Apply via the supplied `Apply-Checkpoint3D.ps1`. With Docker Desktop running, execute from repository root:

```powershell
.\backend\mvnw.cmd --batch-mode '-Dtest=*Test,*IT' clean verify
if ($LASTEXITCODE -ne 0) { throw 'Checkpoint 3D test or packaging failed. Stop.' }
```

Expected 73 tests (28 unit, 45 integration), zero failures/errors/skips and BUILD SUCCESS. New cases cover idempotence, stale cookies even after operator reactivation, input and authorization, last platform administrator, multi-hospital protection including inactive hospitals, competing platform deactivations, deactivation versus grant revocation, competing same-target requests, audit rollback and function privilege restrictions. Existing populated V6→V7 row preservation added to bootstrap setup. All tests use disposable PostgreSQL. Stop for review; do not deploy, stage, commit, push, modify existing volumes or start checkpoint 4.
