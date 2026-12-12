# PostgreSQL design

This is a migration specification. The first migration and schema validation belong to implementation. PostgreSQL uses one schema and derives hospital scope along foreign keys. Session means a dated doctor service window here; a browser login session lives in Spring Security.

## Relationships

Checkpoint 3A locally verified V4 adds two read-only views: `hospital_directory` (active hospital id, name, zone_id) and `hospital_staff_roster` (hospital_id, user_id, display_name, role, effective active flag, in active hospitals). Only SELECT on the views is granted to medqueue_app. No direct hospital/membership table rights or new write privileges are granted. The application remains the tenant trust boundary: the roster query must bind the authorized hospital UUID for both count and page. The migration does not change existing rows, V1–V3 or the bootstrap audit allowlist.

Checkpoint 3B locally verified V5 adds column-level UPDATE (display_name) on account only. It preserves the existing account INSERT/SELECT privileges and all V1–V4 bytes. The V2 audit resource-type constraint and NOT NULL/FK protections remain; V5 replaces the original actor-role/action/bootstrap-shape CHECKs with one explicit identity action/actor/shape allowlist. BOOTSTRAP_ADMIN retains exactly its original shape. REGISTER_PATIENT records the new patient as actor/target, action and kind only. UPDATE_OWN_PROFILE records the current account kind and a coded DISPLAY_NAME_CHANGED outcome; both new events have null hospital, before/reason codes and self resource ID. Audit INSERT remains append-only for the runtime role. No existing row is rewritten. Application transaction boundaries ensure account creation/name changes and audit inserts succeed or roll back together. The new column privilege permits row locking plus own-name writes; application checks enforce row ownership, not database row-level security. V5 execution passed the 47-test owner gate in disposable PostgreSQL.

Checkpoint 3C V6 adds account.authorization_version (nonnegative bigint, default zero), transaction-coupled triggers for membership changes, hospital activity changes and account activity/password changes, plus two narrow SECURITY DEFINER operation functions. No direct hospital/membership table permissions are granted. PUBLIC EXECUTE is revoked; medqueue_app receives EXECUTE only on provision_hospital and provision_membership, not helpers. The functions fix search_path to pg_catalog, pg_temp and schema-qualify relations. Existing account INSERT/SELECT, display_name UPDATE and audit INSERT remain. The shared bootstrap advisory transaction lock precedes actor account/hospital/target row locks; hospital row serializes last-admin checks. V6 replaces the V5 audit shape and resource-type allowlist with explicit preserved self/bootstrap shapes and coded CREATE_HOSPITAL, RENAME_HOSPITAL, SET_HOSPITAL_ACTIVE, CREATE_STAFF, GRANT_ROLE and REVOKE_ROLE shapes. Account/grant creation and audit are coupled; epoch updates roll back on audit failure. No existing value is rewritten except the new default column. Owner V5→V6 and fresh migration execution passed against disposable PostgreSQL on 10 December 2026. See [provisioning guide](hospital-provisioning.md).

V2 implements account, hospital, membership and audit_event. Checkpoint 2 adds forward-only V3: the active_identity_membership read-only view exposes only user_id, hospital_id and role for active grants in active hospitals. Runtime SELECT on that view supports the authenticated Self projection, which must filter by the verified account UUID. V3 adds no writes or direct membership/hospital table grants. The accepted V1 and V2 bytes are unchanged. V1 remains the foundation baseline. V2 grants account SELECT/INSERT and audit INSERT. Other grants arrive with their authorized write paths. Its original audit allowlist admitted only the platform bootstrap event; V5 extends that allowlist as described above. Normalized lowercase account emails are unique. Account kind is immutable and the membership trigger requires a staff account. Hospital zone validation is implemented in the 3C facility creation command.

