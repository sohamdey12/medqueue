# MedQueue pre-implementation architecture review

9 December 2026 · Decision: **READY WITH CONDITIONS** · Scope: documentation only

## Executive summary

The 13 baseline documents cover the original brief's core outpatient workflow. The strongest design decision is keeping appointment capacity, check-in, queue state, audit and the in-app inbox on the same PostgreSQL primary. One commit can settle a disputed slot and preserve the evidence explaining who won. The architecture is suitable for starting a foundation milestone once the owner approves. The project has no executable evidence yet.

The review preserves all six roles, manual clinical priority, the public token board, strong local consistency and eventual client updates. The original proposals for rotating JWTs, recurring schedules, external delivery, caching and brokers have explicit alternatives or promotion gates. Redis, Kafka, cloud and AI remain identifiable advanced work items with acceptance experiments.

## Technology version verification

[Stack and source ledger](stack.md) records the selected release, its purpose and its upstream evidence. Java 21 is within Boot 4.1.3's documented Java 17–27 range; Maven 3.9.16 exceeds its 3.6.3 minimum. PostgreSQL 18.7 is a supported minor. Flyway publishes PostgreSQL 18 support via a database-specific module. The Boot BOM supplies the Spring Security/Data, Hibernate, servlet/WebSocket, JDBC, migration and test family. OpenAPI 3.1.1 is a static contract and adds no JVM library version constraint. [Adoptium JDK 21](https://adoptium.net/temurin/releases?version=21) · [Boot requirements](https://docs.spring.io/spring-boot/4.1/system-requirements.html) · [Boot coordinates](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html)

