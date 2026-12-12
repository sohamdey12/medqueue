# Architectural decisions and evolution

Status of these decisions is **proposed Phase 0 baseline**. Implementation evidence and superseding decisions belong here as milestones finish.

| ADR | Decision and reason | Alternative and cost of the choice |
| --- | --- | --- |
| 01 · Deployment unit | One feature-based Spring Boot process and one PostgreSQL database. A front-desk check-in can update appointment, queue and audit in one commit. | Independent services add network failures and distributed consistency work before there is a scaling need. Module boundaries still permit later extraction. |
| 02 · Storage | Relational keys, checks, partial unique indexes and ordered transactions express capacity and ownership directly. | A document store would require equivalent cross-record guarantees in application code. Reporting joins are a benefit here. |
| 03 · Booking concurrency | Lock the slot row, recheck availability, insert with a consuming-booking unique index. Different slots can be booked concurrently. | Optimistic versioning works if conflicts are rare but adds retry paths; a conditional UPDATE can claim capacity in one statement but duplicates occupancy if appointments also represent it. Unique-index-only insertion elegantly resolves competing inserts, but slot blocking and rescheduling still need coordination. Redis leases add an outage path and lease-expiry races; DB enforcement remains necessary. |
| 04 · Queue ownership | An exclusive session row lock serializes token allocation, ranking and call-next. Revisions detect stale UI intent. | A Java PriorityQueue loses state on restart and each JVM would have its own ordering. Database serialization limits one session's mutation throughput; independent sessions progress concurrently. |
| 05 · Browser auth | Same-origin, opaque server sessions, CSRF, revocation and socket disconnect. | JWT plus rotating refresh tokens adds rotation, reuse detection and revocation state. Reconsider for independent API clients. In-memory sessions require login after restart and shared sessions for replicas. |
| 06 · Tenancy | Follow persisted resource relationships and scope every query; enforce cross-tenant structural relationships with composite keys. | Separate databases per hospital add operational cost. PostgreSQL row-level security is a potential second layer if future tenancy complexity justifies managing DB principals/context safely. |
| 07 · Live UI | REST commands; STOMP invalidations after commit; versioned private REST snapshots. Public display polls a separate DTO. | Polling alone costs repeated reads and gives slower active staff feedback. SSE is a simpler one-way alternative; STOMP implements the brief's authenticated subscriptions and heartbeats. A transient hint can be lost; periodic reads repair it. |
| 08 · Delivery | Create durable inbox and audit rows synchronously with business changes; only fan-out is asynchronous. | Publishing external email inside a transaction can notify on rollback. A broker for every UI change complicates the first build. Reliable external effects require durable delivery state. |
| 09 · Schedules and tokens | Publish immutable dated sessions with equally sized slots; use the session itself as the queue and handle a walk-in within existing capacity. | Recurrence, holiday exceptions and independent walk-in capacity require extra rules for already booked dates. Add them when manual session entry becomes a pain point. |
| 10 · Boundaries and patterns | Repository for persistence, enum transition functions for state, a single estimator strategy for a future model, after-commit observers for views. Use transaction scripts per use case and Java records for DTOs. | One class per state, generic service factories, separate user/profile/role catalogs and multiple adapter layers would obscure the commands. Add an email provider adapter only when that integration exists. |
| 11 · Consistency | Booking, queue, audit and in-app message creation are strongly consistent in one DB transaction. Socket views and future delivery/analytics tolerate lag. | Requiring clients to receive events before a booking succeeds makes their connection part of the booking's availability. |

## Optional engineering investments

None of the following is required to reach the MVP finish line. Advanced milestones can be selected independently when their trigger applies.

