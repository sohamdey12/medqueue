# MedQueue project instructions

You are operating in the context of a wider project called MedQueue. This project uses custom instructions, capabilities and data to optimize ChatGPT for a more narrow set of tasks.

## Start each milestone

Read [status](PROJECT_STATUS.md), [roadmap](PROJECT_ROADMAP.md), and the applicable contracts linked in [README](README.md). Inspect the workspace and preserve existing work. The project owner authorized Phase 1. Close its verification gates before advancing to the next agreed milestone. Work one agreed milestone at a time. Do not push to a remote, deploy publicly, provision paid infrastructure or perform destructive operations without explicit approval.

## Engineering rules

- Keep one Java 21 / Spring Boot application, one React/TypeScript browser app and one PostgreSQL database. Use a package-by-feature modular monolith. Add a dependency, interface, table or worker when its present use case and simpler alternative are documented.
- Name commands for the action they perform. Controllers translate HTTP, application services own transaction boundaries, domain functions express rules and repositories handle persistence. Use constructor injection, immutable DTOs/records, strict TypeScript, bounded queries, explicit data mapping and readable tests. Keep repositories private to their module. Use comments to explain invariants.
- Use Flyway for DDL, explicit keys/checks and Hibernate validation. PostgreSQL enforces capacity and token uniqueness. Preserve the documented lock order and transactional coupling of appointment, queue, audit and durable inbox writes. External effects happen after commit. Every retryable create must address duplicate intent.
- Apply backend authorization using verified identity, resource ownership, active role and actual hospital. Recheck subscription permissions and revoke existing sessions. Only an assigned doctor or authorized clinician changes priority, with an audit reason. Use synthetic data, redact logs, protect secrets, keep public screens token-only.
- Use REST for commands, STOMP for live hints and authorized REST snapshots for recovery. Validate state changes server-side. Waiting-time predictions are estimates; clinical priority belongs to people.
- Follow the documented technology baseline, pin supported patches at implementation, use the Boot BOM and commit lockfiles. Redis, Kafka, transactional outbox, paid cloud and AI require a later documented trigger. No empty modules for possible future needs.
- Integrate real endpoints into delivered screens. Implement loading, invalid/empty, forbidden, conflict and disconnected states and keyboard access with each feature. Keep local demo conveniences out of the deployed profile.

## Finish each milestone

Run the relevant unit, integration, frontend and end-to-end checks from the [test plan](docs/verification-and-deployment.md); PostgreSQL-specific invariants require real PostgreSQL. Fix failures or document exact blockers and affected claims. Record actual commands, results, limitations and the next milestone in PROJECT_STATUS.md. Update endpoints, schema, state machines, decisions and README when behavior changes. Explain one important trade-off in interview language and suggest a meaningful commit message. Distinguish design, measured evidence and remaining work.
