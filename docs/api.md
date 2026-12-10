# REST contract for the planned MVP

Accepted checkpoint 2 implements four HTTP operations: GET /auth/csrf, POST /auth/login, POST /auth/logout and GET /me. They passed local Maven and packaged runtime verification and were formally accepted on 10 December 2026. All other operations below remain planned. The terminal-only administrator bootstrap is unchanged.

Base path /api/v1. All identifiers except slot numbers and queue tokens are UUIDs. A queue ID is its consultation session ID; an entry ID is its appointment ID. Times use ISO 8601 with offsets; directory date inputs use the hospital-local YYYY-MM-DD. The API returns the zone with session times. HTTP commands are authoritative. Role names/scope follow the [permission matrix](security.md).

## Shared contract

- JSON success bodies are named below. Create → 201 and Location, read/mutation → 200, empty mutation → 204. Lists use {items,page,size,total}, zero-based page, size default 20, maximum 100. Sort only by documented stable fields plus id; lists default to time then id, directories by name then id.
- Unsafe requests including login/logout and registration require the session CSRF header; /auth/csrf can establish an anonymous session. Refresh CSRF after login/logout. No refresh-token endpoint in the browser-session design.
- K means an Idempotency-Key UUID header is required. Retain across transport retries, with a 24 h client replay window. Q means integer expectedRevision ≥0 required in the body. Replayed keys are checked against actor, target, method and input. Other commands either set an explicit value, return the same checked-in token, or reject stale/invalid transitions. Clients refetch on ambiguous outcomes.
- Common failures on every applicable route: 400 VALIDATION_FAILED (malformed ID, extra writable fields, range/enum/length errors), 401 AUTH_REQUIRED or BAD_CREDENTIALS, 403 FORBIDDEN or CSRF_INVALID, 404 NOT_FOUND for absent/out-of-scope objects, 409 for conflicts below, 429 RATE_LIMITED with Retry-After, 503 TEMPORARILY_UNAVAILABLE with retry guidance. Hide details of foreign-tenant objects. Reject unsupported media with 415.
- Errors use application/problem+json with type, title, status, detail, instance, code, correlationId and optional fieldErrors. Example: {"type":"urn:medqueue:slot-taken","title":"Slot already booked","status":409,"detail":"Choose another available time.","instance":"/api/v1/appointments","code":"SLOT_TAKEN","correlationId":"c2b64b5d-20e3-44bd-8ef3-6866bf87a46b"}. Private error text and logs exclude internals.
- In tables {h,s,a,e,d,u,n} are hospital, session, appointment, queue entry, doctor, user and notification identifiers. Server derives scope by joining persisted parent resources. Fields listed are the accepted body unless a query is explicitly named. Status and role inputs outside their dedicated command are rejected.

## Identity, directory and provisioning

| Method and path | Permission and input | Success DTO and special validation/errors |
| --- | --- | --- |
| GET /auth/csrf | Public same-origin | 200 {headerName,token}, no-store |
| POST /auth/register | Public; email, displayName, password | 201 Profile; patient only, valid email, 12–128 characters for password; 409 ACCOUNT_UNAVAILABLE |
| POST /auth/login | Public; email,password | 200 Self and rotated session cookie; generic 401 on inactive, unknown or invalid credential |
| POST /auth/logout | Signed in; empty | 204; invalidate session, expire cookie, disconnect socket |
| GET /me · PATCH /me | Signed in; PATCH displayName 1–80 | 200 Self {id,displayName,email,kind,memberships}; PATCH only own editable field |
| GET /hospitals | Public; page,size | Page of {id,name,zoneId}; active only |
| GET /hospitals/{h}/departments | Public; page,size | Page of {id,name}; active only |
| GET /hospitals/{h}/doctors | Public; departmentId,specialty,date?,page,size | Page of Doctor {doctorId,hospitalId,departmentId,displayName,specialty,defaultMinutes}; date filters eligible availability |
| GET /hospitals/{h}/doctors/{d} | Public; scoped path | 200 Doctor; inactive assignments hidden |
| GET /hospitals/{h}/doctors/{d}/slots | Public; from,to dates (≤30 days),page,size | Page of {sessionId,slotNo,startsAt,endsAt,zoneId}; available only, no guarantee of booking |
| POST /platform/hospitals · PATCH /platform/hospitals/{h} | SUPER_ADMIN; create name,zoneId; patch name or active | 201/200 Hospital; valid IANA zone, 409 NAME_IN_USE or UNRESOLVED_VISITS. Zone fixed after creation. |
| POST /platform/hospitals/{h}/admins | SUPER_ADMIN; staffUserId or new staff account fields | 201 Grant; HOSPITAL_ADMIN only; existing same grant 409 GRANT_EXISTS |
| DELETE /platform/hospitals/{h}/admins/{u} | SUPER_ADMIN | 204; revoke membership and sessions; prevent loss of last admin through ordinary workflow |
| GET /hospitals/{h}/staff | HOSPITAL_ADMIN; page,size,role? | Page of {userId,displayName,role,active}; scoped staff |
| POST /hospitals/{h}/staff | HOSPITAL_ADMIN; role plus staffUserId or new staff account fields | 201 Grant; only DOCTOR/CLINICAL_STAFF/RECEPTIONIST; 409 GRANT_EXISTS |
| DELETE /hospitals/{h}/staff/{u}/roles/{role} | HOSPITAL_ADMIN; permitted subordinate role | 204 revoke or 409 UNRESOLVED_VISITS for a doctor with open commitments |
| POST /hospitals/{h}/departments · PATCH /hospitals/{h}/departments/{departmentId} | HOSPITAL_ADMIN; create name, patch name/active | 201/200 Department; 409 NAME_IN_USE or UNRESOLVED_VISITS |
| PUT /hospitals/{h}/doctors/{d} | HOSPITAL_ADMIN; departmentId,specialty,defaultMinutes | 201 create/200 replace Doctor; active local DOCTOR grant, 5–120 minutes; immutable assignment for published sessions, reject department move with dependent sessions |
| GET /hospitals/{h}/patients/{u} | RECEPTIONIST; exact reference supplied by patient | 200 {patientId,displayName}; existing local booking relationship required. First-time bookings take the supplied reference without exposing a global lookup list. |