| Tier and addition | Trigger / problem solved | Simpler starting point and trade-off |
| --- | --- | --- |
| Advanced · recurring schedules and Spring Scheduling | Repetitive slot entry, reminder deadlines. Materialize a bounded horizon per doctor; lock doctor/date, insert idempotently, flag booked conflicts and notify after resolution. | Manually publish dated sessions; staff explicitly handle no-shows. Never silently cancel on leave. |
| Advanced · Mailpit, email, preferences, reset/verify | Demonstrate out-of-band delivery and recovery locally without sending real mail. Use hashed single-use expiring tokens, neutral initiation responses, rate limits and revoke sessions on reset. | In-app inbox and synthetic accounts complete the visit workflow. |
| Advanced · PostgreSQL delivery worker/outbox | Accepted work must survive crash between DB commit and an external send. Write event/job in business transaction. A bounded worker leases ready rows, retries with backoff and records attempts. | Inline durable inbox plus transient hints; no outbox for purely local display refreshes. A jobs table is enough for one delivery channel. |
| Advanced · Kafka, idempotent consumers | Measured need for independent consumers, replay or isolation from a slow downstream. Couple it with an outbox at this point. | A PostgreSQL job worker covers reliable email with fewer services. Kafka alone does not close the DB-to-publish crash window. |
| Advanced · Redis cache-aside | Repeated tenant directory reads dominate measured DB time after indexing. Keys include tenant/filter/schema version, short TTL ~60 s with jitter, invalidate after writes; DB fallback and hit/miss metrics. | Browser caching and indexed SQL. Avoid patient responses, queue authority, session locks and confirmed availability in this cache. |
| Advanced · k6, EXPLAIN and low-cardinality Micrometer timers | Need reproducible evidence of tail latency and contention; record before/after. | Functional concurrency test and basic Actuator health/logging first. |
| Advanced · Prometheus and Grafana | Recurring multi-run monitoring or incidents call for historical trends/alerts. Track p95, saturation, lock waits, socket count, delivery failure and backlog. | Basic health and structured logs with correlation ID. Add scrape/dashboards via optional profile only. |
| Advanced · charts and CSV | Administrators need date-bound trends and aggregate exports. Define wait = start−check-in, consultation = completion−start, no-show rate = no-shows / (completed + no-shows) over scheduled date, null when denominator zero. | Daily SQL count tables, paginated drill-down. Add a chart library only when visual trends aid a decision. |
| Future · shared sessions and broker relay | A second app replica must authenticate the same user and deliver all queue events. | One JVM simple broker and local login sessions. Shared sessions alone cannot route subscriptions between nodes. |
| Future · managed DB/VM, OIDC, object storage | Require dedicated operations, institutional identity or an approved document workflow. Each introduces cost, permissions and retention decisions. | Local Compose, cookie login and no uploaded documents. |
| Future · forecasting, Spring AI, LLM or pgvector | A concrete evaluated prediction or policy-retrieval use case, suitable consent/data and a safe baseline. | Rules ETA, aggregate SQL, curated FAQ. No AI dependencies or external patient data in MVP. |

### Reliable messaging if introduced

Persist eventId, schemaVersion, eventType, aggregateId, hospitalId, revision, occurredAt and minimal payload. Example topics medqueue.appointments.v1 and medqueue.queues.v1; partition by appointment or session ID for per-resource order. Choose notification and analytics consumer groups independently. Simpler first publisher: one ordered worker; if parallelized, ensure only one outstanding publish per aggregate, claim with leases and SKIP LOCKED, recover expired leases, mark sent after broker acknowledgement. Crash after acknowledgement can publish twice. Deduplicate by unique (consumer,eventId) committed with each local side effect. For external email use a stable provider idempotency key when supported; a crash after a provider accepts can still duplicate mail. Use bounded retries, exponential backoff, dead-letter review and controlled replay; monitor oldest undelivered event. Redact payloads and expire published/processed records after the replay window. Test outage, crash/replay, duplicates and order before claiming reliable delivery.

### Scaling order and AI boundary

First inspect query plans, projections and indexes; measure pool and lock waits. Keep each hot session's command short. Scale one host vertically and control fan-out before adding replicas. If replicas become necessary, introduce shared auth sessions, revocation propagation, a STOMP broker relay/shared fan-out and idempotent job coordination together. Keep reads used to commit bookings on the primary; future replicas can serve lag-tolerant aggregates. Reserve extraction of a notification worker for independently measured delivery load. No Kubernetes, service discovery, Elasticsearch or microservices are in the roadmap.

```mermaid
flowchart TD
  E[Completed synthetic visits] --> F[Minimized operational features]
  F --> V[Offline temporal evaluation]
  V -->|Approved candidate| M[Versioned ETA model]
  S[Authorized queue snapshot] --> I[WaitingTimeEstimator]
  I --> R[Rules estimator]
  I -.->|Future bounded inference| M
  R --> O[Estimated range]
  M -->|Healthy validated result| O
```

Use durations, local time, counts, department and arrival patterns known at prediction time. Exclude names, notes and outcomes from future visits; split training and testing chronologically to avoid leakage. Compare absolute wait error, interval coverage and error by department against the rule baseline. Synthetic data demonstrates the pipeline only. Promote a model after evidence of improvement, bound inference time and fall back on timeout, missing inputs or drift. Never consult the estimator for priority assignment. Later demand forecasting uses aggregates; resource recommendations require human approval. A future administrative assistant is limited to authorized policy retrieval and user-confirmed administrative actions.

## Risks to revisit at implementation reviews

