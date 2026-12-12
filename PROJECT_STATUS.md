# Project status

## 12 December 2026 · Render Free candidate awaiting owner review

Built the root Render image against c1bb46b with `docker build -f Dockerfile -t medqueue-render-review:verified .`. Frontend `npm test` passed 94 cases and `npm run build` passed. The Node isolation and safe-reporter suites passed all eight cases. The full 201-case count below remains the historical baseline. The Docker build ran the Maven package lifecycle. The 85-case integration run and 14 Chromium scenarios were not repeated in this candidate check.

`python infrastructure/render-verify.py` passed on a fresh TLS-enabled PostgreSQL 18.7 container and a 512 MiB application container. Verified all 12 successful migrations, DB-backed readiness, anonymous 401, secure HttpOnly session cookie, CSRF and foreign-origin rejection, deep-link fallback, missing asset and management 404s, HSTS, CSP and the 4 KiB body limit. Docker reported 184.2 MiB after the smoke requests. Peak load, managed edge behavior, live Neon and the operator bootstrap on Neon remain unmeasured. Earlier local attempts identified a Windows stdin issue, internal network publication behavior and Spring's guard against trusting forwarded headers. Each fixture used new resources.

Interview trade-off: spending a TLS handshake on the loopback hop lets Spring validate secure transport independently while Render operates the public certificate. The public OTP provider remains disabled for the portfolio service. Next milestone is owner review of the [deployment candidate](docs/render-free.md) before release or database writes. Suggested commit: `build: package MedQueue for Render Free with verified Neon TLS`.


## 12 December 2026 · Patient onboarding, recovery and directory metadata

V12 preserves earlier account and hospital data and adds patient contact details, hospital location and doctor qualifications. Administrators can maintain metadata for existing directory entries. Registration requires an approved email or SMS challenge. Email-verified patients can separately verify a recovery phone. Older patients can enroll contact details with their current password. A password reset invalidates previous sessions and consumes its recovery grant.

Twilio Verify manages code issuance and checking for both channels. Email delivery uses the Verify service's SendGrid integration. This keeps OTPs out of application storage and makes provider availability a dependency for onboarding and recovery. The isolated browser suite uses a private HTTP fixture with synthetic codes. Live delivery still requires configured provider credentials and an authorized test recipient.

**Verification environment.** Docker Desktop's API timed out during interactive bootstrap of isolated project `medqueue-4d-7674472f67ea67c336a2b5ce`. The owner requested keeping Docker running. Retained the project and ended the unresponsive verification clients. The native fallback used new password-protected, loopback-only PostgreSQL 18.7 clusters and stopped only those test servers. Its Chromium run used the packaged JAR, built frontend, synthetic Verify HTTP service and a local test gateway. It did not exercise the final Compose and Nginx configuration. The isolated Compose runner now saves before/after inventories and identifies missing resources on a failed preservation check.

| Command or check | Evidence |
| --- | --- |
| `npm run build` and `npm test -- --maxWorkers=2` in frontend | Strict TypeScript and production build passed. All 94 tests passed. |
| `node --test e2e/scripts/isolation.test.mjs e2e/scripts/safe-reporter.test.mjs` | Eight passed. |
| `mvnw.cmd -DskipTests package` in backend | Executable JAR built. |
| `mvnw.cmd "-Dtest=*Test,*IT" verify` in an isolated copy | 85 passed, zero failures, errors or skips. Only the test database startup/connection was substituted with fresh native PostgreSQL 18.7. Populated upgrade through V12, verified-phone enrollment, OTP recovery and prior-session invalidation passed. Evidence in `%TEMP%/mq-final-backend-k97wtyuc/maven.log`. |
| `node node_modules/@playwright/test/cli.js test` on the isolated native stack | 14 discovered, 14 passed. Patient registration, wrong-code handling, SMS reset, booking and queue tracking; doctor queue transitions; receptionist booking; clinical-staff session access; hospital administrator and platform administrator provisioning and isolation. Synthetic HTTP delivery for email and SMS. Evidence in `%TEMP%/mq-final-browser-rz73thdv/browser-results.json`. |

The populated-upgrade regression now compares all pre-existing hospital columns and asserts that existing locations start unknown. The browser test targets the exact code input. An earlier browser run also timed out during a host clock jump. The final run used the ordinary test timeouts.

**Docker and Nginx follow-up.** Both Compose files passed `docker compose --env-file .env.example -f <file> config --quiet` with synthetic environment values. Assertions on the resolved Compose JSON confirmed that only the web service publishes a port, provider variables go only to the backend, and production uses read-only web mounts, HTTPS port 443 and an external database volume. A bounded `docker --context desktop-linux version` call timed out after eight seconds. Docker Desktop stayed running.

**Native proxy verification.** `python -X utf8 %TEMP%/mq-nginx-62a5686c-1270-455a-a5f0-70ee7dde2523-tls.py` passed with official Windows Nginx 1.30.8, the packaged JAR, the built SPA and temporary PostgreSQL 18.7. Both repository server blocks passed `nginx -t` with loopback endpoints and temporary file paths. Both served the SPA deep link and a byte-identical JavaScript asset, reported readiness UP, returned 401 for anonymous self access and 404 for public Actuator access, and issued an HttpOnly cookie. The HTTPS case also passed with certificate verification on both legs, HSTS, a Secure cookie and a 404 for a missing asset. The packaged Alpine image, Compose DNS, runtime mounts and container health checks still need a responsive engine.

**Provider setup.** All three Twilio settings are present in the ignored local environment file and match the expected formats. Live SMS approval and SendGrid sender configuration are unverified. The frontend production build and offline backend packaging passed again on 12 December. The packaging command skipped tests. The [provider setup and receipt checks](docs/otp-delivery.md) cover both trials, restricted permissions, environment injection and the patient registration and recovery flows. Real email and SMS receipts remain pending. The next release gates are container runtime verification and owner-controlled live delivery. Suggested commit message: `docs: record Nginx verification and configure trial OTP delivery`.


## 12 December 2026 · Patient discovery candidate, browser gate open

The patient home supports hospital-name search, direct doctor discovery and About navigation. Each doctor result identifies the hospital and department. Profiles show participating hospitals and the next published session per assignment. A confirmed patient booking navigates to upcoming appointments after account revalidation.

Search runs in PostgreSQL before pagination so patients can find hospitals beyond the first page. The directory uses active assignments and published sessions. An open session can be full, so booking still checks individual slots.

