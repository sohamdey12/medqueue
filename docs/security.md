# Access and privacy

The trust boundary is the Spring application and its PostgreSQL credentials. Treat route parameters, role labels in the UI, socket destinations and patient-supplied identifiers as untrusted. Use synthetic accounts, names and emails at every milestone, including screenshots, backups and benchmarks.

## Principal and tenant scope

Self-registration creates a PATIENT. A SUPER_ADMIN bootstrap uses an explicit operator-only seed with a secret provided at runtime. Platform administrators create facilities and grant HOSPITAL_ADMIN. Hospital administrators grant local DOCTOR, CLINICAL_STAFF or RECEPTIONIST membership. Multiple local grants on one staff account are explicit and auditable. A doctor needs a matching active assignment for the session. No role inherits patient-care powers from administrative privileges.

| Operation | Patient | Doctor | Receptionist | Clinical staff | Hospital admin | Super admin |
| --- | --- | --- | --- | --- | --- | --- |
| Search public directory / view public tokens | Public | Public | Public | Public | Public | Public |
| Edit own display name, inbox | Own | Own | Own | Own | Own | Own |
| Book, read, cancel or reschedule | Own | Read assigned | Local desk | — | — | — |
| Exact patient lookup, walk-in, check-in | — | — | Local | — | — | — |
| Manage dated sessions / blocked slots | — | Assigned | — | — | Local | — |
| View queue | Own position | Assigned | Local | Local operational projection | Local aggregates | — |
| Call, recall, skip, restore, pause, resume, close, no-show or record departure | — | Assigned | Local | — | — | — |
| Start or complete consultation | — | Assigned | — | — | — | — |
| Change priority with reason | — | Assigned | — | Local | — | — |
| Manage departments, doctor assignments, subordinate grants | — | — | — | — | Local | — |
| View operational overview / tenant audit | — | Own daily list | — | — | Local | — |
| Create facilities, grant hospital admins, deactivate accounts, read platform audit | — | — | — | — | — | Platform |

Local means the principal has an active membership in the resource's own hospital. For example a receptionist in hospital A requesting /queues/{sessionInB} must fail even if they send A in a header. Scope queries use the stored session → assignment → hospital path; patient reads also constrain patient_id to the principal. Role checks precede resource-specific checks; use a scoped 404 when exposure would confirm an object's existence. Public directory and display queries always use distinct projections. Clinical staff see operational queue fields; patient names are unnecessary for ordering a token. Audit access is read-only and role-limited.

## Browser authentication

Operator bootstrap uses the separate `bootstrap-admin` non-web profile and the private terminal procedure in [the checkpoint guide](identity-bootstrap.md). A normal startup leaves an empty identity store empty. Under PostgreSQL READ COMMITTED, transaction advisory lock 73921001 serializes the check for any existing platform administrator with creation and the audit insert. Future platform deactivation commands must take that same lock. An inactive administrator still counts, so bootstrap cannot serve as password recovery or reactivation.