Updated React and DOM together to 19.3.1. Recorded exact stable candidates for TypeScript 5.9.3, Node 24.23.0, Vite 8.4.2 and plugin 6.3.1, Router, Query, STOMP and frontend test tools. The Vitest 4.1 line explicitly supports Vite 8. Direct registry retrieval was incomplete; vendor and indexed package release records do not establish the full installed graph. Future tooling such as k6, Kafka and Redis has no current dependency pin. [Vitest compatibility](https://vitest.dev/blog/vitest-4-1) · [Package evidence and verification limitations](stack.md)

## Findings and corrective actions

| Priority | Finding and consequence | Correction and verification gate |
| --- | --- | --- |
| Critical correctness | FK and enum checks alone permitted a committed COMPLETED appointment with a WAITING entry. | Deferred pair validation checks the final transaction state from both tables. Test illegal one-sided SQL updates and legal joint transitions at real COMMIT. |
| High privacy | The public route promised an active demo display without a publication field or withdrawal command. | Default-off session flag, hospital-admin command, no-store token-only DTO, uniform 404 and clear withdrawn display. Exercise enable → publish → withdraw. |
| High authorization | Concurrent last-admin revocations and background polling could defeat admin availability and idle expiry respectively. | Serialize last-admin checks; enforce logical idle and absolute expiry independent of polling. Test concurrent revocation, active tabs and open sockets. |
| High persistence | Two modules could map and overwrite different fields of the same session entity. | Scheduling owns persistence; queue owns operations and uses that API inside one transaction. Avoid stale whole-row updates. |
| High retry risk | Patient display names cannot distinguish a duplicated walk-in from a different arrival. | Scope retry receipts to authenticated intent. Replay the same key; two distinct keys competing for capacity resolve at the DB. |
| Medium integrity | Reference shape, account kind, grid bounds and duration checks were partly implicit. | Document same-patient replacement FK, self-link rejection, constrained fields, account-kind and slot guards. Direct-write negative tests required. |
| Medium delivery | Future multi-node auth, scheduled tasks, cloud and forecasting lacked individual promotion tests. | Roadmap now names a trigger, failure scenario or evaluation for each optional investment. |
| Medium reproducibility | Floating frontend lines and a version compatibility claim could be mistaken for an install result. | Record stable reference patches and evidence level. Resolve, inspect advisories and lock the actual dependency tree before declaring the foundation verified. |

## Concurrency risks and test matrix

Each row describes a planned test. All successful domain writes include their matching audit and durable inbox effects where applicable. The service performs external fan-out only after commit. Locks follow the global order in [workflows](workflows.md).

| Race or failure | Transaction and arbitration | Expected durable outcome and verification |
| --- | --- | --- |
| 100 patients, one slot | Each gets its own transaction, actor/key lock, shared session lock and exclusive slot lock. Re-read occupancy after waiting. Partial unique index is final enforcement. | Barrier-start separate clients; one 201, 99 business conflicts, one consuming row/receipt/creation audit/BOOKED item. Treat timeout or 5xx as a failed test. |
| Cancel vs book | Lock same slot before appointment. Cancel releases only a CONFIRMED, eligible booking. | Booking wins lock first → conflict; cancellation first → new booking can commit. Assert exactly the permitted serial outcome and preserved history. |
| Competing moves | Lock both sessions and both slot keys in sorted order; recheck source/destination. | Two sources targeting one free slot → one move; loser keeps source. Occupied reciprocal targets cannot be swapped by independent moves. Inspect both histories. |
| Failed move after source update | Source status, replacement, receipt, audit and inbox are one transaction. | Inject failure before commit; original still CONFIRMED, no replacement or success effects. |
| Duplicate check-in / multiple arrivals | Exclusive session then slot and appointment locks; entry PK is appointment ID, scoped token unique. | Duplicate returns same token. Concurrent distinct arrivals receive distinct increasing tokens; rolled-back allocation leaves no entry or counter change. |
| Walk-in vs walk-in/booking | Keyed walk-in takes session exclusive from outset; create identity, book, enroll and increment counter together. | Repeat same key → same reference/token. Distinct requests for last capacity → one winner; count accounts and inbox after rollback. |
| Competing call-next or start | Exclusive session lock, expected revision and unique partial current-entry index. | Same expected revision advances once. At most one CALLED/IN_CONSULTATION. Stale commands refetch; state pair and revision agree. |
| Duplicate request / key reused | Serialize actor/key in PostgreSQL before receipt lookup. Hash covers method, path and canonical request. Reauthorize replay. | Identical body after lost response returns original result; changed body yields 409. Same UUID under another actor cannot expose receipt. |
| Deadlock, timeout or process crash | Uniform ordering, short transactions; bounded retries in new transactions for deadlock/serialization failure. Exhaustion yields retryable 503. | Inject a retryable failure, verify no partial effects or duplicate success. Crash after commit before fan-out; recover from durable inbox and snapshot. |
| Multiple app instances | Shared primary arbitrates row/advisory locks independent of JVM. Broker and auth are separate scaling concerns. | Phase 9C routes conflicting HTTP commands to two processes and repeats DB assertions. Test revocation and message delivery across nodes separately. |

## Trade-offs, security and cross-document review

The [authentication ADR](decisions.md) retains browser sessions and specifies fixation, CSRF, expiry, revocation, Redis-backed sessions, WebSocket and mobile implications. Hospital and ownership checks remain mandatory for every command and subscription. Both database and service rules are needed: composite FKs protect stored tenant relationships, while role grants and scoped queries determine who may read or write. Use separate audit and migration privileges; logs, screenshots, public boards and fixtures use synthetic information only. No compliance assessment has taken place.

Queue policy remains clinician-assigned URGENT/HIGH/NORMAL. Non-urgent aging uses the same deterministic comparator as ETA simulation, never interrupts a current consultation and cannot overtake an urgent patient. A stream of urgent arrivals can still delay a normal patient indefinitely. Slot-limited walk-ins, persistent tokens/revisions, snapshot repair and pause-aware estimated ranges match the state machines. A session-wide lock intentionally bounds writes per doctor session; contention tests must measure this trade-off.

Package direction supports isolated policy tests and keeps a future email worker or read model extractable. A future estimator can fail independently of booking or priority. Role-aware React navigation is a usability feature; the server enforces every decision. Planned frontend checks cover keyboard access, narrow viewports, errors, empty states, conflicting bookings and live reconnect. Planned deployment covers one same-origin Nginx entry point, private DB, Actuator readiness, CI and an actual restore drill. No code, cloud resources or dependency installation were needed for this review.

## Documents changed

Stack pins and evidence → stack.md. DB guarantees → database.md. Session ownership → architecture.md. Lock ordering and walk-ins → workflows.md. Display control → api.md. Auth risks and admin locks → security.md. Authentication ADR → decisions.md. CI and negative tests → verification-and-deployment.md. Adoption gates → PROJECT_ROADMAP.md. Review entry and decision → README.md and PROJECT_STATUS.md. AGENTS.md and requirements.md were reviewed; their milestone boundary and MVP objectives still apply.

## Remaining limitations and Phase 1 checklist

- [x] Review all baseline files against the original brief and retain the advanced roadmap.
- [x] Document one authority per transaction, a scoped authorization policy, deterministic queue semantics, failure cases and acceptance evidence.
- [x] Check local Markdown destinations, fences and Mermaid block declarations. Visual rendering remains pending; no Mermaid CLI was available on PATH.
- [ ] Obtain owner approval before starting Phase 1.
- [ ] On an approved networked runner, retrieve artifacts, verify supported/security-fixed patches and checksums/digests, inspect the effective BOM and npm peer/engine graph, then commit wrapper and lockfile.
- [ ] Produce a clean Java build, frontend typecheck/build, Flyway smoke migration against PostgreSQL and a same-origin readiness check before signing off the foundation.
- [ ] At their respective milestones run actual role/tenant, race, WebSocket, accessibility, E2E, capacity and recovery tests. Performance targets, database triggers and multi-node behavior remain design commitments.

**READY WITH CONDITIONS** applies to beginning the foundation after approval. Only executed checks can close its acceptance gate. Suggested commit: `docs: audit MedQueue architecture and strengthen pre-implementation gates`.