| Risk | Detection and mitigation |
| --- | --- |
| Lock inversion or transaction spans too much work | Explicit parent/session/slot/appointment lock order, bounded retries, test races and inspect lock waits. |
| Snapshot leaks or missing hospital predicates | Typed public and private projections, adversarial two-hospital fixtures, scoped queries, revocation tests. |
| Time-zone ambiguity or changed schedule strands a booking | Validate explicit offsets against the hospital zone, reject ambiguous/nonexistent local input without disambiguation. Treat stored instants as immutable. |
| ETA drifts during urgent arrivals or long consults | Show a range, last update and paused/offline state. Compare with observed waits in the advanced benchmark. |
| Duplicate or lost external notifications | Local inbox in same commit, replayable job/outbox only for external effects; state delivery guarantees explicitly. |
| Careful DB design still permits a transition bug across tables | Single command owner for each combined transition, direct DB invariant checks after failures, read-only repair diagnosis before data edits. |
| Course/placement scope grows faster than demonstrable results | Finish the end-to-end path and evidence gates first. Optional infrastructure requires a recorded problem and a simpler alternative. |

## ADR 05 detail — browser authentication

**Decision:** retain Spring Security servlet sessions for the MVP. The only client is a first-party, same-origin browser and immediate withdrawal of hospital access matters. The session ID is an opaque credential; keep it in a Secure, HttpOnly, host-only cookie.

| Dimension | Browser session | Short-lived JWT access token with rotating refresh token |
| --- | --- | --- |
| CSRF and XSS | Cookies accompany requests, so unsafe methods and STOMP CONNECT require CSRF protection. HttpOnly limits credential extraction; XSS can still perform actions. | An in-memory bearer in an Authorization header reduces ambient CSRF on those routes, but injected JS can use it. Cookie-based refresh/logout need CSRF controls. |
| Fixation and expiry | Rotate ID at login; idle and absolute expiry are server decisions. | Issue new signed access and refresh credentials at login; validate signature, issuer, audience and expiry; bound refresh lifetime and detect reuse. |
| Logout and grant revocation | Invalidate session and disconnect its sockets; query active membership when authorizing a command. | Deleting a refresh token leaves issued access tokens usable until expiry unless denylisted or actively checked. Socket revocation still needs server action. |
| Frontend and sockets | Browser sends the cookie; STOMP inherits the handshake principal. No token refresh interceptor. | Browser needs refresh coordination, safe token handling and reconnection on rotation. Never put credentials in a WebSocket URL. |
| Replicas | Spring Session backed by Redis can share authentication; separately propagate revocations and socket messages. Fail closed on session-store loss. | Access signature verification can be local, but rotation, revocation, current roles and socket fan-out still need coordination. |
| Future mobile | Keep existing browser flow; add a separate client policy if needed. | OIDC Authorization Code with PKCE and mobile OS secure storage may fit a separately approved native client. |
| Cost | One instance keeps session operations local; restart requires login. | Key lifecycle, refresh persistence and replay handling add failure paths without an MVP consumer. |

Reopen when an independent client or a second replica is approved. Exercise both nodes and active sockets before claiming immediate revocation across instances. [Spring Security](https://docs.spring.io/spring-security/reference/servlet/integrations/websocket.html) · [Spring Session WebSocket integration](https://docs.spring.io/spring-session/reference/guides/boot-websocket.html)

## ADR 06 — serialized privileged identity writes (3C candidate)

**Decision:** keep one application transaction and use the existing bootstrap advisory transaction lock plus actual account/hospital/target row locks. Hospital and grant mutations go through two narrow owner-defined SQL functions; the service rechecks the principal and records audit inside the same transaction. Durable account authorization versions detect grant changes even when the grant set is restored.

**Trade-off:** serializing low-frequency privileged writes makes last-admin checks and future multi-hospital account deactivation easier to reason about; hashing and audit also hold this lock. No distributed lock or infrastructure is justified for the MVP. The application remains trusted and the SQL operations are not RLS. Measure contention before refining to ordered per-hospital/account locks; keep future platform deactivation and clinical commitment guards consistent with the chosen lock order. The 64-test 3C suite passed locally with disposable PostgreSQL. V7 extends the same coarse lock to account deactivation; multi-hospital checks include inactive hospitals so later reactivation cannot strand them. This conservative policy trades some administrative flexibility for a clear invariant. Expanded 3D verification remains pending.

## Directory metadata and patient verification

Twilio Verify owns OTP issuance and checking for SMS and SendGrid email. Keeping a single verification service avoids storing codes, managing a delivery worker or maintaining a second email-specific expiry policy. The application binds a challenge to one browser session, purpose and destination. Provider downtime interrupts verification, while established accounts can still sign in. The isolated browser suite uses a private HTTP fixture to verify the provider contract without contacting external recipients.
