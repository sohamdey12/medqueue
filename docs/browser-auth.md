# Phase 2 checkpoint 2 — browser authentication verification

**Current status (10 December 2026):** This guide is historical increment evidence. The complete 3A–3D candidate passed 73 tests, V1–V7 migrations and isolated packaged runtime verification; owner approved the technical review and final verification. Use [Checkpoint 3 verification record](checkpoint3-verification.md) for current evidence and restrictions. Do not reapply earlier patches or rerun bootstrap. The owner formally accepted checkpoint 3 on 10 December 2026 at implementation commit `acc432e0eeb56fe0cc8af32151b7dd737b3c4cb4`, with the documented findings and limitations; checkpoint 4 is unopened and requires separate authorization. Earlier instructions and pending statements below describe their original increment gate only.

**Status: formally accepted by the project owner on 10 December 2026 at implementation commit 40c02405cf7fa2898323138f8cc5597cebcabeae.** The owner authorized this checkpoint at baseline `6f92d81e1e41198fb49f7bf7dd243f28ef7f6b47`. Do not start hospital provisioning or React authentication UI. Keep the two existing database volumes. Use synthetic data and keep actual passwords, hashes, cookies, CSRF tokens and expanded Compose configuration private.

This guide records the accepted checkpoint 2 procedure at its V1–V3 baseline. For the current checkpoint 3C use [hospital provisioning verification](hospital-provisioning.md); [3B evidence](patient-profile.md) and [3A evidence](tenant-authorization.md) are historical. Do not use this guide's V3-only migration-count assertion on a newer database.

## 1. Scope and design

The Boot-managed `spring-boot-starter-security` replaces the standalone crypto dependency and retains its PBKDF2 encoder transitively. A security filter chain guards the four API operations. Login verifies the credential through an AuthenticationProvider, rotates the servlet session ID and explicitly persists the SecurityContext. The session stores an account UUID and a grant-change snapshot, never a password or hash. V3 is a read-only active membership view; V1 and V2 are unchanged. Current account and grants are loaded by verified UUID, and account deactivation or changes in the grant set invalidate the presented session on the next API request. Future commands must still authorize the actual resource; no grant-management or other business endpoint is present.

| Operation | Expected |
| --- | --- |
| GET `/api/v1/auth/csrf` | 200 token and header name; anonymous session permitted |
| POST `/api/v1/auth/login` | Exact JSON email/password; Origin and CSRF required; 200 Self or generic 401 |
| GET `/api/v1/me` | 200 Self or 401; no password/hash in body |
| POST `/api/v1/auth/logout` | Origin and current CSRF required; empty body; 204 and cookie expired |

Idle time is 30 minutes of logical inactivity; an explicitly user-triggered successful `/me` request with `X-MedQueue-Activity: user` renews idle time, while polling does not. Absolute lifetime is eight hours. New CSRF token required after login/logout. Login uses five attempts/minute per normalized login and 30/minute per backend socket peer; bounded in-memory keys expire. In local Compose, all proxied clients share the peer bucket (not a claim of distinct client IP attribution). No bearer tokens or JWTs. Cookie scope is hostname, not port; avoid simultaneous independent sessions at the same local hostname.

The default non-local configuration requires an explicit HTTPS origin (`MEDQUEUE_BROWSER_ORIGIN`) and actual TLS for API traffic. It uses `__Host-MEDQUEUE_SESSION`, Secure, HttpOnly, SameSite=Lax, Path=/ and no Domain. The explicit `local-browser` profile uses `MEDQUEUE_LOCAL_SESSION` without Secure; Compose publishes only its web port to loopback. Native development binds 127.0.0.1. Never publish the backend or management ports or use the local profile for public deployment. The eventual HTTPS proxy trust configuration is not supplied. The disposable HTTPS test is not public deployment evidence.

## 2. Build and run all tests

Run from the owner repository root in PowerShell after applying the candidate. Docker Desktop must be running in Linux container mode. This suite uses its own disposable PostgreSQL containers and never accesses either existing volume.

```powershell
Set-Location -LiteralPath 'C:\Users\deyso\Desktop\Projects\project' -ErrorAction Stop
.\backend\mvnw.cmd --batch-mode '-Dtest=*Test,*IT' clean verify
if ($LASTEXITCODE -ne 0) { throw 'Checkpoint 2 test or packaging failure. Stop here.' }
```

Expected: 24 tests (13 unit and 11 integration), zero failures/errors/skips, BUILD SUCCESS. Existing tests account for 10; new tests account for 14. The TLS case uses a temporary JDK-generated loopback certificate and truststore. It deletes the disposable files on exit. Do not publish raw HTTP responses, cookies, generated fixture credentials or stack traces containing secrets. Report test totals and field-specific failures. If a test fails, stop before rebuilding the review stack.

## 3. Existing review database guard and packaged build

Only after section 2 succeeds. No first-time setup, no volume reset and no bootstrap rerun. Recreate only the existing review backend and web services; the database stays running. V3 is applied to that existing review volume on backend startup. The foundation project is not targeted. Keep the same PowerShell window.

