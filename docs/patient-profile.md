# Phase 2 checkpoint 3B — patient registration and own-profile candidate

**Current status (10 December 2026):** This guide is historical increment evidence. The complete 3A–3D candidate passed 73 tests, V1–V7 migrations and isolated packaged runtime verification; owner approved the technical review and final verification. Use [Checkpoint 3 verification record](checkpoint3-verification.md) for current evidence and restrictions. Do not reapply earlier patches or rerun bootstrap. The owner formally accepted checkpoint 3 on 10 December 2026 at implementation commit `acc432e0eeb56fe0cc8af32151b7dd737b3c4cb4`, with the documented findings and limitations; checkpoint 4 is unopened and requires separate authorization. Earlier instructions and pending statements below describe their original increment gate only.

**Historical 3B automated gate passed; full checkpoint not accepted.** The owner passed all 47 tests on 10 December 2026 (1m15s, zero failures/errors/skips, executable JAR). Use [current 3C verification](hospital-provisioning.md), not the 47-test historical assertion, after applying 3C. Owner authorized 3B after the 3A patch passed all 34 tests on 10 December 2026. The actual Git baseline remains `263d9857cd53b783d368a81e8b58887836ef6eeb`; 3A is applied but uncommitted. Apply the incremental 3B patch over that exact working tree, not over a clean accepted commit alone. V1–V4 must remain byte-identical. Do not deploy, stage, commit, push, touch either persistent database or start checkpoint 4.

## Contract and decisions

| Operation | Expected behaviour |
| --- | --- |
| POST /api/v1/auth/register | Public; exact Origin + header-only CSRF; exactly email, displayName, password; 201 Profile {id,displayName}, Location /api/v1/me after separate login |
| Duplicate or unavailable normalized email | 409 ACCOUNT_UNAVAILABLE; no account takeover, no mutation or audit row |
| Invalid body / unsupported media | 400 / 415; reject extras, duplicate keys, trailing JSON, malformed Unicode, query parameters, oversized inputs |
| Excess registration attempts | 429 Retry-After; separate bounded limiter from login |
| PATCH /api/v1/me | Authenticated, exact Origin and current CSRF; {displayName} only; 200 Self for current account |
| Anonymous or invalidated session with valid CSRF on PATCH /me | 401 AUTH_REQUIRED; an invalid Origin or CSRF request may be rejected first with 403 |
| Identity service or audit failure | Generic 503; transaction rolls back |

Registration is patient-only and does not establish or switch a login. The relative Location is the self endpoint after logging in as the created account, not a public account lookup. Use the existing identity email syntax and normalization; no mailbox verification or recovery. Raw field bounds are Java UTF-16 units: email 254, displayName 80 and password 12–128; names are trimmed and must not be blank. No controls in names/emails, no internal whitespace in normalized email, well-formed Unicode. Password whitespace is significant. Both routes use concrete application/json, strict duplicate/trailing checks and a 4096-byte backend limit; the Nginx limit remains 4 KiB. Existing session filters apply no-store, Origin and CSRF. The current idle-renewal mechanism is unchanged. No account kind, role, hospital, email, password, active flag or other account ID can be updated through the profile route.

Registration uses the existing PBKDF2 encoder and the unique email constraint with ON CONFLICT DO NOTHING; no select-then-insert race. The fixed-window registration limiter is separate from login, 5 structurally valid attempts per normalized email per minute, 30 per socket peer, bounded to 4096 keys per map. Proxy-peer sharing and unavailable-email enumeration via 409 remain limitations. No email verification, recovery, public deployment or CAPTCHA is claimed. Synthetic data only.

Profile writes run under READ COMMITTED, lock only the actor's active account row, recheck the verified identity/grant snapshot, and update only display_name. The transaction records a coded audit event for a real change; same-value retries are no-ops. Registration records the newly created patient as actor/target, not proof of mailbox ownership. V5 preserves the bootstrap audit shape, adds two self-account audit actions and grants only UPDATE(display_name). No new table-wide UPDATE, membership/hospital or audit read/update/delete privilege. A failed audit insert rolls back the mutation. Future grant/deactivation operations must respect the account-row lock; already authorized in-flight requests may finish. Full revocation semantics, privileged provisioning and last-admin locks remain 3C/3D. Actual browser UI is checkpoint 4.

## Automated verification gate

Apply the supplied incremental patch only after its exact pre-3B manifest passes. The package's PowerShell script checks the accepted Git HEAD, no staged changes, all normalized source blob hashes and file inventory against the tested 3A source, patch checksum, accepted migration byte hashes before/after, and the expected final source manifest. It does not add to the Git index. It stops on unexpected state; never use reset/clean to force a patch.

Run the following from the owner's repository root in PowerShell with Docker Desktop in Linux container mode:

```powershell
& {
    $ErrorActionPreference = 'Stop'
    Set-Location -LiteralPath 'C:\Users\deyso\Desktop\Projects\project'
    .\backend\mvnw.cmd --batch-mode '-Dtest=*Test,*IT' clean verify
    if ($LASTEXITCODE -ne 0) { throw 'Checkpoint 3B automated verification failed. Stop here.' }
}
```

Expected 47 tests (23 unit, 24 integration), all 34 prior test methods retained and 13 added: five input validation unit tests, eight real HTTP/PostgreSQL tests. New cases cover patient-only registration, separate login, generic duplicates including inactive/staff/walk-in, credential whitespace, strict body/Origin/CSRF, competing registrations, bounded independent throttling, all three account kinds editing only their own names, concurrent same-value retries, audit-failure rollback, disabled accounts and least-privilege migration checks. Existing bootstrap integration setup now upgrades a populated V4 database to V5 and compares all prior identity/hospital/grant/audit rows without printing hashes. Fresh V1–V5 migration and repeat startup remain in the HTTP suite. Existing 34 regression test methods are unchanged; only bootstrap setup is strengthened and the integration suite extended.

The entire test suite uses disposable PostgreSQL databases, not the accepted review or foundation volumes. Never publish actual credentials, tokens, hashes, raw response bodies, expanded Compose configuration or test database secrets. Report test totals, failures and build result only. Hosted CI, dependency scanning and compiler deprecation diagnostics remain unverified. Stop for review after the test gate. Do not start any persistent stack or execute V5 there until the complete checkpoint is reviewed. Do not start checkpoint 4.