- One backend instance and same-origin SPA allow framework-managed server sessions. Rotate the session ID at login, invalidate on logout, enforce 30 min idle and 8 h absolute lifetime with server checks, clear cookie on expiry. In-memory session loss requires login again. Business records survive.
- In HTTPS environments use a host-only __Host- cookie with Secure, HttpOnly, SameSite=Lax and Path=/. Restrict any local HTTP cookie exception to loopback development with a different cookie name; production profile fails closed. Store no credential in localStorage, URLs or Redux.
- Use the Spring Security session CSRF token pattern. Fetch /auth/csrf before the first unsafe request, include the named header on all unsafe HTTP methods including login/logout, and obtain a fresh token after authentication changes. Use exact Origin policy, same-origin reverse proxy or Vite dev proxy; no credentialed wildcard CORS.
- Hash passwords with Spring Security PBKDF2-HMAC-SHA256, independent random salts, at least 600,000 iterations and a versioned encoder ID. Benchmark the work factor on the target host; equalize failed login paths. Use a reasonable upper bound before expensive hashing. Account enumeration and brute-force controls include generic login failures and bounded per-source and per-login attempt throttling (initially 5/min per login and 30/min per source with short cooldown; tune for shared networks). Expire limiter keys and bound memory. [Password storage guidance](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)
- Resolve current active account and membership for protected requests; changes revoke relevant active sessions, invalidate socket subscriptions and record audit. Connect socket ownership to HTTP session IDs. Close sockets on logout, revocation and idle/absolute expiry even if no new inbound frame arrives. WebSocket heartbeats must not indefinitely renew authentication.
- Check Origin at handshake, require CSRF on STOMP CONNECT. Authorize each SUBSCRIBE against active membership, session scope or the user's private destination. Deny all client SEND commands, wildcard destinations, other users' queues, raw broker destinations and arbitrary topics. Outbound delivery uses narrow data projections. [Spring WebSocket security](https://docs.spring.io/spring-security/reference/servlet/integrations/websocket.html)

### Checkpoint 2 accepted implementation

The four browser endpoints passed local automated and packaged runtime verification. The project owner formally accepted checkpoint 2 on 10 December 2026 at implementation commit 40c0240, with the documented limitations. A Spring Security filter chain denies all unimplemented routes, allows private management health, and persists only a credential-free account UUID in the authenticated security context. A separate session attribute records an immutable grant snapshot for change detection, not authorization; every authenticated API request re-reads the active account and grants in one SQL statement. Changed grants, disabled accounts, expiry and logout invalidate the presented session. Eager revocation of all sessions and socket closure remain future work; no sockets or grant mutation endpoints exist here.

The local Compose profile is explicitly `local-browser` with only the web port bound to loopback; its backend is not published. Native local runs bind loopback. Exact configured local origins use the separate MEDQUEUE_LOCAL_SESSION cookie. Outside that profile the application requires an explicit HTTPS origin and a host-only __Host-MEDQUEUE_SESSION cookie with Secure, HttpOnly, SameSite=Lax, Path=/ and cookie-only tracking. API requests must actually be HTTPS; no forwarded header is trusted. The future public HTTPS reverse proxy needs a separately reviewed transport trust configuration. The local profile is not a production deployment. Avoid simultaneous sessions on the same hostname across different local ports because cookies are not scoped to ports.

The login limiter uses bounded process-local 60-second windows: five attempts per normalized login and thirty per trusted socket peer, including successful attempts. Keys expire and new keys fail closed at capacity. With the local reverse proxy all requests share a conservative backend peer bucket; per-end-client proxy identity and distributed throttling are deliberately not claimed. Generic failed credential checks use the existing PBKDF2 encoder and a dummy hash for unknown or passwordless identities; malformed input is rejected before expensive hashing. Login/logout do not append new domain audit events in this checkpoint. No password, CSRF token or cookie should be logged; local Nginx disables API access logging. Full logging, load and dependency security review remain open.

The session CSRF token is masked and accepted only through the configured header. Login rotates the servlet session ID, clears the previous CSRF token and explicitly saves Spring Security's context; logout invalidates the session. Logical idle expiry is checked separately from servlet access time; only an explicitly user-triggered successful GET /me with X-MedQueue-Activity: user extends it in this checkpoint. The React client and future commands must preserve this distinction. TLS cookie issuance, failure paths and lifetimes are covered by passing local automated tests. Public HTTPS deployment remains unverified. See [verification procedure](browser-auth.md).

## Threat model and evidence

| Boundary or failure | Control | Acceptance evidence |
| --- | --- | --- |
| Forged patient or hospital IDs | Server-derived identity, scoped lookup, composite foreign keys, active membership | Two hospitals, two patients, guessed UUIDs, mixed-role and revoked users denied across read/write/subscribe |
| Self-provisioned privileged role or mass assignment | Per-command DTO and allowlisted body, server-set patient kind, explicit grant endpoint | Try role/status/hospital overrides at registration and booking; verify no data changes |
| Session theft, cross-site requests or socket snooping | TLS, cookie flags, CSRF, short sessions, Origin allowlist, logout disconnect, strict content security policy | Missing token/foreign origin rejected; old cookie after logout or deactivation unusable |
| Untrusted search input, stored text, CSV cells | Parameter binding, sort allowlist, text rendering/escaping, bounded filters; sanitize spreadsheet formula prefixes before advanced CSV export | Invalid filters rejected; special characters render as text; test export when introduced |
| Excessive read or auth traffic | Pagination, max body sizes, throttle login/registration and public display, pool and executor limits | 429 under bursts, bounded payload, service recovers |
| Patient disclosure via logs, cache or display | Separate public DTO, private no-store responses, narrow inbox events, deny logging bodies/cookies/tokens, low-cardinality metrics | Assert field allowlists on REST/STOMP; inspect logs and error responses for synthetic secrets |
| Silent priority manipulation | Only authorized clinical role, required coded reason, transactional append-only audit with timestamp, actor and old/new values | Unauthorized operation fails; success creates one immutable event |
| Secret/dependency exposure | Separate migration/runtime DB roles, restricted internal health, environment-managed credentials, secret/dependency checks in CI | Public routes cannot expose diagnostics; inspect image layers and bundles for secrets |

Set HSTS in the HTTPS profile, CSP restricted to the application origin, frame-ancestors 'none', nosniff and a restrictive referrer policy. Restrict trusted proxy headers to the reverse proxy. Security rules apply equally to asynchronous work and future exports. The synthetic demo retention cycle and audit privileges are defined in the [data dictionary](database.md). Protect backups, expire them with the demo dataset, and never restore into a public environment. This design makes no clinical or regulatory certification claim.

## Reviewed operational boundaries

Hospital administrators can enable or disable token-only display for a local session. Publication defaults off. Priority commands require the actual clinical grant at the resource and record the effective clinical role even when an actor also holds a desk role. Refuse a priority write if its audit insert fails. Display payloads, logs, notifications and test artefacts use synthetic data exclusively. Platform-wide account deactivation is distinct from revoking a local membership. Serialize last-admin checks on the hospital row and platform bootstrap-admin changes on a common transaction lock to prevent concurrent revocations from removing every administrator.

For session lifetime, background polling, automatic reconnects and heartbeats do not count as user activity. Track logical last user activity separately from servlet last-access time; check it and absolute expiry for HTTP and open sockets. Refresh session-scoped CSRF after authentication changes. On authorization change invalidate existing authenticated sessions and close sockets; asynchronous fan-out resolves currently eligible recipients. Test a revocation racing with delivery. [Spring Security WebSocket](https://docs.spring.io/spring-security/reference/servlet/integrations/websocket.html)