**Checkpoint 2 browser contract.** Login accepts exactly two JSON string fields, email (maximum 254 Java UTF-16 units before normalization) and password (nonempty, maximum 128 Java UTF-16 units, not trimmed). Unknown, inactive and wrong-credential accounts receive the same BAD_CREDENTIALS response for structurally valid input. Login bodies are limited to 4096 bytes at the backend; the local reverse proxy also limits API bodies. Unsafe requests require the exact configured Origin and the session CSRF header (never a form or URL token). No identity operation takes query parameters. Logout requires an empty body. Fetch a fresh CSRF token after login/logout or expiry. Self.memberships is a list of {hospitalId,role} for the authenticated account's active memberships in active hospitals; it is not authorization for any resource. A changed active-grant set or inactive account invalidates the session on the next API request. A successful, explicitly user-triggered GET /me may send X-MedQueue-Activity: user to renew logical idle time; background reads must omit it. The absolute lifetime is not extended. Cookie names differ between loopback development and HTTPS; do not copy cookies or tokens to logs. See [browser authentication verification](browser-auth.md). Registration, profile editing and resource authorization are not implemented in this checkpoint.

New staff fields are email, displayName and initialPassword (same limits as registration). Use only synthetic provisioned credentials, never echo a password. Reusing an existing account requires its exact staffUserId. HOSPITAL_ADMIN revokes local grants; platform SUPER_ADMIN can deactivate a synthetic account via PATCH /platform/accounts/{u} with {active:false} → 200 {id,active}, reject unresolved commitments or self-lockout (409 UNRESOLVED_VISITS / LAST_ADMIN). Profile in registration response contains id and displayName.

## Sessions, appointments and queue

| Method and path | Permission and input | Success DTO and special validation/errors |
| --- | --- | --- |
| GET /hospitals/{h}/sessions | Authorized staff; date,doctorId?,page,size | Page of Session; doctor restricted to own, others within hospital |
| POST /hospitals/{h}/sessions | Assigned DOCTOR or HOSPITAL_ADMIN; doctorId,startsAt,endsAt,slotMinutes | 201 Session {id,doctorId,startsAt,endsAt,slotMinutes,queueState,zoneId}; same local day, future window, divisible duration; 409 SESSION_OVERLAP |
| PUT /sessions/{s}/slots/{slotNo}/block | Assigned DOCTOR or HOSPITAL_ADMIN; blocked boolean | 200 {sessionId,slotNo,blocked}; reject consuming appointment or closed session with 409 SLOT_IN_USE / INVALID_STATE |
| GET /sessions/{s}/appointments | Assigned DOCTOR or RECEPTIONIST; status?,page,size | Page of scoped AppointmentSummary ordered by slot; minimum identity for desk or consultation |
| POST /appointments | PATIENT (self) or RECEPTIONIST; K; sessionId,slotNo, patientId required only for staff | 201 Appointment; active assignment, valid window; 409 SLOT_TAKEN, SLOT_BLOCKED, BOOKING_WINDOW or KEY_REUSED |
| GET /appointments/me | PATIENT; view=upcoming/history, page,size | Page of own Appointment; includes linked reschedule references, local display times |
| GET /appointments/{a} | Owning PATIENT, local RECEPTIONIST or assigned DOCTOR | 200 Appointment, 404 for hidden resource |
| POST /appointments/{a}/cancel | Owner or local RECEPTIONIST; empty | 200 Appointment; confirmed guard and cutoff; 409 CUTOFF_PASSED or INVALID_STATE |
| POST /appointments/{a}/reschedule | Same as cancel; K; sessionId,slotNo | 201 replacement Appointment with previousId; 409 as booking plus INVALID_TARGET, INVALID_STATE or CUTOFF_PASSED |
| POST /appointments/{a}/check-in | RECEPTIONIST; empty | 200 Entry (existing token on duplicate); 409 CHECKIN_WINDOW or INVALID_STATE |
| POST /appointments/{a}/no-show | RECEPTIONIST or assigned DOCTOR; empty | 200 Appointment; CONFIRMED after grace period; 409 TOO_EARLY or INVALID_STATE |
| POST /sessions/{s}/walk-ins | RECEPTIONIST; K; slotNo and exactly one of patientId or newPatientDisplayName | 201 {patientId,appointmentId,token,sessionId}; same-day window, capacity, all changes atomic; 409 as booking/check-in |
| GET /queues/{s} | Assigned DOCTOR, local RECEPTIONIST/CLINICAL_STAFF | 200 StaffSnapshot, active entries paged when needed; include session revision on every page |
| GET /queues/{s}/my-position | PATIENT; appointmentId | 200 OwnSnapshot, owner and session must match. Terminal/skipped entries have null ETA |
| GET /public/displays/{s} | Public for active demo display; no patient selectors | 200 DisplaySnapshot; token-only allowlist, bounded next three; unknown/inactive scope 404 |
| POST /queues/{s}/call-next | Assigned DOCTOR or RECEPTIONIST; Q | 200 {entry,revision}; 409 CURRENT_TOKEN_EXISTS, NO_ELIGIBLE_ENTRY, INVALID_STATE or STALE_QUEUE |
| POST /queues/{s}/pause · /resume · /close | Assigned DOCTOR or RECEPTIONIST; Q | 200 {state,revision}; 409 INVALID_STATE, UNRESOLVED_VISITS, TOO_EARLY or STALE_QUEUE |
| POST /queue-entries/{e}/recall · /skip · /restore · /cancel · /no-show | Assigned DOCTOR or RECEPTIONIST; Q | 200 {entry,revision}; enforce source state, departure/no-show rules; 409 INVALID_STATE, TOO_EARLY or STALE_QUEUE |
| POST /queue-entries/{e}/start · /complete | Assigned DOCTOR; Q | 200 {entry,revision}; 409 INVALID_STATE or STALE_QUEUE |
| POST /queue-entries/{e}/priority | Assigned DOCTOR or local CLINICAL_STAFF; Q, priority,reasonCode | 200 {entry,revision}; reason CLINICIAN_REQUEST, REVIEWED or CORRECTION; 409 INVALID_STATE or STALE_QUEUE |

