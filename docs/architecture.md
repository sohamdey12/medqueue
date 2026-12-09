# Architecture and ownership

## System context

```mermaid
flowchart TD
  P[Patient] -->|Book and track own visit| M[MedQueue]
  D[Doctor and clinical staff] -->|Serve queue and assign priority| M
  R[Receptionist] -->|Book and check in| M
  A[Hospital and platform administrators] -->|Provision within scope| M
  M -->|Token display| W[Waiting room]
```

## Containers and trust boundaries

```mermaid
flowchart TD
  B[Browser with React] -->|HTTPS and WSS| N[Nginx]
  K[Public display browser] -->|HTTPS token snapshot| N
  N -->|Static assets| F[Built React files]
  N -->|REST and WebSocket upgrade| J[Spring Boot process]
  J -->|Transactions and projections| P[(PostgreSQL)]
  J -->|After commit| S[In-process STOMP broker]
  S -->|Through upgraded connection| B
```

The browser supplies intent and renders results. PostgreSQL decides whether a command can commit. A socket update prompts a fresh read. A dropped message changes what a screen knows for a short time; it cannot change who owns a slot.

## Backend components

```mermaid
flowchart TD
  H[HTTP request] --> F[Security filters]
  F --> C[Feature controller and validated DTO]
  C --> A[Application service transaction]
  A --> R[Transition and ordering rules]
  A --> P[Repositories and SQL projections]
  P --> DB[(PostgreSQL)]
  A --> E[After-commit listener]
  E --> S[STOMP broker]
```

## Module dependencies

Arrows mean “may call the public application API of”. All business commands may use identity policies and the audit writer. The real-time adapter listens to committed events. It cannot change business state.

```mermaid
flowchart TD
  Q[queue] --> A[appointment]
  Q --> S[scheduling]
  A --> S
  S --> D[directory]
  D --> I[identity]
  Q --> N[notification]
  A --> N
  Q --> U[audit]
  A --> U
  T[realtime] -.->|Consumes published changes| Q
  T -.->|Consumes inbox changes| N
```

| Module | Public responsibility and transaction boundary | Data and reasons for the boundary |
| --- | --- | --- |
| identity | Register/login, resolve current actor, provision or revoke a scoped role, end sessions. Public registration always assigns patient. | Accounts and memberships. A narrow hospital-identity FK is a persistence link, not a Java dependency on the directory package. |
| directory | Manage hospitals, departments and doctor assignments; expose active doctor and scope lookups. Validate clinician membership before assigning. | Facility and staff directory change independently of appointments. |
| scheduling | Create a dated session with its slots atomically. Return bookable capacity, lock session/slots and block unused capacity. | Owns session schedule facts and slot rows. Time structure is immutable once published; blocks and new sessions resolve changes. |
| appointment | Book, cancel, reschedule, return patient/staff history. Expose explicit transitions for check-in, start and completion inside a caller's transaction. | Appointment and booking receipt. It never calls queue. Status transition code is shared with the queue workflow. |
| queue | Check in, allocate tokens, serialize staff commands, compute ordered snapshots and ETA, select next patient. | Owns entry rows and operational fields on consultation_session. Scheduling creates that row with defaults; scheduling cannot edit counters, queue status or revision. |
| notification | Store an inbox item when a caller commits a relevant action. Retrieve/mark read for its recipient. | Small durable communication module. The inbox participates in the existing transaction; email later uses a worker. |
| audit | Append an allowlisted event in the command transaction. Expose a scoped read projection. | Independent immutable operational trail; no generic entity-diff serialization. |
| realtime | Authenticate handshakes/subscriptions, publish invalidations, disconnect revoked users. | No tables. Routes receive typed domain events only after commit. |
| reporting | Hospital-scoped read-only aggregates for a dashboard. | SQL projections over owned tables; document read dependencies. Add chart/report features only as needed. |

Use package-by-feature under com.medqueue. Put HTTP DTOs/controllers in api, transactional use cases and exported operations in application, pure policy/enum logic in domain, persistence and integration details in infrastructure. Add subpackages when classes exist. Repositories stay internal to the owner. Explicit projection SQL may join modules for reads. shared holds only transport error handling, a clock and correlation context. Enforce dependency direction by review initially; add a boundary test if a real violation recurs.

