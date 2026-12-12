# MedQueue

Hospital appointment and patient queue management — Java full-stack portfolio project.

MedQueue connects patients, receptionists, doctors and hospital administrators in a single application. Patients book a published consultation slot, check in and observe their queue token, position and estimated wait. Doctors call, start and complete consultations; authorized staff handle scheduling and missed appointments.

## Features

- Patient home with hospital-name search, cross-hospital doctor search by name, specialty or department, and an About page. Public doctor profiles link participating hospitals, published consultation hours and available slots.
- Public hospital and doctor directory; patient registration and secure session authentication.
- Hospital-scoped role-based access, staff provisioning, audit records and account deactivation.
- Doctor schedules, slot capacity, transactional booking, cancellation and atomic rescheduling.
- Receptionist booking and check-in; patient check-in; unique session queue tokens.
- Doctor consultation lifecycle and missed-appointment resolution; patient status refresh every five seconds while tracking is open.
- PostgreSQL constraints, Flyway V1–V12, typed HTTP client, CSRF protection and identity-scoped private state.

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

## Patient verification and recovery

Follow the [MedQueue OTP setup and delivery checks](docs/otp-delivery.md) to configure trial accounts, an authenticated sender, backend environment variables and a test of both channels.

Registration collects name, email, phone in international format, home address, gender and date of birth. Patients choose SMS or email, enter their code and sign in separately. Patients who choose email can verify their recovery phone under **My account → Patient details**. A successful password reset invalidates earlier sessions. Existing patients can open **Patient details**, confirm their current password, add their contact details and verify their phone for recovery.

Platform administrators can enter a hospital location at creation or update it later. Hospital administrators can enter qualifications when assigning a doctor or update an existing assignment in consultation scheduling.

## Demonstration

1. Administrator creates a hospital and grants a hospital manager access.
2. Manager creates a department, assigns a doctor and publishes a session.
3. Patient registers, books a slot and opens My appointments.
4. Patient or receptionist checks in; the token is allocated transactionally.
5. Doctor calls next, starts and completes consultation. Patient tracking reflects the committed state.
6. Review appointment history and the audit-backed lifecycle.

## Verification

The latest local regression run passed 85 backend tests on PostgreSQL 18.7, 94 frontend tests, eight isolation and reporter checks, and 14 Chromium scenarios covering all six roles. The browser suite used the packaged JAR, built frontend, a loopback test gateway and synthetic OTP delivery. Separate checks passed for both Compose configurations and native Nginx 1.30.8 over HTTP and HTTPS. Container runtime verification and real email and SMS receipt remain pending. [Verification record](PROJECT_STATUS.md)

Native frontend: `cd frontend`, `npm ci`, `npm test`, `npm run build`. Backend: from `backend`, run `./mvnw -Dtest='*Test,*IT' verify` (Windows: `mvnw.cmd`). Integration tests need Docker and disposable PostgreSQL. Browser tests are write-capable: use only the isolated runner described in [browser verification](docs/checkpoint4d-verification.md), never a normal or deployed database.

## Deployment and limitations

See [TLS deployment and release checklist](docs/production-release.md). The separate production Compose file is a candidate configuration, not a deployed service. No public demo URL, measured production performance, independent security audit or regulatory compliance is claimed. No real patient data should be used. Single-instance sessions, five-second polling, manual receptionist identifiers and approximate waits are deliberate MVP limitations.

[Architecture decisions](docs/decisions.md) · [Security design](docs/security.md) · [Historical roadmap](PROJECT_ROADMAP.md) · [Historical status](PROJECT_STATUS.md) · [Portfolio walkthrough](docs/portfolio.md)

[Render Free and Neon Free deployment candidate](docs/render-free.md)
