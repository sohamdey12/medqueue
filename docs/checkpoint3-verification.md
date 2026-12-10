# Phase 2 checkpoint 3 — technical review and verification record

**10 December 2026 | Owner-approved technical review and verification; formal checkpoint acceptance pending.** Documentation closure only is authorized. No implementation commit, push, deployment, cleanup or checkpoint 4 work is authorized. This record describes the tested 95-file candidate before documentation closure, over accepted Git HEAD `263d9857cd53b783d368a81e8b58887836ef6eeb` on main (18 modified, 24 untracked, zero staged before closure). The four incremental source manifests and final runtime script verified the exact candidate; V1–V6 were preserved on 3D application, and V1–V7 remain unchanged during closure.

## Owner verification evidence

| Gate | Observed result on 10 December 2026 |
| --- | --- |
| 3A | 34 tests, 1m02s; V4 migration |
| 3B | 47 tests, 1m15s; populated V4→V5 |
| 3C | 64 tests, 1m56s; populated V5→V6 |
| 3D | 73 tests, 1m53s; populated V6→V7, fresh V1–V7 and repeated startup; JAR packaged |
| Source integrity | 93 pre-3D and 95 post-3D normalized Git blob hashes matched; packaged runtime rechecked 95/95 |
| Final diagnostic build | 73 tests (28 unit, 45 integration), zero failures/errors/skips, 39 Java files compiled, executable JAR, 3m03s, finished 14:04:10 IST |
| Packaged runtime | Backend and web images built (92.7s build output; cached frontend layers); database/backend/web healthy; PostgreSQL 18.7; Spring Boot 4.1.3, Java 21.0.13.1; Flyway V1–V7 all successful |
| Bootstrap | Interactive synthetic administrator created; no startup auto-bootstrap claimed |
| Isolation | `medqueue-cp3-verify-87988f180932`, volume `medqueue-cp3-verify-87988f180932_pgdata`, loopback port 28080; protected volume identities unchanged; disposable environment preserved |

All increment test gates had zero failures, errors and skipped tests. Evidence is from owner PowerShell logs, not an independent rerun by the documentation author. Diagnostic command from repository root:

```powershell
.\backend\mvnw.cmd --batch-mode '-Dmaven.compiler.showDeprecation=true' '-Dmaven.compiler.showWarnings=true' '-Dtest=*Test,*IT' clean verify
```

Packaged verification used `Verify-Checkpoint3Runtime.ps1` from `MedQueue-Checkpoint3-RuntimeVerification.zip`, verified 95 source hashes, built a temporary source copy, created a separate Compose project, and printed `CHECKPOINT 3 ISOLATED PACKAGED RUNTIME SMOKE PASSED`. Do not repeat the bootstrap or smoke run against the retained environment. Volume identity checks are not content checksums. No real patient data, credentials, raw configuration, session cookies or tokens belong in this record.

## Identity API operations

All 15 operations were exercised in the packaged workflow (paths relative to /api/v1). See [API contract](api.md) and [OpenAPI](openapi.json).

| Operation | Required access | Observed success |
| --- | --- | --- |
| GET /auth/csrf | Public | 200 |
| POST /auth/login | Public + Origin/CSRF | 200 |
| POST /auth/register | Public + Origin/CSRF | 201 |
| POST /auth/logout | Authenticated | 204 |
| GET /me | Authenticated | 200 in authenticated flow; anonymous/old session denied |
| PATCH /me | Authenticated | 200 |
| GET /hospitals | Public | 200 |
| GET /hospitals/{h}/staff | Local HOSPITAL_ADMIN | 200 |
| POST /hospitals/{h}/staff | Local HOSPITAL_ADMIN | 201 |
| DELETE /hospitals/{h}/staff/{u}/roles/{role} | Local HOSPITAL_ADMIN | 204 |
| POST /platform/hospitals | SUPER_ADMIN | 201 |
| PATCH /platform/hospitals/{h} | SUPER_ADMIN | 200 |
| POST /platform/hospitals/{h}/admins | SUPER_ADMIN | 201 |
| DELETE /platform/hospitals/{h}/admins/{u} | SUPER_ADMIN | 204 |
| PATCH /platform/accounts/{u} | SUPER_ADMIN | 200 |

Unsafe methods require the applicable Origin and CSRF checks. Smoke output showed homepage/readiness 200, public Actuator 404, anonymous Self/roster 401, missing Origin/CSRF 403, platform roster and local platform mutation 403, foreign roster and mutation 404, separate patient login, cookie/session rotation, last-admin and self-lockout 409, old sessions after revoke/regrant, deactivation and logout 401, idempotent deactivation 200. This is scenario coverage, not exhaustive OpenAPI conformance or production HTTPS verification.

## Final synthetic database and audit evidence

Accounts|hospitals|active grants|inactive accounts: `5|2|2|1` (all expected counts matched).