| Command or check | Observed result |
| --- | --- |
| frontend: npm ci --include=dev, npm run build | Locked dependencies restored, strict typecheck and production bundle passed. |
| frontend: npm test -- --maxWorkers=2 | 94 passed. Earlier concurrent runs timed out on one directory DOM assertion. |
| backend: mvnw.cmd -Dtest=*Test,*IT verify with TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1 | 83 passed on real PostgreSQL 18.7, zero skipped. V1–V11 and executable JAR passed. First run experienced JDBC socket timeouts. |
| node --test e2e/scripts/isolation.test.mjs e2e/scripts/safe-reporter.test.mjs | Eight passed. |
| e2e: node scripts/run-isolated.mjs | Fresh local stack reached readiness and bootstrap. Playwright was missing locally at suite startup. Restored with npm ci. Preservation guard subsequently reported a missing pre-existing resource. The runner held the initial inventory in memory and did not identify the missing ID. Concurrent Testcontainers cleanup is a possible cause, unconfirmed. Retain project medqueue-4d-6087067c5657d95a8fdee224 and runtime evidence medqueue-4d-runtime-Wn25xJ. Full browser gate remains open. |
| Read-only Chromium check on isolated stack, 320 px wide | Home hospital search, empty results, Doctors navigation, About and About page width passed. This stack predates the final profile-hours and booking redirect edits. |

Outstanding request includes hospital location, doctor qualifications, additional patient profile fields, registration verification through SendGrid or Twilio Verify, verified-phone recovery, and final patient and staff walkthroughs. Next gate is reconciling the resource-preservation failure and verifying the final packaged checkout before advancing to identity changes. Provider selection is confirmed. No real delivery or deployment occurred.

Suggested commit message: `feat: add searchable patient hospital and doctor directories`.


## Current gate — scheduling and patient booking candidate

FQ-2 accepted at e35582a91eabb997e608198dffbfc0edf4ad114e (tree ad0d0174fbd8b65a780ae840f73ab3df82ae70d2), 173 regression results and 28 viewport checks. Owner authorized accelerated core implementation. This candidate adds V8 scheduling and V9 patient booking/cancellation, real API and UI, without new dependencies or changing V1–V7. Five isolation guards passed; Java syntax parsing and TypeScript syntax transpilation passed. Full dependency-aware builds, PostgreSQL migrations and 186 expected regression cases require isolated verification. No owner repository modifications or deployment. Remaining: department/assignment editing, atomic rescheduling, receptionist booking, resolution of started visits, queues, realtime, final quality review. Historical gates below are superseded.

## Current gate - FQ-1 formally accepted, 11 December 2026

Owner accepted the external baseline measurement and UX audit at commit `3c845dcab65302a233a3d0546edf874233ec00d3`, tree `37a783e4484f2245b9635931d9e584f30793b7fc`. See [FQ-1 evidence and acceptance](docs/fq1-baseline-acceptance.md) for 162 retained regression tests, four toolkit tests, 180 browser, 900 API and 90 interaction samples, 63 screenshots, ten owner-reported manual passes and limitations. 29 of 32 measured budget checks pass; three mobile LCP misses and two unmeasured budgets remain. Profile overflow at 320px and small controls require correction. The owner explicitly rejects current visual quality, lack of smoothness and animations as final product quality. Professional design system, good-looking responsive interfaces, purposeful high-quality animations with reduced-motion alternatives, accessibility and measured mobile optimization remain mandatory. FQ-1 documentation preview only; no FQ-2, Phase 3, staging, commit, push, deployment or cleanup authorized. The previous 4D acceptance commit is verified; historical pending statements below describe earlier gates.

## Historical gate - Phase 2 checkpoint 4D including R1 formally accepted, 10 December 2026

The owner formally accepted Phase 2 checkpoint 4D including R1 on 10 December 2026 after full local verification and guarded application. The accepted parent remains `c4da93121760ea172a095b560970dcda5cc95457`, tree `03f1f2f3c82e327026a42491ee4e095674b540eb` (121 paths), until a separately reviewed local commit. The original 4D candidate tree `0c2d6e60239e034006291069af0402e996a491f2` passed 161/162 tests; the facility lifecycle test failed on an ambiguous Operation locator. R1 replaces it with an exact semantic combobox locator without changing assertions, production code or dependencies. Verified and applied R1 tree `e2b12e46d8607da3a83c25619797c3de62238524` has 134 paths, 17 changes relative to 4C, 117 protected baseline paths and 133 protected original 4D paths before acceptance documentation edits.