```mermaid
erDiagram
  ACCOUNT ||--o{ MEMBERSHIP : holds
  HOSPITAL ||--o{ MEMBERSHIP : scopes
  HOSPITAL ||--o{ DEPARTMENT : contains
  DEPARTMENT ||--o{ DOCTOR_ASSIGNMENT : groups
  MEMBERSHIP ||--o| DOCTOR_ASSIGNMENT : authorizes
  DOCTOR_ASSIGNMENT ||--o{ CONSULTATION_SESSION : serves
  CONSULTATION_SESSION ||--|{ SLOT : divides
  SLOT ||--o{ APPOINTMENT : retains
  ACCOUNT ||--o{ APPOINTMENT : books
  APPOINTMENT o|--o| APPOINTMENT : replaces
  APPOINTMENT ||--o| QUEUE_ENTRY : enrolls
  CONSULTATION_SESSION ||--o{ QUEUE_ENTRY : numbers
  ACCOUNT ||--o{ COMMAND_RECEIPT : submits
  ACCOUNT ||--o{ INBOX_ITEM : receives
  ACCOUNT ||--o{ AUDIT_EVENT : acts
  HOSPITAL o|--o{ AUDIT_EVENT : scopes
```

## Data dictionary

UUID identifiers are server-generated random UUIDs unless specified. All fields required unless marked ?. Timestamp means timestamptz. Date/time input is converted with the hospital IANA zone. Foreign keys restrict deletion. Defaults appear after =; every other value is supplied by the writer. Enum-like text columns use named CHECK constraints. Primary and unique keys have implicit indexes.

| Table and key | Columns and references | Additional integrity and purpose |
| --- | --- | --- |
| account · id uuid PK | email text, display_name varchar(80), password_hash text?, kind text, active boolean=true, created_at timestamp=now() | UNIQUE(lower(email)); normalized email; kind PATIENT, STAFF or SUPER_ADMIN. Staff accounts cover all hospital roles. Null hash permitted only for non-login walk-in PATIENT records; such users cannot authenticate. Patient reference is id. |
| hospital · id uuid PK | name varchar(120), zone_id text, active boolean=true | Unique normalized name for demo; validate zone against Java ZoneId. Deactivating a hospital with unresolved visits is rejected. |
| department · id uuid PK | hospital_id uuid FK hospital, name varchar(100), active boolean=true | UNIQUE(hospital_id,name), UNIQUE(hospital_id,id) for scoped assignment. |
| membership · PK(hospital_id,user_id,role) | hospital_id uuid FK hospital, user_id uuid FK account, role text, active boolean=true | role DOCTOR, RECEPTIONIST, CLINICAL_STAFF or HOSPITAL_ADMIN. Account must be STAFF; verify under account lock on grant. |
| doctor_assignment · PK(hospital_id,doctor_id) | hospital_id uuid, doctor_id uuid, role text='DOCTOR', department_id uuid, specialty varchar(100), default_minutes smallint=15 | CHECK role='DOCTOR', 5..120 minutes. Composite FKs to membership(hospital_id,user_id,role) and department(hospital_id,id). One department per doctor per hospital. |
| consultation_session · id uuid PK | hospital_id uuid, doctor_id uuid, starts_at timestamp, ends_at timestamp, slot_minutes smallint, queue_state text='OPEN', display_enabled boolean=false, next_token integer=1, revision bigint=0 | Composite FK to doctor_assignment. Positive token, nonnegative revision. OPEN, PAUSED, CLOSED. Start < end, minutes 5..120. btree_gist exclusion on doctor_id equality and tstzrange(starts_at,ends_at,'[)') overlap, across hospitals. |
| slot · PK(session_id,slot_no) | session_id uuid FK consultation_session, slot_no smallint, blocked boolean=false | slot_no ≥1. The time of slot n is session start + (n−1) × slot_minutes. Fixed grid avoids duplicated times and overlapping slots. Session creation inserts exactly duration/slot_minutes rows; enforce exact divisibility, same hospital-local day and ≤24h span. |
| appointment · id uuid PK (confirmation reference) | session_id uuid, slot_no smallint, patient_id uuid FK account, status text='CONFIRMED', previous_id uuid? FK appointment, created_at timestamp=now(), updated_at timestamp=now() | Composite FK (session_id,slot_no) to slot; UNIQUE(previous_id), UNIQUE(id,session_id). Replacement must use same patient/hospital, different slot, source CONFIRMED; application validates under locks. Patient kind checked by write service. Status values in workflow. |
| queue_entry · appointment_id uuid PK | appointment_id uuid, session_id uuid, token integer, state text='WAITING', priority text='NORMAL', checked_in_at timestamp=now(), called_at timestamp?, started_at timestamp?, completed_at timestamp? | Composite FK (appointment_id,session_id) to appointment(id,session_id). UNIQUE(session_id,token), token >0. Six entry states plus CANCELLED; priority NORMAL/HIGH/URGENT. Require started_at for IN_CONSULTATION/COMPLETED, completed_at only for COMPLETED, end ≥ start ≥ check-in. |
| command_receipt · PK(actor_id,key) | actor_id uuid FK account, key uuid, request_hash char(64), response_status smallint, response_body jsonb, created_at timestamp=now() | Successful booking, reschedule and walk-in receipts only. Store allowlisted confirmation fields; scope by authenticated actor and include verb, path and canonical payload in digest. For claim-before-work see workflows. |
| inbox_item · id uuid PK | recipient_id uuid FK account, appointment_id uuid FK appointment, kind text, created_at timestamp=now(), read_at timestamp? | Kind BOOKED, CANCELLED, RESCHEDULED or CALLED. Reference and kind render the template. No medical or arbitrary text. Only first call creates CALLED; recall reissues a transient update. |
| audit_event · id bigint generated identity PK | actor_id uuid FK account, actor_role text, hospital_id uuid? FK hospital, action text, resource_type text, resource_id text, before_code text?, after_code text?, reason_code text?, correlation_id uuid, occurred_at timestamp=now() | Null hospital reserved for platform/account-level actions. Small enumerated actions and coded reasons. Polymorphic resource reference preserves different resource key shapes. No free-form payload. |