Appointment DTO: id, sessionId, slotNo, hospitalId, doctorId, startsAt, zoneId, status, previousId?, createdAt. Patient identity is included only in authorized staff-specific summaries. Entry: appointmentId, sessionId, token, state, priority, checkedInAt. StaffSnapshot: sessionId, revision, asOf, queueState, current and ordered entries. OwnSnapshot: revision, asOf, queueState, ownToken, currentToken?, ownState, position?, waitMin?, waitMax?. DisplaySnapshot: queueState, currentToken?, nextTokens, delayBand?, asOf; no appointment/session member identifiers in the payload.

## Inbox and administration reads

| Method and path | Permission and query/body | Success |
| --- | --- | --- |
| GET /notifications | Owner; unread?,page,size | Page of {id,kind,appointmentId,createdAt,readAt?} |
| PATCH /notifications/{n}/read | Owner; empty | 200 inbox item; repeat preserves first readAt |
| GET /hospitals/{h}/overview | HOSPITAL_ADMIN; local date | 200 {date,countsByStatus,activeSessions,doctorCount}; counts defined over appointments scheduled on date |
| GET /hospitals/{h}/audit | HOSPITAL_ADMIN; from,to ≤31 days,action?,page,size | Page of AuditSummary scoped to h |
| GET /platform/audit | SUPER_ADMIN; same bounded filters | Page of platform-scope AuditSummary only; actor, action, resource, timestamp and correlation ID |

**Example lifecycle.** POST /appointments with {"sessionId":"…","slotNo":3} and a new key gives 201 with a reference. If the response is lost, repeat that same request and key. A competing patient receives 409 SLOT_TAKEN. Later the desk posts check-in with that reference. Calling next with {"expectedRevision":4} succeeds only if revision 4 still represents the queue and an eligible token is available.

**Advanced contract boundary.** Add forgot/reset/verify endpoints with generic recovery responses and expiring single-use tokens, recurring availability/exception resources, and bounded aggregate report/CSV endpoints only at their roadmap milestones. Add example requests, generated API collection and authorization tests alongside each implemented OpenAPI operation.

## Public display control and privacy

PUT /queues/{s}/display takes {enabled:boolean,expectedRevision:integer}. Only the local HOSPITAL_ADMIN can publish or withdraw that session. Under the session lock update display_enabled, increment revision on change and audit. Return 200 {enabled,revision}, 409 STALE_QUEUE on outdated intent. GET /public/displays/{s} returns the same 404 for unknown, disabled, closed or inactive resources. Use no-store responses. The waiting-room UI clears old tokens on disable, 404 or expiry. A display UUID is a locator; only explicitly public token data may be returned.

Use an opaque correlation ID and standardized Problem Details for security-filter errors as well as controller errors. The public API never accepts arbitrary role/status sort expressions. In first-time desk booking, require the patient to supply their own opaque reference. Apply desk lookup limits and audit access. Distinguish permission to view an appointment from authority to create one on behalf of its owner.