```powershell
$reviewOverride = Join-Path $env:TEMP ('medqueue-auth-review-' + [guid]::NewGuid() + '.yaml')
@'
services:
  web:
    ports: !override
      - "127.0.0.1:18080:80"
'@ | Set-Content -LiteralPath $reviewOverride -Encoding ascii
$review = @('-p', 'medqueue-identity-review', '-f', 'compose.yaml', '-f', $reviewOverride)
$db = docker compose @review ps -q --status running db
if ($LASTEXITCODE -ne 0 -or !$db) { throw 'Running review database required.' }
$mountJson = docker inspect --format '{{json .Mounts}}' $db
if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect review volume.' }
$dataMount = ($mountJson | ConvertFrom-Json) | Where-Object Destination -eq '/var/lib/postgresql'
if ($dataMount.Name -ne 'medqueue-identity-review_pgdata') { throw 'Wrong review volume. Stop.' }
function Get-AuthReviewCounts {
    $sql = "SELECT (SELECT count(*) FROM medqueue.account WHERE kind='SUPER_ADMIN'), (SELECT count(*) FROM medqueue.audit_event WHERE action='BOOTSTRAP_ADMIN'), (SELECT count(*) FROM medqueue.audit_event e JOIN medqueue.account a ON a.id=e.actor_id WHERE e.action='BOOTSTRAP_ADMIN' AND e.resource_id=a.id::text AND a.active AND a.kind='SUPER_ADMIN' AND a.email='admin@medqueue.example');"
    $counts = docker compose @review exec -T db psql -X -v ON_ERROR_STOP=1 -U postgres -d medqueue -Atc $sql
    if ($LASTEXITCODE -ne 0) { throw 'Read-only review query failed.' }
    return $counts
}
$before = Get-AuthReviewCounts
"Before rebuild: $before"
if ($before -ne '1|1|1') { throw 'Unexpected accepted review state.' }
docker compose @review up --build --no-deps --wait --wait-timeout 240 backend web
if ($LASTEXITCODE -ne 0) { throw 'Review service build/startup failed. Preserve volumes.' }
$after = Get-AuthReviewCounts
"After rebuild: $after"
if ($after -ne '1|1|1') { throw 'Accepted administrator/audit counts changed.' }
$migrations = @(docker compose @review exec -T db psql -X -v ON_ERROR_STOP=1 -U postgres -d medqueue -Atc "SELECT version,success FROM medqueue.flyway_schema_history ORDER BY installed_rank;")
if ($LASTEXITCODE -ne 0 -or ($migrations -join ',') -ne '1|t,2|t,3|t') { throw 'Unexpected migration results.' }
$migrations
(Invoke-WebRequest -UseBasicParsing http://127.0.0.1:18080/).StatusCode
(Invoke-RestMethod http://127.0.0.1:18080/status).status
curl.exe -s -o NUL -w '%{http_code}' http://127.0.0.1:18080/actuator/health
```

Expect `1|1|1` both times, `1|t`, `2|t`, `3|t`, homepage 200, readiness UP and public Actuator 404. The backend remains private. If Nginx cannot connect after recreating services, diagnose the review stack rather than resetting the database. Open the page at http://127.0.0.1:18080 and use the existing Check connection button. Browser login UI is deliberately not yet shipped.

## 4. Packaged API verification

Use the corrected private script [Verify-Checkpoint2Http.ps1](Verify-Checkpoint2Http.ps1) in this directory. It clears shared request headers before every request while preserving the cookie jar. It uses the local review URL only, an in-memory PowerShell cookie jar and one hidden password prompt. It prints only status/check summaries, never the password, cookie values, response payloads or CSRF tokens. Use the existing synthetic administrator password; do not create another administrator. Run in a normal non-transcribed terminal. A valid password must authenticate. The script verifies anonymous /me, CSRF and Origin failures, invalid credential response, successful login and cookie rotation, authenticated Self, stale CSRF after login, logout, old-cookie rejection and private Actuator. It does not prove actual browser cookie handling; inspect the automated HTTP/TLS suite and later browser UI tests separately. If any step fails, stop and report only the check name/status.

## 5. Review and acceptance gate

Report local Maven totals, package build, migration/HTTP statuses and before/after counts. Inspect Git diff and source before staging. Preserve V1 and V2; verify `git diff --quiet 6f92d81 -- backend/src/main/resources/db/migration/V1__foundation.sql backend/src/main/resources/db/migration/V2__identity.sql`. No commit or push is required until review. Hosted CI, dependency scanning, public deployment, full account/grant management, resource-specific authorization, WebSockets and React integration remain outside the verified scope. Checkpoint 2 is formally accepted. Checkpoint 3 requires separate owner authorization; do not begin it yet.

References: [Spring Security session persistence](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html), [CSRF](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html), [Spring Boot SameSite configuration](https://docs.spring.io/spring-boot/reference/web/servlet.html).
