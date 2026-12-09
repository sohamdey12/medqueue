# Verification, operation and deployment plan

## Test pyramid and fixtures

Run fast policy tests with a fixed Clock, then HTTP/security tests with real authentication, then integration tests on the production PostgreSQL major. Hibernate/H2 cannot demonstrate PostgreSQL partial indexes, row locks or exclusion constraints. Two hospital fixtures share one doctor across non-overlapping sessions; include two patients, two receptionists, a separate clinician and one principal with different grants in the two facilities.

| Milestone area | Checks and expected evidence |
| --- | --- |
| Foundation / migration | Wrapper build, TypeScript check, production bundle, empty DB migration, previous-version upgrade, app/DB readiness, CI on a clean checkout. |
| Identity / isolation | Registration role injection, invalid login, CSRF, session fixation/logout/expiry, revoked grants, exact patient lookup scoping and admin escalation. Test both HTTP and socket boundaries. |
| Scheduling / booking | Window edges in hospital time, adjacent sessions, overlap across hospitals for same doctor, block-versus-book, cancelled slot reuse, rejection of edits that strand bookings. |
| Appointment / queue policy | Table-driven tests for every allowed edge and all other edge pairs; linked status pairs and timestamp checks, atomic failed reschedule, duplicate check-in, uniqueness and fairness with a controlled clock. |
| Waiting time | No prior samples; four/five samples; one extreme outlier; 15-min example; early arrival, long overrun, urgent insertion, skipped, paused and terminal entries. Compare order with call-next over the same snapshot. |
| Frontend | Vitest and Testing Library for validation, keyboard actions, focus, empty/loading/error states, conflict retry, stale display, identity switch and private query cache eviction. |
| End to end | Playwright with separate browser contexts for patient, receptionist, clinician and doctor. Register, find doctor, book, reschedule, check in, change priority, call/start/complete; observe live and public views. Separate cancellation and failed-conflict paths. |
| Resilience | Stop app after commit before broadcast; refresh recovers committed token, revision and inbox. Simulate stale/out-of-order/duplicate hints, dropped final hint, socket disconnect, DB loss and restart. Check that no rolled-back event reaches an observer. |

### The 100-request booking test

1. Start a fresh PostgreSQL 18 Testcontainer with real Flyway migrations. Publish one future available slot and seed 100 distinct patients. Log in each client and obtain CSRF tokens before timing.
2. Call the real HTTP endpoint on a random server port with 100 independently scheduled requests, distinct UUID keys and connections/clients capable of overlap. Use a start barrier outside any database transaction. Use bounded timeouts; record pool size, overlap and the first/last arrival. Warm authentication so login throttling does not measure the wrong operation.
3. Release the barrier once. Expect exactly one 201 and 99 409 SLOT_TAKEN, no 5xx. Inspect using a new transaction: exactly one consuming appointment, one booking receipt, one creation audit, one BOOKED inbox for the winner, zero queue entries. Subscribe before the run to verify only committed winner events. Repeat on clean fixtures and retain run details.
4. Submit identical actor/key/body concurrently → both get the same confirmation; same key with changed payload → 409 KEY_REUSED. Drop the first response after commit and retry. Inject a failure just before commit → no success receipt, audit, alert or booking. Repeat in CI without wrapping the whole test in a rollback-only transaction.

| Additional race | Invariant after both transactions end |
| --- | --- |
| Cancel vs book / block vs book | Legal serial outcome, at most one consuming appointment, occupied slot never becomes blocked |
| Reschedule A→B and B→A, or two patients claim B | No partial move; failed source remains confirmed. Deterministic lock order and bounded retry on transient DB errors |
| Same patient checked in twice, many patients checked in together | One entry per appointment, unique tokens within session, counter never reused |
| Two operators call next with the same revision | At most one CALLED/IN_CONSULTATION; one revision wins, other command conflicts |
| Complete vs skip, restore vs no-show, priority vs call | Appointment/entry pair valid and audit agrees with the winner |
| Walk-in vs existing booking, revoke vs privileged write | No orphan walk-in identity or token on failure; no newly authorized operations after revocation commits |

### Capacity and performance experiment

Design example only: 10 hospitals, 500 doctors, 10,000 patients, 1,000 appointments/day, 100 active users. At one user action per 10 seconds average interaction rate is 10/s; a 5× burst gives 50/s. At 100 subscribed clients a 15 s safety refresh adds ~6.7 reads/s; 10 public screens at five seconds add 2/s. Budget ~60 HTTP requests/s for an initial burst exercise, then measure fan-out reads separately. Example: 8 lifecycle events/visit × 1,000 = 8,000/day or 0.28/s over eight busy hours; a tenfold spike is ~2.8/s before subscriber fan-out. Up to 100 active sockets with one tab each. A provisional 4 KiB per visit including indexes, audit and inbox is ~1.4 GiB/year before backups, WAL, unused slots or retention; measure actual sizes. A 30-day horizon at 16 slots × 500 doctors/day gives up to 240,000 slots. MVP shared cache memory requirement is zero.

