# Phase 2 checkpoint 3A — read-only tenant authorization evidence

**Current status (10 December 2026):** This guide is historical increment evidence. The complete 3A–3D candidate passed 73 tests, V1–V7 migrations and isolated packaged runtime verification; owner approved the technical review and final verification. Use [Checkpoint 3 verification record](checkpoint3-verification.md) for current evidence and restrictions. Do not reapply earlier patches or rerun bootstrap. The owner formally accepted checkpoint 3 on 10 December 2026 at implementation commit `acc432e0eeb56fe0cc8af32151b7dd737b3c4cb4`, with the documented findings and limitations; checkpoint 4 is unopened and requires separate authorization. Earlier instructions and pending statements below describe their original increment gate only.

**Local automated gate passed on 10 December 2026; checkpoint 3 not yet accepted.** This is the historical 3A guide (34 tests at V4). For the expanded working candidate use [checkpoint 3C](hospital-provisioning.md); [checkpoint 3B](patient-profile.md) is historical. Owner authorized checkpoint 3 from `263d9857cd53b783d368a81e8b58887836ef6eeb`. Do not start checkpoint 4. This increment adds two reads and a reusable exact role/scope policy before privileged writes are introduced. At this increment registration, profile changes, facility provisioning, staff grants/revocation, account deactivation, last-admin locks and transactional audit extensions remained open. No public deployment or new infrastructure.

## Contract

| Request | Expected |
| --- | --- |
| GET /api/v1/hospitals?page=0&size=20 | 200 active public hospitals only |
| GET /api/v1/hospitals/{h}/staff | 401 when anonymous |
| Same staff route, signed-in caller without any active HOSPITAL_ADMIN grant | 403 |
| Same staff route, admin elsewhere or unknown hospital | 404 |
| Same staff route, active local admin | 200 scoped roster |
| Invalid query, duplicate query key, invalid UUID or role | 400 (for authorized request validation) |
| Unimplemented grant mutation | Denied by default |

The repository returns only allowed fields. Count and page are scoped by the same persisted hospital UUID. Stable ordering: lowercase name/id for hospitals; lowercase display name/userId/role for staff. Staff active status is membership AND account active. Lists use zero-based page, size 1–100, default size 20 and filtered total, including on an empty page. The service re-reads current identity and grants and uses one PostgreSQL read-only REPEATABLE READ transaction for authorization, count and page. No cached grant is accepted as authorization. An in-flight read before revocation can complete on its snapshot; later snapshots must see the change. Existing sessions are invalidated on subsequent API access when the active grant set differs. Eager invalidation, revoke/regrant epoch protection and write-side locking are not yet delivered.

V4 adds SELECT on two narrow views only. V1, V2 and V3 remain immutable. No new direct hospital/membership rights, no changes to account or audit rows. Application-level tenant checks remain necessary; this is not PostgreSQL row-level security.

## First verification gate — disposable tests only

Run in PowerShell at the owner's repository root after applying the patch. Ensure Docker Desktop is running in Linux container mode. Existing review/foundation volumes are not used by these Testcontainers tests.

```powershell
& {
    $ErrorActionPreference = 'Stop'
    Set-Location -LiteralPath 'C:\Users\deyso\Desktop\Projects\project'
    .\backend\mvnw.cmd --batch-mode '-Dtest=*Test,*IT' clean verify
    if ($LASTEXITCODE -ne 0) { throw 'Checkpoint 3A automated verification failed. Stop here.' }
}
```

Expected 34 tests: 18 unit and 16 integration (24 previously passing tests plus five new unit and five new integration tests), zero failures, errors or skips. New tests use real HTTP and PostgreSQL, test-only synthetic fixtures and exact role grants. They cover active-only public directory, pagination and invalid queries, 401/403/404/200 role isolation, forged role/scope headers, minimal roster fields, multiple grants, inactive memberships/accounts, grant and hospital deactivation, old-session rejection and migration privileges. A valid CSRF request to the unimplemented staff mutation is still denied. Existing 24 tests remain in the suite. No runtime passwords, database URLs, hashes, cookies or CSRF tokens should be shared.

**Recorded owner result:** 34 tests, zero failures/errors/skips, BUILD SUCCESS and executable JAR in 1m02s. Both disposable V1→V4 and fresh V1–V4 migration paths succeeded. No packaged deployment was performed. The owner authorized 3B; continue with the [3B candidate guide](patient-profile.md). Do not stage, commit, push or deploy the partial checkpoint. Both existing applications can remain running. Hosted CI execution remains unverified.

## Interview explanation

Why not trust a role in the session? A role is scoped to a specific hospital and can change after login. A fresh account/grant read and a hospital-bound resource query within a consistent read transaction avoid using stale privileges and prevent an administrator at hospital A from listing hospital B's staff. The transaction provides a consistent snapshot, not a promise of instant cancellation of requests already in flight. The later write-side commands need stronger locking and transactional audit.
