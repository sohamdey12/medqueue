# Booking, queue and real-time protocols

All times use a server Clock. Business commands use short PostgreSQL READ COMMITTED transactions. Lock acquisition, validation, domain changes, audit and durable inbox writes share one commit. Never wait for a browser, email provider or broker while holding a database lock.

## Scheduling and booking

Publish a dated session within a hospital, validating active assignment and complete equal-length slots. Adjacent half-open sessions may touch. Split around breaks. A bookable slot has an active facility/department/assignment, future start within 30 days, open capacity, and a session that is not CLOSED. A temporary queue pause affects serving, not future bookings. Calendar reads may age immediately.

| Source | Command and guard | Result |
| --- | --- | --- |
| No booking | Book; eligible patient, slot available | CONFIRMED plus receipt, audit and inbox |
| CONFIRMED | Patient cancel before start or scoped front desk resolves before check-in | CANCELLED; only eligible future capacity becomes visible again |
| CONFIRMED | Reschedule within same hospital, different eligible slot; patient cutoff as above | Old row RESCHEDULED, linked replacement CONFIRMED |
| CONFIRMED | Check in, same hospital-local day, from 30 min before slot until session end; open or paused session | CHECKED_IN plus one WAITING entry |
| CONFIRMED | Staff no-show after slot start + 15 min | NO_SHOW; consumes capacity |
| CHECKED_IN | Doctor starts the CALLED entry | IN_CONSULTATION |
| CHECKED_IN | Staff records departure or absence according to entry rules | CANCELLED or NO_SHOW and matching entry state |
| IN_CONSULTATION | Assigned doctor completes | COMPLETED |

```mermaid
stateDiagram-v2
  [*] --> CONFIRMED
  CONFIRMED --> RESCHEDULED
  CONFIRMED --> CANCELLED
  CONFIRMED --> NO_SHOW
  CONFIRMED --> CHECKED_IN
  CHECKED_IN --> CANCELLED
  CHECKED_IN --> NO_SHOW
  CHECKED_IN --> IN_CONSULTATION
  IN_CONSULTATION --> COMPLETED
```

Terminal states have no outgoing transitions. A reschedule creates a new reference. Returning to a slot that was released creates a new appointment.

```mermaid
sequenceDiagram
  participant P as Patient
  participant A as Booking service
  participant D as PostgreSQL
  participant W as Live adapter
  P->>A: Book slot with retry key
  A->>D: Claim retry key and check receipt
  A->>D: Lock session shared and slot exclusive
  A->>D: Recheck capacity and insert confirmation, receipt, audit, inbox
  D-->>A: Commit
  A-->>P: 201 with appointment reference
  A--)W: Committed inbox change
```

**Lock order.** For keyed commands acquire a transaction-scoped PostgreSQL advisory lock on a deterministic 64-bit hash of actor + key. Compare the full key and request digest in the receipt table; hash collisions merely serialize unrelated requests. Replay an identical successful request with its original status and response, after checking current authorization. Changed input with the same key → 409. A rollback leaves no receipt. Use PostgreSQL as the single lock service. Keep the same key on an unknown network outcome.

Acquire required session rows in ascending UUID order first (FOR SHARE for ordinary booking/cancellation/rescheduling, FOR UPDATE for session edits, queue actions and walk-ins). Choose the strongest required lock at the start. Then lock affected slots by (session_id,slot_no), then appointments by id, then entries. If IDs were discovered via unlocked reads, re-read relationships and state after acquiring locks. Session-locking coordinates capacity with closure. Use separate statements after locking to get fresh committed visibility at READ COMMITTED. Staff grant/deactivation operations and facility retirement must coordinate with writes to active resources; hold shared locks on required active scope/assignment rows before session locks, and use the same parent-first order in admin changes.

```mermaid
sequenceDiagram
  participant A as Patient A
  participant D as PostgreSQL
  participant B as Patient B
  A->>D: Lock the free slot
  B->>D: Request same slot lock and wait
  A->>D: Insert consuming booking and commit
  D-->>B: Grant slot lock
  B->>D: Recheck consuming appointments
  D-->>B: Slot occupied
  Note over B,D: Return 409 SLOT_TAKEN
```