Advanced k6 run: record commit, OS, CPU/RAM, Docker limits, JVM, connection pool, DB config/size and dataset. Warm up two minutes. Exercise 10 min at 100 virtual users, 70% discovery/availability, 20% queue reads, 10% writes on distinct slots, followed by the single-slot race separately. Record actual achieved RPS, p50/p95/p99, success/error/conflict counts, CPU, memory, DB pool wait, query plans and commit-to-client latency (within a controlled test clock). Publish raw results plus interpretation. System targets live in [requirements](requirements.md). **Performance report status: unmeasured.**

## Deployment topology

```mermaid
flowchart TD
  B[Browser] -->|HTTPS or loopback HTTP| N[Web container: Nginx and built React]
  subgraph Host[Single host with Docker Compose]
    N -->|Internal HTTP and WebSocket upgrade| J[Backend container: Spring Boot]
    J -->|Private SQL network| D[PostgreSQL container]
    D --- V[(Named data volume)]
  end
  D -.->|Operator backup| K[Protected dump outside host]
```

Build React in a Node builder and copy its static output into Nginx. Build the JAR with the Maven wrapper and run it in a Java 21 runtime as an unprivileged user. Serve SPA routes with index fallback, route /api/ and /ws explicitly before that fallback, pass Upgrade/Connection and configure proxy idle timeout above heartbeat interval. Keep Actuator on a private management port. Expose only the web port to loopback for the local demo. A deployed profile needs HTTPS, restricted network ingress and owner approval.

**Planned startup/runbook.** Provide .env.example with variable names only and separate migration/runtime credentials. On a clean checkout configure local secrets, run docker compose up --build, wait for pg_isready then Flyway migration and application readiness; smoke-test web, CSRF and directory. Liveness tests the process; readiness checks its ability to use the DB. Development may run Vite + Boot on the host against the same Compose database. Pin tested image digests. Normal shutdown preserves the volume. Run pg_dump in custom format to a protected destination, restore with pg_restore into an empty disposable database, apply any pending migrations, compare constraint/index presence and sampled appointment/token counts. Record recovery time. Aim at a daily backup (≤24 h data-loss target for host loss) and a ≤1 h local restore target; both require a drill.

| Symptom | Investigation and recovery |
| --- | --- |
| App live, readiness down | Check DB health, role grants, Flyway history and db connectivity. Preserve volume, fix cause, restart app. |
| 409 on a calendar entry | Fetch fresh slots. If transport failed, replay same key first; a new key represents a new intent. |
| Repeated 403 on REST or STOMP | Obtain fresh CSRF token after login, check origin, active grant and session; clear expired session through reauthentication. |
| Stale live board | Check broker subscription, heartbeat and proxy Upgrade, then fetch REST snapshot. Compare revision/asOf and stop displaying stale estimates as current. |
| Slow booking on hot session | Inspect pg_stat_activity, pool waits, lock duration and sequential scans. Remove slow I/O from transactions, obtain EXPLAIN (ANALYZE, BUFFERS) on synthetic data. |

Local Compose has the lowest operations burden and uses the existing machine. A future single VM with TLS and backups adds compute, disk, egress and operator patching. A managed DB plus multiple instances adds database instance/storage/backups, balancing, shared sessions and socket delivery costs. Size with observed load and a region-specific estimate before any provisioning; the MVP requires no paid service.

## Reviewed release pipeline

GitHub Actions PR checks run backend unit/MockMvc, real PostgreSQL migrations/integration tests with Docker, frontend locked install, lint/typecheck, Vitest and production builds. Run the Playwright journey against the assembled Compose stack by the MVP gate. Scan dependencies and images, archive sanitized results, block merge on failures. Build versioned images from approved commits. Deployment remains a separate, owner-approved action; document image digest, compatible schema and restoration point before any rollout. The Phase 1 foundation smoke workflow is present. Its execution and later milestone checks are pending.

Add negative fixtures for direct invalid appointment/entry pairs at COMMIT, simultaneous last-admin revocation, an unpublished/withdrawn display and passive polling across the idle timeout. At multi-instance adoption run the same booking and queue invariants through two JVMs with independent connection pools on the same PostgreSQL primary. See the [review matrix](architecture-review.md).