| Audit action | Observed count |
| --- | ---: |
| BOOTSTRAP_ADMIN | 1 |
| CREATE_HOSPITAL | 2 |
| CREATE_STAFF | 3 |
| DEACTIVATE_ACCOUNT | 1 |
| GRANT_ROLE | 4 |
| REGISTER_PATIENT | 1 |
| RENAME_HOSPITAL | 1 |
| REVOKE_ROLE | 2 |
| UPDATE_OWN_PROFILE | 1 |
| Total | 16 |

Audit rollback and concurrent invariants are covered by the disposable PostgreSQL integration suite, not exhaustively repeated in the packaged smoke run.

## Approved technical findings

References below are relative to backend/src/main/java/com/medqueue/ for production Java, backend/src/test/java/com/medqueue/ for IT, and backend/src/main/resources/db/migration/ for SQL. Line numbers refer to the tested candidate. Review: conditional technical pass in the synthetic loopback scope; zero identified critical/high blocking defects, three medium and five low observations. Not a penetration test or production certification.

| ID | Severity | Evidence and disposition |
| --- | --- | --- |
| MQ-CP3-01 | Medium | Anonymous CSRF session allocation not independently throttled: identity/web/BrowserAuthController.java:64–68; BrowserSecurityConfiguration.java:79,95–97; identity/application/LoginLimiter.java:9–29. Add bounded allocation and trusted proxy traffic controls before public exposure; load test. |
| MQ-CP3-02 | Medium | Trusted runtime DB credential: V2__identity.sql:68–70; V6__hospital_staff_provisioning.sql:85–105,203–209; V7__account_deactivation.sql:36–68. Narrow functions take actor UUID from trusted application; not RLS. Compromised runtime credential outside supported invariant. |
| MQ-CP3-03 | Medium | Large OFFSET/exact count costs: identity/application/DirectoryPage.java:9–13; identity/infrastructure/IdentityDirectory.java:17–37; identity/web/IdentityDirectoryController.java:74–81. Measure budgets and consider bounded offsets/cursors/indexes; not SQL injection. |
| MQ-CP3-04 | Low | Concurrent request tests do not force every interleaving: identity/web/BrowserAuthenticationIT.java:1102–1131,1171–1185. Add deterministic lock contention tests. |
| MQ-CP3-05 | Low | Shared mutable integration fixtures: identity/web/BrowserAuthenticationIT.java:37,64–94,1133–1144,1156–1168. Keep sequential tests; improve isolation before parallel execution. |
| MQ-CP3-06 | Low | Sole-platform-admin test overlaps self-deactivation guard: V7__account_deactivation.sql:42–51; identity/web/BrowserAuthenticationIT.java:1156–1168. Observable invariant verified; explicit count branch not independently exercised by that test. |
| MQ-CP3-07 | Low | Documentation closure: PROJECT_ROADMAP.md:3; docs/account-deactivation.md; docs/security.md:84–86; docs/api.md:46–50. This documentation patch records current evidence and labels historical guides; pending owner application/review before commit. |
| MQ-CP3-08 | Low | Jackson deprecations diagnosed (below). Owner accepted deferral; no immediate security defect indicated. Modernize in a dedicated regression-tested change before incompatible dependency upgrade. |

### Compiler diagnostics (MQ-CP3-08)

56 warnings, all `tools.jackson.databind.JsonNode.isTextual()` or `asText()`: BrowserAuthController.java 4 (92–98), ProfileController.java 5 (47–106), ProvisioningController.java 10 (46–159), BrowserAuthenticationIT.java 37 (126–1057). No deprecated Spring Security, JDBC or transaction API was reported by this build. No warnings suppressed and no dependencies changed. Future modernization should evaluate `isString()`, `asString()` and strict `stringValue()` semantics, preserving validation and avoiding accidental coercion; rerun all regression tests. Diagnosis complete; remediation deferred by owner approval.

## Engineering decision and remaining limits

The application rechecks actor version and tenant scope inside privileged write transactions. Shared advisory lock 73921001 plus relevant row locks serializes rare admin writes to simplify multi-hospital last-admin checks. Mutations, authorization version changes and audit records commit together. This trades administrative write concurrency for simpler correctness, not a guarantee against arbitrary direct SQL or future lock order changes. Old sessions are rejected on subsequent access, not proactively evicted; already authorized in-flight reads may finish. No distributed session store or WebSocket disconnection is implemented. Newly created hospitals may initially have zero admins. Future unresolved clinical commitment guards must precede scheduling and booking. Hosted CI, dependency/image vulnerability scans, public HTTPS/proxy traffic controls, performance/load and full browser end-to-end tests remain unverified; React authentication and administration screens are checkpoint 4 or later. Keep both existing databases and the disposable environment; no cleanup without separate approval.

## Closure gate

Owner approved final verification and non-blocking warnings and authorized documentation closure only. Application code, dependencies, OpenAPI JSON, all seven migrations and all 73 tests must remain unchanged. No new test or runtime claim is made for the documentation-only patch. Next: owner verifies documentation patch, separately authorizes local implementation commit, then formal acceptance and documentation-only acceptance commit. Checkpoint 4 remains unopened throughout this gate.