### Query paths and last-line constraints

| Index or rule | Query or failure it covers |
| --- | --- |
| UNIQUE appointment(session_id,slot_no) WHERE status IN ('CONFIRMED','CHECKED_IN','IN_CONSULTATION','COMPLETED','NO_SHOW') | Exactly one consuming booking. Cancelled and superseded rows are retained. Completed/no-show capacity stays spent. |
| UNIQUE queue_entry(session_id) WHERE state IN ('CALLED','IN_CONSULTATION') | Only one active service position, including time between calling and starting. |
| appointment(patient_id,created_at DESC,id); appointment(session_id,status,slot_no) | Patient history, local daily lists and capacity queries. |
| consultation_session(hospital_id,doctor_id,starts_at); doctor_assignment(hospital_id,department_id,specialty) | Directory availability, date range and doctor filter. |
| queue_entry(session_id,checked_in_at,token) WHERE state='WAITING' | Restrict a short queue before applying dynamic priority ordering. An index on a time-dependent rank would go stale. |
| membership(user_id,hospital_id) WHERE active; inbox_item(recipient_id,created_at DESC,id); audit_event(hospital_id,occurred_at DESC,id); command_receipt(created_at) | Grant resolution, inbox, scoped audit pages and receipt expiry. |

Hospital on session also identifies the doctor assignment. Session on entry lets the DB constrain token uniqueness and match the appointment's actual session. Other read models derive hospital, doctor, patient, slot start, position, wait and totals through joins. The session's counter and revision are deliberate mutable coordination fields. Use DTO projections, bounded pages, explicit joins/fetch plans, no entity serialization or cascading deletes. Inspect query plans on representative data before adding indexes.

## Lifecycle and migrations

Appointments keep the original row when rescheduled; collect state changes and priority reasons in audit_event. Session intervals and slot numbering freeze on creation. Block capacity or explicitly move/cancel affected visits before retiring resources. Deactivate accounts and memberships; reject changes that strand future doctor sessions until resolved. Retain private inbox 30 days, successful retry receipts 48 h (client retry window 24 h), synthetic visit/queue/audit data for the defined demo cycle, up to 90 days. Use an operator-controlled reset of the entire synthetic dataset including backups under the retention policy; an app user cannot delete audit rows. Never repurpose the same resource UUID. Expiry does not promise replay after the window.

