# Requirements and release boundary

**Source of scope:** the submitted 23-section MedQueue brief and the owner's Phase 0 instructions. This document resolves its proposed production stack into a first working release and two later tiers. Requirement IDs below identify acceptance work in the [roadmap](../PROJECT_ROADMAP.md).

## Problem and actors

A booking is a promise of capacity. A queue is the order in which people who have actually arrived can be served. Treating a booked slot as a queue position produces misleading waiting times and makes late arrivals difficult to manage. MedQueue keeps these concepts separate and links them at check-in.

A patient uses one account across hospitals. Doctors see their assigned sessions. Receptionists handle the front desk. Clinical staff may change priority. A hospital administrator manages their facility. A platform administrator provisions facilities and hospital administrators. Privileged roles have no implied clinical authority.

## Scope by workflow

| ID | MVP acceptance behavior | Advanced, after the complete MVP | Future scope |
| --- | --- | --- | --- |
| R1 Identity | Patient self-registration, login/logout, own profile; staff and hospital-admin provisioning, membership deactivation, scoped permissions. Separate synthetic accounts for the demo. | Email verification, expiring single-use password recovery, rate-limited local email via Mailpit. | Institutional OIDC, mobile clients. |
| R2 Discovery | Active hospitals, departments, doctor profiles, specialty and date filters, paginated available slots. | Directory caching after a measured bottleneck. | Federated hospital directory. |
| R3 Scheduling | Admin or assigned doctor opens dated morning/afternoon sessions. Fixed-length slots, split sessions for breaks, block individual unused slots, reject overlapping sessions and changes affecting bookings. | Weekly templates, holiday/leave exceptions, idempotent horizon-generation job and affected-bookings worklist. | Complex multi-site staffing. |
| R4 Booking | Patient or receptionist books a single slot, obtains a confirmation, views history, cancels or atomically reschedules. Idempotent writes and one occupant per slot. | Reminders, configurable cutoffs. | Payments, temporary holds and waitlists only on a separate requirement. |
| R5 Arrival | Receptionist looks up by exact patient reference, checks in once or registers a synthetic walk-in and uses available same-day capacity. | Dedicated walk-in quotas if required. | Anonymous drop-in patients with no account. |
| R6 Queue | Persistent tokens per doctor session; call, recall, skip, restore, start, complete, no-show, pause, resume, close. One current token. Audited staff priority and stable ordering. | Per-hospital fairness settings, trend reports. | Workflow changes across departments. |
| R7 Live views | Authenticated patient and staff snapshots, live invalidations, REST recovery; anonymous token-only display with short polling. Range estimate with timestamp and paused/stale states. | Shared fan-out if several application instances are necessary. | Evaluated predictive ETA with a rules fallback. |
| R8 Communication | Durable in-app confirmations, cancellations, reschedules and turn calls in the same transaction as the action. Read/unread inbox, transient update after commit. | Preferences, email, reminders, delay alerts, retries and delivery tracking. | SMS and push subject to consent and cost. |
| R9 Operations | Doctor's daily list and counts; hospital overview of today's workload and active sessions; restricted append-only audit trail. | Date/department/doctor filters, wait and no-show trends, peak times, scoped aggregate CSV. | Demand forecasts and human-reviewed capacity planning. |
| R10 Delivery | Reproducible three-container demo, migrations, synthetic seed, basic health, automated checks and one browser journey. | Load-test report, richer CI, structured metrics dashboards when needed. | Public/cloud deployment by separate approval. |

**MVP finish line:** a fresh local database can support the five-step README demonstration with two hospitals in isolation tests and a single hospital in the showcase. MVP can ship before any optional infrastructure.

## Non-functional acceptance targets

| Area | Planned check |
| --- | --- |
| Correctness | Of 100 distinct valid requests for one free slot, one commits; retries preserve the logical result. Queue state and token survive app restart. |
| Latency | Warm read API p95 <300 ms; successful, uncontended bookings p95 <700 ms; committed queue change to subscribed screen p95 ≤1 s on the documented local workload. Measure conflicts separately. |
| Privacy | All sensitive HTTP reads, writes and STOMP subscriptions pass ownership/tenant tests. Public responses contain only the allowlisted display fields. |
| Usability | Keyboard-only discovery → confirmation; accessible labels, focus on form errors, visible live/offline status, no color-only priority cues; usable at 360 px width. |
| Reliability | Rollback leaves no extra booking, token, audit success or inbox item. Stale/disconnected clients recover through snapshots. Restore a dump into a fresh database and compare invariants. |
| Maintainability | One owner per table and transition, migration-based schema, reproducible builds, finite pagination, tested public module APIs. |
| Operability | Health distinguishes a stopped app from a lost DB. Correlation IDs trace errors without logging patient identities or credentials. |

## Initial operating assumptions

One time zone per hospital (demo Asia/Kolkata), one primary department per doctor assignment, one provider and one consultation at a time per session. A doctor account may have assignments in multiple hospitals; its session times cannot overlap anywhere. Each slot has capacity one. Booking window is 30 days. Patients can change a confirmed appointment until its start. Staff can explicitly resolve a confirmed appointment before check-in; past slots never reappear as bookable. A walk-in uses an available upcoming slot within today's check-in window. Staff use synthetic identities and prearranged demo credentials. The app stores no medical records, symptoms, diagnoses, prescriptions or payment details.

All durations, thresholds and capacity figures are proposed demo policies. Multi-hospital setup is exercised in tests even when only one hospital is shown in the demo. [Operating envelope and measurement plan](verification-and-deployment.md)