## Repository as it grows

| Location | Contents | First milestone |
| --- | --- | --- |
| Root Markdown and docs/ | Planning, contracts, decisions, status | 0, present |
| backend/src/main/java/com/medqueue/ | Feature packages above; one Maven project and one executable | 1 onward |
| backend/src/main/resources/db/migration/ | Forward-only Flyway scripts; synthetic fixtures in a dev/test-only location | 1 onward |
| backend/src/test/ | Unit, API, PostgreSQL and WebSocket tests alongside matching packages | 1 onward |
| frontend/src/app/ | Router, layouts, providers, role navigation, error boundary | 1 onward |
| frontend/src/features/ | identity, directory, scheduling, appointments, queue, inbox, administration | As workflows ship |
| frontend/src/shared/ | Typed Fetch wrapper, CSRF handling, Problem Details, common controls and time formatting | 1 onward |
| frontend/e2e/ | Multi-role Playwright journeys | By MVP release |
| compose.yaml, infrastructure/nginx/, .env.example | Local stack, proxy, configuration names and safe defaults | 1 onward |
| .github/workflows/, load-tests/ | CI when builds exist; benchmark scripts when workload exists | 1, then advanced |

## Frontend routes and workflows

| Audience and routes (planned) | Main task and behavior |
| --- | --- |
| Public /, /hospitals, /doctors, /h/:h/doctors/:id, /login, /register | Explain the service, filter by hospital/department/specialty/date, show local time zone and pick a slot. After login recheck slot availability. |
| Patient /me/appointments, /me/appointments/:id, /me/queue/:id, /me/inbox, /me/profile | Confirm → receive reference → cancel or choose replacement → track after check-in. Hold the same idempotency key during a network retry. On conflict show refreshed options and preserve form input. |
| Reception /h/:h/front-desk, /h/:h/sessions/:id/desk | Look up exact patient reference or create walk-in, select capacity, check in and issue token. Show duplicate check-in as the existing token. |
| Doctor /h/:h/today, /h/:h/sessions/:id/consult, /h/:h/schedule | Today's counts, appointments, current and upcoming tokens. Call → start → complete; pause between calls. Schedule in own assignment. |
| Clinical /h/:h/sessions/:id/priority | See eligible entries, select operational priority and reason code, confirm, then see revised order. |
| Hospital admin /h/:h/admin/{overview,directory,staff,schedules,audit} | Manage local department, doctor and staff assignment, inspect active sessions, daily totals and scoped audit. |
| Platform admin /platform/{hospitals,admins} | Create facilities and provision hospital administrators. Operational health stays on the internal interface. |
| Public display /display/:sessionId | Poll a separate allowlisted projection every five seconds. Show current token, next few tokens, pause/closed state, approximate delay and last refresh. |
| Advanced /account/recover, /h/:h/reports | Email recovery, accessible aggregate reports with scoped CSV. |

Use one server-state cache per logged-in identity; include hospital, session, filters and page in keys. Clear it on logout, membership change and identity switch. Limit directory staleness to 60 s, refetch on mutation; never reuse a cached capacity decision. Patient and staff snapshots use private no-store HTTP responses. Keep transient form input in component state. Label stale estimates when offline, recover on focus, preserve keyboard focus on live updates and announce a called token once through an accessible live region.

## Coordination across module boundaries

The queue service owns queue policy and commands. Scheduling owns the consultation_session repository and provides narrowly scoped session-lock and counter/revision operations within the caller's transaction. This avoids two writable ORM mappings and stale full-row saves of the same table. Directory retirement queries use scoped read projections for unresolved commitments and a parent lock; they do not call appointment or scheduling services in reverse. Use one architecture dependency check when these cross-module workflows land. Future extraction begins with asynchronous delivery or read-only reporting; splitting appointment from queue would lose their single-database atomicity.

Hospital admin session monitoring includes the explicit public-display control. The staff console returns a role-specific projection, with no patient-identifying fields for priority ordering.