Use Flyway V-numbered SQL in reviewed order; create btree_gist with migration credentials and verify target availability. Runtime role has limited DML, audit INSERT and scoped SELECT, no UPDATE/DELETE on audit. Hibernate validates the schema. Test both empty creation and upgrade from the previous milestone with representative rows. Prefer additive migrations, backfill and validate before tightening constraints; restore a tested backup for a destructive rollback. Synthetic seeds run only in dev/test. [Index types](https://www.postgresql.org/docs/18/indexes.html) · [Range exclusion constraints](https://www.postgresql.org/docs/18/rangetypes.html#RANGETYPES-CONSTRAINT)

## Mandatory integrity checks from the implementation review

* Encode session duration divisibility and the maximum 24-hour span in row CHECKs. Validate local-day/DST rules with the stored hospital zone at publication. Treat hospital zone, published times, slot grid and appointment patient/slot references as immutable to ordinary update paths. Store instants in timestamptz and set DB connection time zone to UTC.
* Enforce password_hash IS NOT NULL OR kind='PATIENT'. For same-patient replacement use UNIQUE(id,patient_id) plus FK(previous_id,patient_id) → appointment(id,patient_id) and CHECK(previous_id IS DISTINCT FROM id). Previous links are assigned at insert only; lock and validate source hospital and CONFIRMED state before creating the successor.
* Add CHECKs for status enums, timestamp ordering, positive slot/token values, exactly one completion timestamp for a COMPLETED entry, and allowlisted priority-change audit reasons. Static account kind is immutable; reject a STAFF membership or PATIENT appointment referring to the wrong account kind in the database via a referencing-row trigger. Avoid copying account kind across all rows.
* Queue state and appointment status span tables. Add a DEFERRABLE INITIALLY DEFERRED constraint trigger on changes to either table, checking final persisted rows by appointment ID at commit. WAITING/CALLED/SKIPPED require CHECKED_IN; IN_CONSULTATION, COMPLETED, NO_SHOW and CANCELLED entries require the matching appointment status. CHECKED_IN, IN_CONSULTATION and COMPLETED require an entry. Pre-arrival CANCELLED/NO_SHOW may lack one; CONFIRMED/RESCHEDULED must lack one. Retain the unique current-entry index. This validator checks the final pair; the command service still owns permissible transitions and locks.
* Use an insert guard for slot_no ≤ the parent session's fixed slot count. Creation materializes the complete grid transactionally. Never grant the runtime role direct delete of slot/appointment/entry history. For every new guard, try an invalid direct SQL write against PostgreSQL and assert rollback; for deferred checks actually commit the transaction. [PostgreSQL constraint triggers](https://www.postgresql.org/docs/18/sql-createtrigger.html)

### Checkpoint 3D lifecycle migration

V7 preserves V1–V6 and existing rows, replaces the audit shape constraint with all V6 shapes plus DEACTIVATE_ACCOUNT (platform actor, no hospital, target other than actor, ACTIVE to INACTIVE), and grants EXECUTE on deactivate_account(uuid,uuid) only to medqueue_app (not PUBLIC). No direct active-column UPDATE grant. Shared transaction lock, actor/target row locks and ordered hospital row locks coordinate last-admin checks. The existing V6 account trigger increments authorization_version on deactivation. No membership rows are removed or changed. Existing account, hospital, membership and audit data should remain byte-equivalent at the logical row level on V6→V7 migration. Disposable V6→V7 upgrade, fresh V1–V7 and repeat startup passed on 10 December 2026; packaged Flyway history showed seven successful migrations. See [Checkpoint 3 verification record](checkpoint3-verification.md). Persistent databases were not targeted.

## V8–V9 candidate

V8 introduces department, doctor assignment, dated sessions and generated slots. A UUID singleton-range and time-range GiST exclusion prevents doctor overlap without a database extension. V9 adds appointment, partial unique active-slot index, command receipts and inbox events. Commands serialize on the existing identity transaction advisory lock: deliberately conservative throughput for correctness with revocation and deactivation. Booking, audit, receipt and inbox write atomically. Confirmed visits must be resolved before relevant retirement or deactivation; clinical completion/no-show handling is still pending, so this candidate is for isolated synthetic verification only. V1–V7 remain unchanged.

## Directory metadata and patient verification

V12 adds nullable location and qualifications to hospital and doctor assignments. A private patient_contact row stores verified-phone status and demographic details only for participating patients. Its partial unique index assigns a verified phone to at most one account. An account version check makes concurrent password resets single-use and the existing password-change trigger revokes sessions.