Local verification passed all 162 automated tests: 73 backend, 72 frontend, five Node isolation guards and 12 packaged Chromium scenarios (Playwright 1.65.2). Locked installs, dependency advisory gates, TypeScript, production build, executable JAR, V1-V7, readiness, secure administrator bootstrap and Docker resource preservation passed. Existing API contracts, authorization, CSRF/session controls, secure drafts, production dependency locks and all application source are unchanged. Guarded application left the owner index empty. Evidence identifiers (under the owner's temporary directory): `medqueue-4d-r1-verify-5b9fd90b138c4ea995b8d9d8124eaec8` (verification receipt and test reports), `medqueue-4d-runtime-Qp8IMd/browser-results.json` (12/12), `medqueue-4d-r1-apply-6cdddcf0e192452683a21a85da896689` (application blob manifest). Retain the original failed run and both isolated 4D database volumes, together with all earlier Docker resources. No cleanup is authorized.

Hosted CI execution, full cross-browser and accessibility audits, production deployment and measured performance improvements remain outstanding. Local success is not production-readiness certification. Acceptance documentation preview only is authorized; no staging, commit, push, deployment, cleanup, UI redesign or subsequent implementation is authorized at this gate. Professional modern UI/UX, consistent design system, smooth purposeful animations with reduced-motion alternatives, responsive interactions and measured performance optimization remain mandatory. See [Checkpoint 4D verification](docs/checkpoint4d-verification.md).

## Historical gate - Phase 2 checkpoint 4C formally accepted, 10 December 2026

The owner formally accepted checkpoint 4C including 4C-R1 on 10 December 2026. The verified parent is `1116cad0186f1c03684d6d32342bde860377a3df` (tree `516d8ff8990fb66b4e753672412707e3bb7d4c2e`). The pre-acceptance R1 candidate tree is `44c6bf8b77b41b74b80080fe64056f87abee25d4` (121 paths, 12 changed relative to 4B, 109 protected 4B paths). The local verifier reported 145 passing automated tests (73 backend, 72 frontend, including 19 new corrective cases), locked install, dependency/advisory checks, strict TypeScript, production build, V1-V7 and executable JAR. The guarded application preserved 114 V2 files and an empty actual index. The owner reported all 12 corrective browser checks and all eight final live regression groups passing in the isolated R1 environment. The original form-reset defect is resolved in the tested scenarios. The 4C acceptance commit c4da931 is verified; 4D was subsequently authorized and accepted. [Implementation and acceptance criteria](docs/browser-administration.md).

## Mandatory outstanding frontend quality requirements

The owner requires a professional modern healthcare SaaS interface, consistent design system, responsive layouts and interactions, smooth purposeful animations, accessible reduced-motion alternatives, and measured performance optimization. The current visual design and perceived slowness are not accepted as final product quality. Establish baseline browser/API measurements and verify improvements while preserving all regression tests, backend authorization, session reconciliation, tenant isolation and secure draft handling. These requirements are mandatory before final portfolio readiness; implementation scope, sequencing and quantitative budgets require separate approval. No UI redesign or subsequent implementation is authorized by this acceptance.

## Historical gate - Phase 2 checkpoint 4B formally accepted, 10 December 2026

The owner approved the browser identity workflows after automated and live verification. Parent commit `4b83ac6661406373085782416c9d3445971e2341`, parent tree `4b8f30d76099d9f8dd008868fb282ed93e4e199d`. Before these acceptance edits, all 114 blobs matched POST-4B-VERIFIED-BLOBS.tsv and the candidate reproduced tree `04c8541790c38fa405035bb06f4d935fe9b5cd36`. The 11 changed paths leave 103 baseline files protected.

| Gate | Owner-reported local evidence |
| --- | --- |
| Automated verification | Candidate ZIP checksum and fresh locked install passed. All 30 frontend tests (18 existing and 12 new), strict typecheck and production build passed. npm audit reported zero vulnerabilities at verification time. All 73 backend tests passed with zero failures, errors or skips. Flyway V1-V7 and executable JAR packaging passed. Total: 103 passing tests. |
| Isolated live stack | All three services healthy, Flyway V1-V7 successful and readiness UP. Compose project `medqueue-4b-live-7d39cff25e94`, volume `medqueue-4b-live-7d39cff25e94_pgdata`, browser origin `http://127.0.0.1:52445`. |
| Live walkthrough | All seven checks passed: anonymous profile protection, patient registration, login and profile refresh, persistent profile edit, explicit session activity confirmation, cross-tab logout, and post-logout access protection. No unexpected observations reported. |

Acceptance covers the verified synthetic patient workflows. The remaining Git step is local acceptance commit and post-commit verification. Preserve the live review environment. Checkpoint 4C requires separate authorization. [Implementation and verification guide](docs/browser-identity-ui.md)

## Historical gate - Phase 2 checkpoint 4A formally accepted, 10 December 2026

The owner approved the automated verification of the frontend foundation and authorized local acceptance commit preparation. Baseline commit `f166ef5f0ab4900dc52137dac40878dc723ae60f`, tree `a7861847b1ff433877a5ca1895d015f73feac68d`. The accepted scope covers the public routes and shell, typed Fetch client for the 15 existing identity operations, CSRF and Problem Details handling, private query isolation infrastructure, and frontend test setup.

| Gate | Evidence |
| --- | --- |
| Reproducible frontend | Owner verified exact dependency pins and lockfile integrity. All 18 frontend tests, TypeScript checking and the production build passed. npm audit reported zero vulnerabilities at verification time. |
| Backend compatibility | Owner verified all 73 regression tests passed with zero failures, errors or skips, V1-V7 migrations succeeded and the executable Spring Boot JAR packaged successfully. |
| Source integrity | All 96 accepted baseline blobs were verified before application. After application all 109 Git-filtered blobs matched the saved POST-4A-VERIFIED-BLOBS.tsv before editing these records. There are 21 changed paths and 88 preserved baseline paths. The accepted candidate tree before the formal documentation update is `b5baf20ea0ee7a57b855af92af87cca4b0cc5115`. |
| Local closeout | Only this status and the roadmap were edited for formal acceptance. Local commit verification must confirm the exact final tree, the direct baseline parent and a clean main branch. The owner runs that step. |

All documented 4A automated acceptance criteria passed. Browser identity journeys, private layouts, cross-tab revalidation and browser end-to-end evidence remain later work. Hosted CI and deployment were outside this verification. Existing backend contracts, migrations, tests, volumes and the disposable checkpoint 3 environment are preserved. Checkpoint 4B requires separate authorization. [4A scope and original verification procedure](docs/frontend-foundation.md)

## Historical gate — Phase 2 checkpoint 3 (formally accepted; acceptance commit verification required)

On 10 December 2026 the owner formally accepted Phase 2 checkpoint 3 — Hospital-scoped Authorization and Account Management, including the approved technical findings and limitations. The verified implementation commit is `acc432e0eeb56fe0cc8af32151b7dd737b3c4cb4`, with parent `263d9857cd53b783d368a81e8b58887836ef6eeb` and tree `93e254396c96f8cee20759cec337e4bbda02653d`. Its 96 approved source blobs and modes, 43 changed paths (18 modified, 25 added) and clean working directory were confirmed by the owner's guarded local commit output. The tested 95-file candidate passed all 73 tests (28 unit, 45 integration; zero failures/errors/skips), disposable V1–V7 migrations, executable JAR and isolated packaged smoke checks for all 15 identity operations. All 16 expected audit events and final counts 5|2|2|1 matched. Both protected volume identities remained unchanged. The 56 Jackson deprecation warnings are diagnosed and deferred with owner approval. See the [complete verification and findings record](docs/checkpoint3-verification.md). Formal acceptance is restricted to the verified synthetic-data scope, not production certification. The owner authorized this documentation-only acceptance commit; its verified resulting HEAD becomes the accepted baseline. No new tests or runtime checks are claimed for the documentation change. Checkpoint 4 (React integration) is unopened and requires separate authorization. Preserve both existing databases and the disposable verification environment `medqueue-cp3-verify-87988f180932`; no push, deployment or cleanup.

The following increment entries are historical snapshots; their earlier pending checks are superseded by the current gate above.

## Phase 2 checkpoint 3D | Account deactivation and administrator invariants (historical candidate snapshot)

Owner authorized this increment after all 64 3C tests passed. Exact 93-file normalized source baseline reconstructed and matched. New PATCH /platform/accounts/{u} accepts only active:false, with transactional self-lockout, last-platform-admin and all-hospital administrator protection. V7 preserves V1–V6 and adds a narrow owner-defined function and coded audit action; existing authorization version trigger invalidates stale sessions. Nine new disposable integration tests added (73 expected: 28 unit, 45 integration); all 64 prior methods retained. No persistent volume changes, staging, commit, push or deployment. See [3D guide](docs/account-deactivation.md). Expanded dependency-aware build, SQL execution, final source review and packaged verification remain pending. Checkpoint 4 remains unopened.

## Phase 2 checkpoint 3C | Hospital and staff provisioning (local verification passed; checkpoint open)

Owner authorized this increment over the tested, uncommitted 3A+3B source at accepted Git baseline `263d9857cd53b783d368a81e8b58887836ef6eeb`. On 10 December 2026, the owner's 3B script verified all 79 pre-3B and 86 post-3B source blob hashes and preserved V1–V4; all 47 tests passed, zero failures/errors/skips, Java 21 compiled 34 files, executable JAR packaged in 1m15s. Populated V4→V5, fresh V1–V5 and repeated startup at V5 succeeded in disposable PostgreSQL 18.7. No persistent review database was targeted.

| Area | Evidence and remaining checks |
| --- | --- |
| Candidate scope | Six authenticated provisioning commands: hospital create/rename/active state, platform grant/revoke of HOSPITAL_ADMIN, local grant/revoke of subordinate staff roles. Strict JSON, Origin/CSRF, exact persisted scope; no inherited clinical access. Hospital-row last-admin guard, shared bootstrap advisory lock, transactional audit and durable authorization versions. |
| Migration | Forward-only V6 adds account authorization_version, version triggers, two narrow SECURITY DEFINER functions with fixed search_path and PUBLIC EXECUTE revoked, explicit audit shape allowlist. No direct hospital/membership table privileges. V1–V5 preserved. Existing account values and audit rows must survive V5→V6. |
| Automated tests | All 47 prior test methods retained. Five new validation unit tests and twelve PostgreSQL/HTTP integration tests (64 expected total, 28 unit/36 integration). The old closed staff POST assertion now checks 400 malformed input and still-closed departments POST 404. V4→V5 setup assertions retained and populated V5→V6 verification added. New cases cover authorization, duplicates, role injection, concurrent grants and last-admin removal, audit rollback, privilege restrictions, old-cookie rejection and stale actor snapshots. |
| Workspace checks | Exact 86-file pre-3C normalized source manifest matched. Java 21 syntax parsing passed for 39 files (not dependency/type resolution). OpenAPI 12 paths/14 operations and 97 local references resolve; Maven XML and Compose/CI YAML parse. Local Maven attempt `sh backend/mvnw --batch-mode '-Dtest=*Test,*IT' clean verify` exited 6 before startup: DNS could not resolve repo.maven.apache.org. No Docker/PostgreSQL CLI here; V6 SQL execution and all 64 test results required owner verification at candidate creation. Owner subsequently reported 64/64 tests, zero failures/errors/skips, BUILD SUCCESS in 1m56s, disposable V5→V6 and fresh V1–V6, repeated startup and executable JAR on 10 December 2026. |
| Remaining scope | Platform account deactivation and its platform/multi-hospital last-admin guards, additional revocation/race review, final packaged verification and acceptance remain 3D. No scheduling/visit tables yet; add unresolved-commitment guards before those features ship. No eager cancellation/socket registry, public deployment, hosted CI or dependency scan verified. Checkpoint 4 remains unopened. |

Interview trade-off: serialize rare privileged identity writes with the existing database advisory transaction lock and lock the actual hospital/account rows, rather than introduce distributed locking or premature per-tenant lock complexity. The database authorization version prevents old sessions from regaining privileges after a revoke/regrant cycle. The application remains the trust boundary; narrow SQL operations are not RLS. All provisioning audit writes commit with their mutation. Follow [3C verification](docs/hospital-provisioning.md); do not deploy, stage, commit, push or modify persistent volumes. Suggested future implementation commit only after full checkpoint review: `feat: enforce hospital-scoped identity provisioning`.

## Phase 2 checkpoint 3B | Patient registration and own-profile commands (local automated gate passed; checkpoint open)

Owner authorized this increment after the 3A candidate passed its local gate. The starting source is the exact 3A patch (`c7dc6df4a061871ad69ec5ba68fcbc5506112b0db7c4d21ade95483339e4ecf3`, SHA-256) over accepted Git baseline `263d9857cd53b783d368a81e8b58887836ef6eeb`; 3A remains uncommitted on the owner's laptop; 3B is prepared in an isolated workspace and must be applied without staging. V1–V4 are preserved. Two candidate operations: public POST /auth/register (patient only, separate login) and authenticated PATCH /me (displayName only). Both use exact Origin, header-only CSRF, strict bounded JSON and existing authentication controls. V5 adds column-level account display_name UPDATE and extends append-only identity audit shapes, preserving the bootstrap shape. Duplicate intent is resolved by the email uniqueness constraint; profile writes lock the account row and same-value retries are no-ops. Successful mutations and their audit records commit atomically.

| Area | Evidence and remaining checks |
| --- | --- |
| 3A owner gate | 34/34 tests passed, zero failures/errors/skips; Java 21 and executable JAR verified in 1m02s on 10 December 2026. V1→V4, fresh V1–V4 and repeated V4 startup succeeded in disposable PostgreSQL 18.7. Persistent databases not targeted. |
| 3B candidate | All 34 prior test methods retained; five new input validation unit tests and eight new PostgreSQL/HTTP integration tests (47 expected total). Bootstrap integration setup now exercises a populated V4→V5 upgrade with existing account, grant, hospital and bootstrap-audit rows. |
| Local verification | Java 21 syntax parsing of 34 Java files, OpenAPI references, patch replay and migration byte preservation checked. Workspace Maven attempt `sh backend/mvnw --batch-mode '-Dtest=*Test,*IT' clean verify` exited 6 before Maven startup: could not resolve repo.maven.apache.org. Docker and PostgreSQL CLI are unavailable here. Full dependency-aware compilation, JUnit, Flyway V5 execution and new HTTP integration tests still require the owner's laptop. See [3B verification procedure](docs/patient-profile.md). |
| Boundaries | No deploy, no remote push, no owner Git commit, no persistent database access, no new dependency or infrastructure. Facility/staff provisioning, grant/account revocation, last-admin checks and durable session invalidation remain 3C/3D. Checkpoint 4 remains unopened. |

Interview trade-off: the database's unique email constraint arbitrates competing creates rather than a race-prone availability check. Locking the authenticated account row makes a repeated same-value profile change a no-op. An audit failure aborts the same transaction, so a successful mutation cannot silently lose its audit event. The application still enforces identity scope; the limited database column grant is not row-level security.

**Owner 3B verification update:** all 47 tests passed on 10 December 2026 (1m15s), including populated V4→V5 migration, fresh V1–V5 and executable packaging; this section records the original candidate history.

## Phase 2 checkpoint 3A | Hospital-scoped authorization reads (local automated gate passed; checkpoint open)

Owner authorized checkpoint 3 from accepted baseline `263d9857cd53b783d368a81e8b58887836ef6eeb`. The owner-exported archive comment matches that SHA. Work is in a separate export, not the owner's live repository. Increment 3A adds two read-only APIs, a typed tenant/role decision policy, scoped pagination and V4 narrow directory views. At the 3A gate the remaining scope was patient registration, own profile edits, hospital and staff provisioning, grant/account revocation, last-admin safety, mutation locking and transactional audit. Checkpoint 4 is not authorized and has not started.

| Area | Evidence and remaining checks |
| --- | --- |
| Source and migration preservation | Java 21 syntax parsing succeeded for 29 Java files (not dependency/type resolution). All three accepted migration files match the uploaded archive byte-for-byte. V4 adds only view SELECT privileges, no mutations. |
| Standalone policy checks | OpenJDK 21.0.12.1 compiled TenantAccess and DirectoryPage and an independent exhaustive policy/pagination probe passed 24,596 assertions. These are not JUnit results or HTTP/database tests. |
| Contract/config checks | OpenAPI JSON contains six paths and all 35 local schema references resolve; Maven POM XML and Compose/CI YAML parse successfully. |
| Automated tests | The isolated workspace initially could not resolve Maven Central and lacked Docker. On 10 December 2026 the owner ran `clean verify`: all 34 tests passed, zero failures/errors/skips, executable JAR packaged, 1m02s. V4 ran successfully in disposable PostgreSQL. Packaged Docker HTTP and hosted CI were not verified. |
| Owner gate | Exact 19-file patch applied without staging; V1–V3 remained byte-identical, and the 34-test gate passed. Owner authorized 3B; both persistent database volumes remain untouched by the candidate. No deployment or remote push. |

Interview trade-off: a fresh grant read and scope-bound count/page in one PostgreSQL read-only REPEATABLE READ transaction give a consistent view without global application locks. A read that already obtained a snapshot can finish after revocation; the mutation increment requires explicit serialization and durable revocation semantics. The application, not row-level security, remains the tenant trust boundary. Suggested eventual checkpoint implementation commit only after its complete verification: `feat: enforce hospital-scoped identity authorization`.

## Phase 2 checkpoint 2 | Browser authentication and sessions (accepted)

Accepted baseline: `6f92d81e1e41198fb49f7bf7dd243f28ef7f6b47`. The uploaded Git archive comment matches that baseline; the working copy is an isolated export, not the owner's live repository. Checkpoint 2 is authorized. Candidate changes implement Spring Security, login/logout, CSRF, Self, logical idle/absolute session limits, credential-safe errors, bounded throttling, local/HTTPS cookie policy, and read-only active membership lookup. V3 adds only a view and SELECT grant; V1/V2 remain byte-identical. No user database or container was accessed. No commit, remote push or deployment was performed.

| Area | Evidence and remaining checks |
| --- | --- |
| Workspace checks | Java 21 syntax parse of all 23 Java files succeeded (no dependency/type resolution). Standalone Java 21 probe compiled SessionLifetime and LoginLimiter and passed 73 assertions. Maven POM XML and Compose/CI YAML parse succeeded. Local Nginx syntax check with placeholder upstreams succeeded. V1/V2 bytes match the supplied archive. |
| Blocked automated build | Initial Maven wrapper attempt encountered CRLF in the exported wrapper properties. The Linux wrapper now removes the trailing CR when reading its URL. Retrying `sh backend/mvnw --batch-mode '-Dtest=*Test,*IT' verify` failed at the wrapper download: DNS could not resolve repo.maven.apache.org. Maven/dependency compilation, JUnit and Testcontainers execution remain unverified here; Docker is unavailable. |
| Regression and new tests | Existing 10 tests remain intact; 7 new unit and 7 new PostgreSQL/HTTP integration cases are supplied (24 expected in total). Tests include real TCP login, CSRF, rotation, expiry, logout, generic credential errors, throttling, active-grant changes, private readiness and disposable loopback HTTPS cookie issuance. Owner verification subsequently confirmed all 24 tests passed and executable JAR packaging succeeded. |
| Owner verification gate | Follow [browser authentication verification](docs/browser-auth.md): run all tests on the laptop before rebuilding only the isolated review backend/web, confirm V3 and the unchanged administrator/audit counts, then verify the packaged session API. Hosted CI, dependency vulnerability scanning, public HTTPS proxy configuration, browser UI and tenant policy testing are not verified. No checkpoint 3 or 4 work is authorized by this candidate. |

Trade-off: in-memory server sessions avoid JWT revocation complexity for a single backend. A restart requires reauthentication. The database remains authoritative for active account/grant reads; session snapshots detect changes rather than grant authorization. The shared proxy-peer throttle is conservative until trusted end-client attribution is designed. Suggested commit only after verification: `feat: add browser authentication and session security`.

### Checkpoint 2 owner verification evidence — 10 December 2026

| Area | Verified outcome |
| --- | --- |
| Candidate application | 15 modified and 16 new files applied to the accepted baseline. V1 and V2 unchanged. |
| Maven build | Java 21 compilation, 24 tests passed: 13 unit and 11 integration, zero failures, errors or skips. BUILD SUCCESS in 1 minute 27 seconds. |
| Docker packaging | Backend and web images built successfully. |
| Existing database | Review database container and persistent volume preserved. Flyway V3 migration succeeded. Administrator and linked bootstrap audit counts remained 1/1/1. |
| Deployment remediation | Existing foundation occupied port 8080. Temporary Compose override restored review port 18080 without restarting the backend or database. |
| Public HTTP | Homepage 200, readiness 200 and UP, Actuator 404, CSRF 200 and anonymous Self 401. |
| Private authentication | Valid login, generic invalid credentials, Origin and CSRF rejection, session rotation, cookie checks, Self, logout and old-cookie replay rejection passed. |
| Verification script remediation | Shared PowerShell request headers were explicitly cleared between requests while retaining the cookie jar. Corrected private HTTP smoke passed without backend changes. |
| Source review | Reviewed 15 modified and 16 new repository files and the corrected verification script. No blocking implementation defect identified within checkpoint scope. |
| Remaining gate | Implementation committed and formally accepted by the project owner on 10 December 2026. Hosted CI, dependency scanning, exact deprecation diagnostics, public HTTPS deployment, browser UI and resource authorization remain unverified. |

### Formal checkpoint 2 acceptance — 10 December 2026

**Decision: Accepted by the project owner.**

Accepted implementation commit: `40c02405cf7fa2898323138f8cc5597cebcabeae`.

Starting baseline: `6f92d81e1e41198fb49f7bf7dd243f28ef7f6b47`.

Acceptance evidence:

- All 24 automated tests passed: 13 unit and 11 integration tests, zero failures, errors or skips.
- Java 21 compilation, executable JAR packaging and backend/frontend Docker image builds succeeded.
- Accepted V1/V2 migrations were preserved; V3 applied successfully to the existing isolated review database.
- Existing administrator and linked bootstrap audit counts remained 1/1/1.
- All five public HTTP boundary checks passed; readiness was UP.
- Private administrator authentication, session rotation, Origin and CSRF enforcement, cookie checks, logout and session replay rejection passed.
- The corrected PowerShell HTTP verification script is tracked in the repository.
- Static source review identified no blocking implementation defect within the checkpoint scope.
- The implementation commit contains 32 reviewed files; its parent and clean working tree were verified.

Accepted limitations: hosted CI and dependency vulnerability scanning remain unverified. Exact compiler deprecation diagnostics, public HTTPS deployment, trusted proxy attribution, distributed sessions, resource-specific hospital authorization and actual React authentication UI testing remain outstanding or outside the current checkpoint scope.

This acceptance is not a production security certification.

The owner has explicitly instructed that checkpoint 3 must not begin yet. Separate authorization is required. Checkpoint 4 and later phases remain unopened.

## Phase 2 checkpoint 1 acceptance report

**Decision: Accepted by the project owner on 10 December 2026.**

- Implementation commit: `b932cea1650b0c13d027309e2a12b666bb1d7fe2`.
- Parent commit: `8776af2e04fb3cd9d12ab92212c48589c32097ff`.
- All six unit tests and four PostgreSQL integration tests passed.
- Maven packaging and the isolated Docker backend build succeeded.
- Interactive administrator creation and idempotent retry succeeded.
- Database and linked audit counts were verified before creation, after creation and after retry.
- The accepted V1 foundation migration remains unchanged.
- The implementation commit contains all twenty reviewed files.

Acceptance is limited to the identity schema and operator bootstrap scope. Hosted CI, dependency vulnerability scanning, browser authentication and broader tenant authorization remain unverified. The first two combined-validation failures remain unexplained.

The owner authorizes Phase 2 checkpoint 2 (Browser Authentication and Sessions) after this acceptance record is committed. Preserve the accepted V1 and V2 migrations and existing database volumes.

## Phase 2 checkpoint 1 | Identity data and administrator bootstrap

Owner authorization received after Phase 1 approval commit `8776af2`. Checkpoint 1 was implemented and verified at commit b932cea1650b0c13d027309e2a12b666bb1d7fe2 and formally accepted by the project owner on 10 December 2026. Checkpoint 2 is authorized to begin after this acceptance record is committed.

| Area | Evidence on 9 December 2026 |
| --- | --- |
| Database | Ran V1 followed by V2 directly as the migration role on an isolated PostgreSQL 18.7 cluster. Four domain tables were created. Runtime audit INSERT/UPDATE/DELETE privileges returned true/false/false. Direct SQL accepted different roles in two hospitals and rejected a duplicate grant, a patient membership and a change of account kind. The accepted V1 file matches HEAD. |
| Owner verification before remediation | On Windows, Java 21 dependency resolution, compilation, executable JAR and all four original tests passed with UTC specified. The isolated review stack built and started, Flyway V1/V2 succeeded, normal startup created zero administrators, homepage returned 200, readiness UP and public Actuator 404. The browser readiness interface rendered. |
| Packaged bootstrap blocker | Two terminal attempts on the owner's laptop reached combined credential validation. Subsequent read-only inspection found zero SUPER_ADMIN accounts and zero BOOTSTRAP_ADMIN events. The exact rejected input and transport cause are undetermined. |
| Targeted remediation | The one-off process takes a synthetic email from its environment and reads a single hidden password. Separate validation errors disclose no input. The versioned hash, transaction, PostgreSQL lock and audit writer are unchanged. Surefire forks use UTC. |
| Workspace evidence after remediation | Offline Maven verify compiled and packaged the revised JAR. Six unit tests passed with zero failures, errors or skips. A Windows Java 21 pseudo-terminal probe accepted the reported email and a disposable hidden marker through the original two-read sequence. The explicit full-suite attempt passed the six unit tests but failed at PostgreSQL Testcontainers setup because the Docker Desktop pipe was inaccessible. The four integration cases did not execute in that attempt. |
| Owner verification after remediation | On Windows 11, all ten tests passed: six unit tests and four PostgreSQL integration tests, with zero failures, errors or skips. Maven reported BUILD SUCCESS. The isolated review backend Docker image rebuilt successfully. |
| Packaged bootstrap verification | The existing `medqueue-identity-review_pgdata` volume was confirmed. A password shorter than 12 characters was correctly rejected. A subsequent valid hidden password entry successfully created the administrator. Retry returned Administrator already provisioned. |
| Database and audit evidence | Counts before creation, after creation and after retry were respectively `0\|0\|0`, `1\|1\|1` and `1\|1\|1`. Exactly one bootstrap event is linked to the expected active platform administrator. |
| Source and repository review | Static review covered twelve new files and eight modified tracked files. No blocking implementation defect was identified within checkpoint scope. V1 remains unchanged and Phase 1 Git history is preserved. |
| Formal acceptance | The owner formally accepted Checkpoint 1 on 10 December 2026 at implementation commit b932cea1650b0c13d027309e2a12b666bb1d7fe2. Local runtime verification, static source review, documentation review and implementation commit verification are complete. |

The bootstrap takes a PostgreSQL transaction lock because an empty account table has no administrator row to lock. The second operator checks again after the first commits. Account creation and audit share the transaction, so an audit failure should undo creation. Privileged staff grants, revocations, browser sessions and HTTP policy tests belong to the following checkpoints.

Run the [Windows build and verification guide](docs/identity-bootstrap.md). Implementation commit: `b932cea` (`feat: add identity schema and first administrator bootstrap`).

## Phase 1 acceptance report — 9 December 2026

**Decision: Phase 1 — Project Foundation is complete and formally accepted by the project owner on 9 December 2026.** The Windows results below are owner-reported, with repository artifacts and the root commit checked in the workspace.

| Foundation requirement | Evidence and outcome |
| --- | --- |
| Local repository and reproducible inputs | Clean root commit on main, 42 reviewed paths, Maven wrapper and npm lockfile tracked. Exact root hash, staged checks and image identities are recorded below. |
| Java skeleton and dependency management | Java 21 clean verify, executable JAR and resolved dependency tree passed (Step 4). The tree verifies selected runtime versions. Effective POM verification passed on Windows. Maven Help plugin 3.5.1 downloaded its required dependencies from Maven Central and exported the model to the Windows temporary directory. BUILD SUCCESS in 3.725 s, finished 2026-12-09T21:56:14+05:30. Project com.medqueue:medqueue:0.1.0 and parent org.springframework.boot:spring-boot-starter-parent:4.1.3 matched; the full XML remains private. |
| React/TypeScript foundation | Locked install, strict typecheck and Linux Vite production build passed. Nginx served the compiled browser page. Native Windows Vite loading remains subject to Application Control. |
| Frontend advisory check | Standalone npm.cmd audit returned “found 0 vulnerabilities”, exit 0. The package-lock.json SHA-256 hash matched before and after. No remediation, upgrade or network error was reported. The earlier install-time audit also reported zero. These are frontend registry advisory results at the time of the checks. |
| Database, configuration and deployment | Local Compose validation, all three running images, PostgreSQL bootstrap, successful Flyway V1 history row, application schema USAGE and absence of schema CREATE verified in Steps 5–6. Loopback password enforcement was not independently tested. |
| HTTP contract and error handling | docs/openapi.json supplies the initial OpenAPI 3.1.1 contract. The missing-route test returned Problem Details; private management path returned 404 externally. |
| Health, same-origin UI and CI | Backend liveness/readiness UP, Nginx /status UP, page HTTP 200 and styled readiness message observed. Basic CI workflow present. Hosted execution and an independently observed button-triggered network request have no recorded run. |

**Closure evidence:** All documented local technical acceptance criteria passed. Acceptance documentation commit d5e8b12522269ddf380b13a021b2ed1f5770b59c directly follows foundation commit 3e68058a54ff626946eeec7edce2dd1de1d85fb8. The reviewed tree and clean main branch were verified before recording this approval. The owner accepted the documented limitations for a development foundation. No mandatory technical acceptance blockers remain. Base image tags are mutable; identities below identify the tested images. The frontend audit supplies no backend/image vulnerability assessment. Wider security scans, automated feature tests, restore drills and performance benchmarks belong to later milestones. Phase 2 requires separate authorization.

**Running Docker image identity verification passed** on the owner’s Windows laptop. Docker reported the following identities for the running containers.

| Service | Image ID | Repository digest | Platform |
| --- | --- | --- | --- |
| db | `sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328` | `postgres@sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328` | linux/amd64 |
| backend | `sha256:07521b2668691facbe807c8170d9e420f045c6550fa73e5b2ff309edc044ccbf` | `medqueue-backend@sha256:07521b2668691facbe807c8170d9e420f045c6550fa73e5b2ff309edc044ccbf` | linux/amd64 |
| web | `sha256:e23a207635ab1d32e54396e08dc8a6d6abda93208951179309f8dc69f34f126f` | `medqueue-web@sha256:e23a207635ab1d32e54396e08dc8a6d6abda93208951179309f8dc69f34f126f` | linux/amd64 |

**Step 8 completed — local root commit.** Verified HEAD on main is 3e68058a54ff626946eeec7edce2dd1de1d85fb8, with no parent, subject “build: verify MedQueue Phase 1 foundation” and 42 committed paths. The owner reported 2468 insertions, matching reviewed and committed trees, and a clean post-commit status; the clean tree was also observed directly before this documentation edit. Committed author name and email match the effective local author identity (values withheld). No push was reported. Both backend/mvnw and infrastructure/postgres/01-roles.sh have Git mode 100644 and LF content per the recorded checks. The backend builder invokes sh mvnw; the official PostgreSQL entrypoint sources a readable non-executable .sh init file. The CI workflow invokes Compose, so neither script requires a mode change for these paths. This entry is a post-commit working-copy update.

**Step 8 staged verification (Windows laptop).** The owner verified the exact filename fingerprint, all 42 staged paths, and zero literal database-password matches in the working candidates and staged blobs. The private .env and generated files remain excluded. No commit was created. The staged whitespace check reported trailing whitespace only in PROJECT_STATUS.md at lines 11 and 16 of that staged revision. Both Linux launch scripts have LF in the index and working tree. The owner re-staged the corrected document and confirmed all three final checks passed: zero staged whitespace errors, exact 42-path fingerprint with zero literal database-password matches, and the status document matching its staged copy. Git emitted a Markdown checkout line-ending advisory. The Linux scripts retained LF in both copies. This subsequent status update must be included in the verified initial commit.

**Step 8 — initial Git root check (Windows laptop).** From `C:\Users\deyso\Desktop\Projects\project`, the owner ran `git rev-parse --show-toplevel` and received `fatal: not a git repository (or any of the parent directories): .git`. The owner subsequently ran git init -b main successfully. Git initialization, root C:/Users/deyso/Desktop/Projects/project and branch main are verified. The owner reports no staging, commit or push. Workspace read-only checks confirmed all eight project ignore patterns match their representative paths, including .env; source, lockfile, .env.example, wrapper scripts, infrastructure and documentation appear in the untracked, non-ignored file list. The staged file list was empty. These are pathname checks; they do not inspect file contents. Windows exclusion checkpoint passed per the owner: all eight rules matched, required source/configuration/docs and lockfile were eligible, .env and generated paths were absent, and the index was empty. Exact filename review passed on Windows: 42 reviewed files (10 root/configuration/workflow, 9 backend, 12 docs, 9 frontend, 2 infrastructure). The earlier count of 40 was a manual counting error. No unexpected paths; index empty at review. A pre-staging content check found no literal copies of the three generated database passwords in those 42 candidates (plain bytes and UTF-16LE), and no matches for the private-key or GitHub-token markers checked. The template contains exactly the three expected keys with blank values. The index remained empty. The filename discrepancy is resolved. Workspace staging attempt could not create .git/index.lock (permission denied); index rechecked empty. Local staging and staged blob checks subsequently passed on Windows; see the latest checkpoint above.

**Step 7 verified for the reported checks on the Windows laptop (9 December 2026).** Overall health (groups liveness and readiness), liveness and database-backed readiness each returned UP. Nginx /status returned UP and the homepage returned HTTP 200. GET /api/v1/missing returned HTTP 404 from nginx/1.30.8 with Content-Type application/problem+json and body {"detail":"No static resource api/v1/missing.","instance":"/api/v1/missing","status":404,"title":"Not Found"}. The externally requested /actuator/health returned 404. The owner observed a styled React page, System status heading, Check connection button and the message “The application and database are ready.” A fresh request caused by clicking the button was not independently observed. These are smoke-test observations; automated coverage and production security remain unassessed.

**Step 5 verified on the owner's Windows laptop.** `docker compose up --build --wait --wait-timeout 240` built the backend and web images, pulled PostgreSQL 18.7, created the medqueue_pgdata volume and medqueue_default network, and started all three services. Compose reported backend Up, db and web healthy, and web published at 127.0.0.1:8080→80/tcp. Reported linux/amd64 images: medqueue-backend:latest (453 MB), postgres:18.7 (670 MB), medqueue-web:latest (102 MB).

Startup evidence: 01-roles.sh created both database roles and the schema. Flyway validated one migration and applied V1 (foundation), bringing medqueue to v1. Spring Boot 4.1.3 started on Java 21.0.13.1 in 4.82 s, with Tomcat application port 8080 and management port 8081. HikariCP connected to PostgreSQL; Nginx 1.30.8 returned HTTP 200 on GET /status.
**Step 6 verified on the Windows laptop.** All three direct SQL checks succeeded. Flyway history contained exactly one row: version 1, description foundation, success true. The runtime connection returned medqueue_app|medqueue for current user and default schema. Schema privileges returned t|f for USAGE and CREATE respectively. The loopback query establishes session identity and default schema; password enforcement remains unverified because local trust may apply. Detailed HTTP and browser observations are recorded in Step 7.

**Windows laptop checkpoints:** Step 1 passed per the owner's local checks (four project files present, Linux Docker engine reachable). Step 2 passed per the supplied PowerShell output: local credentials created, Compose configuration validated, and services listed as db, backend and web. Step 3 Linux frontend build and image packaging verified on the owner's laptop with `docker compose --progress plain build web`. The reported build downloaded Node 24.23.0 Bookworm Slim and Nginx 1.30.8 Alpine, added 25 packages, audited 26 and reported zero vulnerabilities during installation. TypeScript passed; Vite 8.4.2 transformed 15 modules in 136 ms and generated dist/index.html plus CSS and JavaScript assets. The build copied those files into Nginx and exported medqueue-web:latest (Image medqueue-web Built).

The earlier Windows lockfile, clean install, hash comparison, direct dependency check and typecheck passed. Native Windows Vite packaging remains blocked by Windows Application Control on the Rolldown binding. The standalone npm audit was not reached in that run. The owner reports no changes to dependency versions, lockfile or Windows security settings during Docker verification. Image packaging is verified; Step 7 records the subsequent Nginx and readiness results.
**Step 4 verified on the owner's Windows laptop.** Maven clean verify succeeded in 35.790 s, including compilation, packaging and Spring Boot executable JAR repackaging. Output: backend/target/medqueue-0.1.0.jar (25,654,635 bytes). Maven dependency:tree succeeded in 15.979 s with root com.medqueue:medqueue:jar:0.1.0. Reported resolved versions: Spring Boot 4.1.3, Spring Framework 7.0.11, Tomcat 11.0.27, HikariCP 7.0.2, Flyway 12.4.0, PostgreSQL JDBC 42.7.14, Micrometer 1.17.3 and Logback 1.5.38. This evidence covers the build and dependency resolution. Runtime verification and automated test coverage remain open. Next checkpoint: Step 5, Compose startup and service status.

## Historical Phase 1 setup observations

Windows verification follow-up: the owner reports Docker Engine 29.10.1, Compose v5.8.1, WSL 2 and a successful hello-world run. In the project workspace, the Compose file, POM and frontend manifest are present; .env and frontend/package-lock.json are absent. Git status reports no repository. Retried the Maven clean verification command and npm lockfile resolution; both stopped at registry DNS lookup before compilation. The workspace cannot locate docker.exe. The owner's Docker result verifies their environment; MedQueue build, migration history and browser checks remain open. [Windows checkpoints](docs/windows-verification.md)

Owner approval received on 9 December 2026. Added the Java entry point, Maven build and wrapper launchers, PostgreSQL bootstrap and Flyway baseline, private Actuator health and RFC 9457 configuration, strict TypeScript/React status page, OpenAPI contract, Nginx, local Compose configuration and CI smoke workflow.

| Check performed | Result |
| --- | --- |
| Fresh PostgreSQL 18.7 cluster using initdb, pg_ctl, createdb and psql | Executed the bootstrap SQL and V1 as medqueue_migrator. Connected as medqueue_app. Schema, USAGE, CREATE returned medqueue, true, false. Stopped the disposable instance. This exercised the SQL directly. Flyway history verification remains pending. |
| Static manifest checks | Parsed all three JSON manifests and the Maven XML, and verified local Markdown link destinations. |
| git init -b main | Workspace denied writes to .git. Local repository initialization is pending. |
| backend\mvnw.cmd --batch-mode verify | JVM 21.0.11 available. Maven wrapper bootstrap failed resolving repo.maven.apache.org. Compilation and tests pending. |
| npm install --package-lock-only --ignore-scripts --fetch-retries=0 | Node 24.12.0 and npm 11.6.2 present. Registry lookup returned ENOTFOUND. Package lock, typecheck, build, peer review and advisory scan pending. |
| Docker/Compose and GitHub Actions | Docker CLI unavailable. Compose startup, Flyway, Nginx, browser UI, HTTP errors and CI smoke assertions are unexecuted. Images use tags; verified digests remain pending. |
| bash -n for launcher/init script | Git Bash could not start its Windows shared runtime in this workspace. SQL within the init script was exercised separately. |

**Next milestone:** close the Phase 1 gate on a networked Docker runner, retain the wrapper/lockfile and initialize local Git where permitted. Phase 2 identity work has not started. Interview trade-off: readiness checks the database because the application needs it to serve requests. Liveness checks the process so a database outage alone does not trigger application restarts.

Suggested commit: `build: establish MedQueue local full-stack foundation`.

## Historical Phase 0 review

**9 December 2026 · Phase 0 architecture review complete. READY WITH CONDITIONS. Phase 1 awaits owner approval.**

| Area | Current state | Evidence |
| --- | --- | --- |
| Starting workspace | Empty directory, outside a Git work tree | Directory inspection and git rev-parse before creating documents |
| Requirements | Reviewed complete submitted attachment, sections 1–23 | MVP, advanced and future classifications in [requirements](docs/requirements.md) |
| Architecture | Documented planning baseline | [Design index](README.md), [decisions](docs/decisions.md) and [roadmap](PROJECT_ROADMAP.md) |
| Versions | Official compatibility references reviewed; compilation and integration still pending | [Stack](docs/stack.md) |
| Verification | Phase 0 document inventory, relative links, Markdown fences and diagram declarations checked | Application tests, load measurements, rendered diagrams and restore drill pending |
| Implementation | No backend, frontend, dependency install, migrations, Git initialization, infrastructure or deployment performed | Workspace contains planning Markdown only |

**Next milestone:** after approval, Phase 1 creates the reproducible local skeleton and tests the pinned toolchain. First gate: frontend build/typecheck, backend build, Flyway migration on PostgreSQL, health/readiness and one same-origin web smoke check.

**Open assumptions for review:** one browser-only backend instance; one doctor/department assignment per hospital; one session is one queue; walk-ins consume unused same-day slots; fixed slot duration within a session; public board polls a redacted view. Queue timing and fairness policies are configurable design candidates with documented MVP defaults. The principal implementation risks are competing commands, tenant data leakage and stale live views. Their tests are specified in the [verification plan](docs/verification-and-deployment.md).

Reviewed all 13 baseline Markdown files against the original 23-section brief. Changes, release evidence, concurrency acceptance cases and open gates are indexed in the [review](docs/architecture-review.md). Release records and official compatibility documentation were inspected. Workspace access to the raw npm registry failed at DNS resolution; the web reader could not retrieve the exact Maven Central POM. Resolution, peer checks, compilation, DB enforcement and benchmark results are pending. Markdown links/fences were checked; no Mermaid CLI was found on PATH. Phase 1 has not begun.
