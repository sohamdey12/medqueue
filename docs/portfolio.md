# Portfolio walkthrough

**Problem:** appointment availability and live queue status can diverge under competing staff and patient actions.

**Design:** the modular Spring Boot backend owns authorization and transactions; PostgreSQL owns persistent constraints; the React client uses identity-scoped queries and explicit confirmation for writes. Nginx exposes a same-origin interface. Polling retrieves committed queue state without a separate event broker.

Suggested resume bullets (edit to reflect your own contribution):
- Built a Java/Spring Boot and React hospital appointment and queue application with tenant-scoped access and transactional booking/rescheduling.
- Implemented database-backed queue tokens, consultation lifecycle transitions and live patient tracking using authenticated polling.
- Verified the MVP using backend integration, frontend unit, isolation and browser tests against disposable PostgreSQL; maintained forward-only Flyway migrations.

Interview topics: transactional contention, unique and exclusion constraints, lock ordering, rollback, idempotency, session invalidation, CSRF, role scoping, stale query isolation, polling trade-offs, migration safety and backup/restore. Explain the limits honestly: no production traffic or clinical certification, no measured WebSocket throughput and no public demo until deployed.

Capture synthetic screenshots of the home page, doctor directory, booking confirmation, patient queue and doctor controls after release review. Do not capture passwords, tokens, real names or private account identifiers. Add only actual screenshots and a verified public URL to the README; do not fabricate them.
