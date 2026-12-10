# MedQueue

Hospital Appointment & Intelligent Patient Queue Management System · Phase 2 identity and tenant access

Two patients see the same available slot. Only one should leave with a confirmation. At the hospital, two staff members press “call next”. Only one patient should be called. MedQueue uses these two everyday problems to connect relational database design, Java transactions, browser security and real-time UI updates in one explainable portfolio project.

The accepted foundation serves a React system-status page through Nginx and checks database-backed readiness. Phase 2 checkpoint 1 adds a forward-only identity migration and an opt-in administrator bootstrap. Local verification has passed all ten automated tests, interactive administrator creation, audit integrity and idempotent retry. Checkpoint 1 was formally accepted on 10 December 2026. Checkpoint 2 implements the browser authentication and session API. All 24 automated tests, packaged authentication checks and static source review passed. The owner formally accepted checkpoint 2 on 10 December 2026 at implementation commit 40c0240. Checkpoint 3 implements hospital-scoped directory and roster reads, patient registration and profile edits, hospital/staff provisioning, grant revocation, durable session invalidation, platform account deactivation and transactional audit. All 73 automated tests, seven migrations and isolated packaged runtime checks passed on 10 December 2026. The owner formally accepted checkpoint 3 on 10 December 2026 at verified implementation commit `acc432e0eeb56fe0cc8af32151b7dd737b3c4cb4`, with the documented findings and limitations. Formal acceptance commit `f166ef5f0ab4900dc52137dac40878dc723ae60f` is verified. Checkpoint 4A adds a public router and typed client foundation; dependency resolution and local verification are pending. [4A guide](docs/frontend-foundation.md). React login UI, appointments and queues remain planned. [Checkpoint 3 verification record](docs/checkpoint3-verification.md). [Browser authentication verification](docs/browser-auth.md). [Checkpoint guide](docs/identity-bootstrap.md) · [Verification results](PROJECT_STATUS.md)

## Run locally

Use Docker Engine with Compose and access to the public dependency registries. In PowerShell from the project root:

```powershell
if (!(Test-Path -LiteralPath .env)) { Copy-Item .env.example .env }
```

Set three distinct random local passwords in .env. Keep this file private. On first startup PostgreSQL uses them to initialize the volume. Keep the same values on subsequent starts.

```powershell
docker compose up --build --wait
```

Open [MedQueue locally](http://localhost:8080). Choose **Check connection** to refresh the database-backed readiness result. Run `docker compose down` to stop the stack and retain the database volume.

## Foundation checks

The backend builds with `backend\mvnw.cmd verify` on Windows or `sh backend/mvnw verify` on Linux. The wrapper retrieves Apache Maven 3.9.16 on first use. For a standalone frontend build, run `npm ci` and `npm run build` in frontend/ using the committed lockfile. The verified production build uses the Linux Docker builder. CI builds both images, then checks HTML, readiness, a Problem Details response and the Flyway history row. [Initial OpenAPI contract](docs/openapi.json)

## Checkpoint 4D browser verification (candidate)

The accepted 4C-R1 implementation includes registration, login, profile, hospital administration and secure draft preservation. The separate `e2e/` package adds pinned Chromium browser regression tests and guarded isolation checks without changing application dependencies. Follow [the 4D verification guide](docs/checkpoint4d-verification.md) and the candidate's external guarded verifier; do not run these write-capable tests against a normal development or shared database. The full runtime verification is pending.

## Planned demonstration

1. A patient finds a doctor, books a dated slot and can cancel or reschedule.
2. A receptionist checks the patient in. A private page shows their token, position and estimated wait. The waiting-room screen shows tokens only.
3. A doctor calls and completes a consultation. Authorized clinical staff can adjust operational priority with an audited reason.
4. Two browser windows follow the same queue. Refreshing or reconnecting recovers its committed state.
5. An integration test will exercise 100 simultaneous attempts for one slot and inspect what PostgreSQL actually stored.

## Design guide

| Read | Use it to answer |
| --- | --- |
| [Requirements and scope](docs/requirements.md) | Which workflows make a complete MVP? What will count as success? |
| [Architecture](docs/architecture.md) | Which module owns each decision, and how do requests reach it? |
| [Stack](docs/stack.md) | Which versions fit together, and why is each tool needed? |
| [Database](docs/database.md) | Which constraints survive competing requests or a restart? |
| [Workflows](docs/workflows.md) | What happens inside a booking, check-in, priority change or reconnection? |
| [HTTP contract](docs/api.md) | What can each client send, receive, retry or recover from? |
| [Access and privacy](docs/security.md) | Who can see or change a resource? |
| [Verification and deployment](docs/verification-and-deployment.md) | How will we prove correctness and run a reproducible demo? |
| [Decisions and evolution](docs/decisions.md) | Which trade-offs are deliberate, and what evidence would justify more infrastructure? |

[Milestones](PROJECT_ROADMAP.md) · [Current status](PROJECT_STATUS.md) · [Contributor instructions](AGENTS.md)

Synthetic patient data throughout. The application is designed for outpatient operations. Clinical decisions stay with authorized people.

[Pre-implementation architecture review and Phase 1 conditions](docs/architecture-review.md)
