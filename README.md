# MedQueue

Hospital appointment and patient queue management — Java full-stack portfolio project.

MedQueue connects patients, receptionists, doctors and hospital administrators in a single application. Patients book a published consultation slot, check in and observe their queue token, position and estimated wait. Doctors call, start and complete consultations; authorized staff handle scheduling and missed appointments.

## Features

- Public hospital and doctor directory; patient registration and secure session authentication.
- Hospital-scoped role-based access, staff provisioning, audit records and account deactivation.
- Doctor schedules, slot capacity, transactional booking, cancellation and atomic rescheduling.
- Receptionist booking and check-in; patient check-in; unique session queue tokens.
- Doctor consultation lifecycle and missed-appointment resolution; patient status refresh every five seconds while tracking is open.
- PostgreSQL constraints, Flyway V1–V11, typed HTTP client, CSRF protection and identity-scoped private state.

## Architecture

```mermaid
flowchart LR
    P[Patient / staff browser] --> N[Nginx same-origin gateway]
    N --> R[React static application]
    N --> B[Spring Boot modular monolith]
    B --> I[Identity and authorization]
    B --> S[Scheduling]
    B --> A[Booking]
    B --> Q[Clinical queue]
    I --> D[(PostgreSQL)]
    S --> D
    A --> D
    Q --> D
```

Java 21, Spring Boot 4.1.3, PostgreSQL 18.7, React 19, TypeScript, Vite, TanStack Query, Docker Compose, Maven, Flyway, Vitest and Playwright. A modular monolith keeps transactions local; polling avoids introducing a broker or WebSocket infrastructure before evidence justifies it. Waiting time is an operational estimate, not clinical guidance.

## Run locally

Requirements: Docker Desktop / Engine with Compose; Java 21 and Node 24 for native builds and tests. From the repository root, copy `.env.example` to `.env` **only if it does not already exist**. Fill in three distinct random passwords. Retain those values for the lifetime of the initialized database volume.

```sh
docker compose up --build --wait
```

Open http://127.0.0.1:8080. Bootstrap an administrator using the interactive process in [identity bootstrap](docs/identity-bootstrap.md). Use synthetic accounts only. Do not remove database volumes or reset an existing installation.

## Demonstration

1. Administrator creates a hospital and grants a hospital manager access.
2. Manager creates a department, assigns a doctor and publishes a session.
3. Patient registers, books a slot and opens My appointments.
4. Patient or receptionist checks in; the token is allocated transactionally.
5. Doctor calls next, starts and completes consultation. Patient tracking reflects the committed state.
6. Review appointment history and the audit-backed lifecycle.

## Verification

The final MVP candidate had 83 backend tests, 91 frontend tests, five isolation guards and 14 browser cases pass across the owner-reported verification runs. The browser rerun exited 0. The production-readiness increment adds a frontend navigation test, three reporter tests and narrow-screen browser assertions, and corrects stale CI/reporter counts; its own runtime verification is pending. Do not interpret these counts as a clinical safety certification or a production load benchmark.

Native frontend: `cd frontend`, `npm ci`, `npm test`, `npm run build`. Backend: from `backend`, run `./mvnw -Dtest='*Test,*IT' verify` (Windows: `mvnw.cmd`). Integration tests need Docker and disposable PostgreSQL. Browser tests are write-capable: use only the isolated runner described in [browser verification](docs/checkpoint4d-verification.md), never a normal or deployed database.

## Deployment and limitations

See [TLS deployment and release checklist](docs/production-release.md). The separate production Compose file is a candidate configuration, not a deployed service. No public demo URL, measured production performance, independent security audit or regulatory compliance is claimed. No real patient data should be used. Single-instance sessions, five-second polling, manual receptionist identifiers and approximate waits are deliberate MVP limitations.

[Architecture decisions](docs/decisions.md) · [Security design](docs/security.md) · [Historical roadmap](PROJECT_ROADMAP.md) · [Historical status](PROJECT_STATUS.md) · [Portfolio walkthrough](docs/portfolio.md)