The partial unique index also rejects a conflicting insert if a future writer misses the lock. Map the specific violated constraint to SLOT_TAKEN after rollback. Do not translate unrelated integrity errors into a booking conflict. Reschedule locks both sessions and both slots in the same global order, validates the source again, updates its state and inserts the linked replacement plus one RESCHEDULED inbox item. Any failure rolls back both. Cancel only locks the original resources. Release all locks on commit/rollback. Keep lock/statement timeouts below the HTTP deadline. Retry SQLSTATE 40P01 or 40001 at most twice with jitter around a fresh transaction; lock/pool exhaustion after budget → retryable 503. Benchmark timeouts under contention separately from business conflicts. [PostgreSQL row locks and deadlocks](https://www.postgresql.org/docs/18/explicit-locking.html)

## Arrival and service

The session itself is the durable queue. Creating the session initializes OPEN, next_token=1 and revision=0. Patients join through check-in. A walk-in at the desk uses an eligible upcoming same-day slot within 30 minutes, the same booking rules and an atomic check-in. For a new synthetic patient, create a non-login patient reference with a generated unique demo email in that transaction. Reject a full session without creating a patient or token.

```mermaid
sequenceDiagram
  participant R as Reception
  participant Q as Queue service
  participant D as PostgreSQL
  R->>Q: Check in confirmed appointment
  Q->>D: Lock session, slot and appointment
  alt Prior entry exists
    D-->>Q: Existing entry and token
  else First check-in
    Q->>D: Take next_token then increment counter
    Q->>D: Insert WAITING, mark CHECKED_IN, increment revision and audit
    D-->>Q: Commit together
  end
  Q-->>R: Token scoped to that session
```

Never allocate with MAX(token)+1. A duplicate check-in returns the existing token without reviving a terminal entry. Prefix tokens with the displayed doctor/session context so that token 12 in two sessions has a clear meaning. Every effective queue mutation increments session.revision exactly once under its exclusive lock. Staff commands except first/replayed check-in and keyed walk-in carry expectedRevision. Compare under lock; a stale command returns 409 STALE_QUEUE and a refresh link. This prevents two rapid staff clicks from silently advancing the queue twice.

```mermaid
stateDiagram-v2
  [*] --> WAITING
  WAITING --> CALLED
  CALLED --> CALLED: recall
  CALLED --> SKIPPED
  SKIPPED --> WAITING: restore
  CALLED --> IN_CONSULTATION
  IN_CONSULTATION --> COMPLETED
  SKIPPED --> NO_SHOW
  WAITING --> CANCELLED
  CALLED --> CANCELLED
  SKIPPED --> CANCELLED
```

| Action | Guard and joint effect |
| --- | --- |
| Call next | OPEN, now ≥ session start, no CALLED/IN_CONSULTATION entry. Select first eligible WAITING under the session lock; mark CALLED, stamp called_at and write a private turn alert on first call. Appointment stays CHECKED_IN. |
| Recall / skip / restore | Recall a CALLED token and update called_at. Skip releases the current service position. Restore a SKIPPED entry with original token and check-in time. Appointment stays CHECKED_IN. |
| Start / complete | Assigned doctor only. Start CALLED while OPEN; complete IN_CONSULTATION even while paused. Set appointment and entry statuses together, stamp consultation times and audit. |
| No-show / departure | For an enrolled absence, skip after a call then allow staff no-show from SKIPPED ≥10 minutes after latest call. Explicit departure cancels WAITING/CALLED/SKIPPED. Update appointment and queue together. Distinct from no-show before check-in. |
| Priority | Assigned doctor or active CLINICAL_STAFF may set NORMAL/HIGH/URGENT on WAITING or SKIPPED with an operational reason code. Record actor, old/new priority and reason. No automated clinical inference. |
| Pause / resume / close | OPEN ↔ PAUSED. Pause stops new calls and starts; check-in and completing current service are allowed. Close from OPEN/PAUSED only with all appointments terminal and session ended; CLOSED is final. Overrun can finish after scheduled end. |

## Selecting the next patient

Evaluate under one session lock at a single server time. Only WAITING entries compete. URGENT entries may be called immediately after the session starts. Others become eligible at their scheduled slot start. Select URGENT first, then an elevated band (HIGH plus NORMAL waiting ≥30 minutes since becoming eligible), then other NORMAL entries. Within a band sort by scheduled start, check-in time, then token ascending. Restore retains check-in time. An elevated NORMAL competes fairly with HIGH while urgent patients retain precedence. Persist priority only when assigned by a person. Aging affects selection without changing recorded clinical priority. A long urgent backlog can postpone all other patients; display the delay and leave decisions to clinical staff.

## Waiting-time estimate

1. From one consistent snapshot, take the most recent 20 completed visits for this doctor in the same hospital over 30 days. With ≥5 samples use median duration, clipped to 5–120 min; otherwise use session.slot_minutes. Call the result D. Median limits the effect of one unusually long visit.
2. Set a simulated clock to max(now, session start). For an IN_CONSULTATION patient add max(2 min, D − elapsed); for CALLED reserve D. The two-minute floor signals an overrun. The current patient's own screen shows “called” or “in consultation”.
3. Simulate the same eligibility, aging and tie-breaks as call-next at that clock. If none is eligible, advance to the next slot start. Add D per patient until the target is selected. Ignore skipped entries. Position is projected service order including the current token, starting at one.
4. Let W be minutes until selection, rounded up. Show [max(0, floor(0.75W)), ceil(1.25W + 2)] minutes, with asOf and “estimate”. This is a display range, not a statistical confidence interval. Paused → estimate unavailable; closed, skipped, terminal or unenrolled → no position or ETA. Use the same read clock for the whole response. Recompute on change and periodic refresh for time-based aging.

Example: at 10:00 the current consultation has lasted 6 min and D=15. One eligible patient precedes the target. Estimated wait is 9+15=24 min, displayed as 18–32 min. An urgent arrival, pause or overrun changes the next snapshot. Use a pure WaitingTimeEstimator taking an immutable operational snapshot; the queue command service never uses its output to grant priority.

## Live delivery

```mermaid
sequenceDiagram
  participant S as Staff
  participant J as Spring Boot
  participant D as PostgreSQL
  participant C as Subscribed browser
  S->>J: Authorized REST command with expected revision
  J->>D: Mutate session and commit revision
  J--)C: STOMP invalidation with committed revision
  C->>J: Fetch authorized snapshot
  J->>D: Read consistent projection
  J-->>C: Snapshot plus revision and asOf
```

Connect on /ws using the same session cookie and CSRF token in STOMP CONNECT. Allow subscriptions to /topic/h/{h}/sessions/{s} only for staff scoped to that session. Deliver an opaque QUEUE_UPDATED hint to enrolled patients on /user/queue/updates, including other affected patients after order changes; send APPOINTMENT_STATUS_CHANGED and NOTIFICATION_CREATED privately to their owner. Event fields: schemaVersion=1, eventId UUID, type, resourceId, revision (queue events), occurredAt. Use a bounded post-commit executor for fan-out; on overflow log a counter and rely on resync. Private destinations use the server principal. Never accept a client-supplied recipient. See [subscription policy](security.md).

Subscribe and immediately fetch a snapshot while buffering hints. If the highest buffered revision exceeds the snapshot revision, fetch again. Periodic reads repair updates lost during initial subscription setup without depending on broker receipts. Drop duplicates/older revisions; a gap or newer hint triggers refetch. Apply only the newest response; for equal revision use latest asOf. Use one read-only REPEATABLE READ transaction for multi-query snapshots. Reconnect with jittered exponential backoff (1–30 s), heartbeats every 10 s, refetch on reconnect/focus and every 15 s while visible. Periodic reads also repair a missed final update. Stop and reauthenticate on session expiry. Public screens use their own five-second poll with a redacted DTO.

```mermaid
sequenceDiagram
  participant A as Appointment or queue
  participant D as PostgreSQL
  participant L as After-commit listener
  participant P as Patient browser
  A->>D: Store business change, audit and inbox item
  D-->>A: Commit
  A--)L: Notify recipient of change
  L--)P: Private inbox invalidation
  P->>A: Read durable inbox
```

Restart discards local sessions and transient hints. On login, restore open/paused state, revision, current token, entries and next_token directly from PostgreSQL. A later reliable external delivery requirement warrants an outbox, described in [decisions](decisions.md).

## Concurrency details for implementation

For all writes use one total lock order within each class of resource. Acquire the actor/key advisory lock first where applicable; then stable scope rows in a documented table order (account, hospital, department, membership, doctor assignment; keys sorted within each table), sessions by UUID, slots by compound key, appointments by UUID, then entries. Resolve IDs before locking and revalidate under the locks. Use the same order in administrative revocation/retirement. Avoid taking a weaker lock first if a stronger one will be needed. A newly inserted private walk-in account cannot be targeted by another transaction before commit.

Only the same logical walk-in retried with the same key is deduplicated. Different keys competing for the final slot have one winner. Do not merge two people by display name. For different slots, independent keyed creations can represent distinct patients. Bound retries at the outer transaction boundary. A database rollback discards mutations, audit, inbox and successful receipt together. A timeout after commit is resolved with the same key. PostgreSQL advisory and row locks apply across separate JVMs using the same primary database.

## Patient verification

Registration progresses from details to delivery channel, pending code, verified contact and account creation. A successful registration returns the patient to sign-in. The browser session holds one challenge with a ten-minute deadline and five check attempts. A new send replaces the previous challenge. Only an approved registration challenge for the submitted destination can create an account.

Recovery starts with a verified phone. The start response is generic. A successful code check permits one password change for the patient and account version captured at initiation. The database advances the account version on password change, which invalidates active sessions. Existing accounts without contact details can enroll after reauthenticating in their profile.
