# Phase 2 checkpoint 4B | Browser identity workflows

Baseline 4b83ac6661406373085782416c9d3445971e2341, tree 4b8f30d76099d9f8dd008868fb282ed93e4e199d. The delivered routes are /register, /login and /profile. The public homepage and readiness route remain accessible. The 4A client, backend and deployment contracts remain compatible.

| Acceptance criterion | Verification |
| --- | --- |
| Public registration creates a patient; signing in is separate | Form posts only email, displayName and exact password. Receipt and sign-in link are shown after reconciliation. Authenticated visitors are directed to their own profile. |
| Existing sessions survive navigation and refresh; expired sessions lose private UI | Entering an identity route checks GET /me. Anonymous visits to /profile go to /login. Failure to establish identity shows a retry screen. |
| Credential and profile requests respect the existing security contract | Same-origin client, current in-memory CSRF on writes, no auth storage, unsafe automatic retries disabled. Password field clears on submission. PATCH /me sends only displayName. |
| Identity changes cannot revive previous private data | Per-tab write lock, generation checks, private cache replacement and remount, followed by an authoritative /me read. Other tabs receive a content-free invalidation when login/logout finishes. Focus rechecks current identity. No background activity renewal. |
| Uncertain writes can be reconciled | Report a safe outcome message; read /me again without replaying the original command. An anonymous read cannot prove a registration succeeded after a lost receipt. Try signing in separately. |
| Accessible operation and useful failure states | Labeled native forms, visible focus, submit buttons, pending state, retry action, generic rate-limit and CSRF notices. Only the explicit Confirm session activity button sends X-MedQueue-Activity: user. |
| Regression and scope gates | Preserve all 18 existing frontend tests, 73 backend tests, both dependency manifests, migration and API files. Local verifier requires all 30 frontend tests and 73 backend tests, typecheck, build and npm audit. |

The frontend uses backend-confirmed identity for presentation. The server enforces authorization and session lifetime. Serialization is per tab. A request already delivered to the server can complete while another tab changes identity. BroadcastChannel carries no identity or credentials. Focus and route entry also check the cookie-backed identity. There is no distributed write lock or cross-tab atomicity claim.

Workspace evidence: exact direct packages matched the accepted lock, strict TypeScript passed, 30 Vitest tests passed (12 added), and Vite generated 78 modules. These checks used the existing locked dependency installation and compatible local native bindings. The 28 backend unit tests passed and Maven packaged the executable JAR. The workspace lacks Docker Desktop pipe access. Fresh Linux npm ci, current advisories and all PostgreSQL-backed regressions require the bundled local verifier. UI tests use simulated HTTP responses. No live browser-to-backend identity journey, hosted CI or production security assessment is claimed for this candidate.

For a later synthetic browser walkthrough on an explicitly selected test environment, register, sign in separately, refresh /profile, edit the display name, sign out, and revisit /profile. Verify a second tab drops private content after logout. The automated verifier runs entirely against temporary source copies and disposable Testcontainers prior to applying the patch. Existing volumes stay in place. Stop for owner review before formal acceptance. Staff and administration screens belong to later checkpoints.
