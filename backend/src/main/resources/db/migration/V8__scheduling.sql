-- Phase 3 first increment. All schedule writes share the existing identity lock.
CREATE TABLE medqueue.department (
    id uuid PRIMARY KEY, hospital_id uuid NOT NULL REFERENCES medqueue.hospital(id),
    name varchar(100) NOT NULL CHECK (name = btrim(name) AND name <> ''),
    active boolean NOT NULL DEFAULT true, UNIQUE (hospital_id,id)
);
CREATE UNIQUE INDEX department_name_unique ON medqueue.department(hospital_id,lower(name));
CREATE TABLE medqueue.doctor_assignment (
    hospital_id uuid NOT NULL, doctor_id uuid NOT NULL,
    role text NOT NULL DEFAULT 'DOCTOR' CHECK (role = 'DOCTOR'),
    department_id uuid NOT NULL, specialty varchar(100) NOT NULL CHECK (specialty = btrim(specialty) AND specialty <> ''),
    default_minutes smallint NOT NULL CHECK (default_minutes BETWEEN 5 AND 120),
    PRIMARY KEY (hospital_id,doctor_id),
    FOREIGN KEY (hospital_id,doctor_id,role) REFERENCES medqueue.membership(hospital_id,user_id,role),
    FOREIGN KEY (hospital_id,department_id) REFERENCES medqueue.department(hospital_id,id)
);
-- A singleton UUID range provides GiST equality without a privileged extension install.
CREATE TYPE medqueue.doctor_uuid_range AS RANGE (subtype=uuid);
CREATE TABLE medqueue.consultation_session (
    id uuid PRIMARY KEY, hospital_id uuid NOT NULL, doctor_id uuid NOT NULL,
    starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL,
    slot_minutes smallint NOT NULL CHECK (slot_minutes BETWEEN 5 AND 120),
    queue_state text NOT NULL DEFAULT 'OPEN' CHECK (queue_state IN ('OPEN','CLOSED')),
    display_enabled boolean NOT NULL DEFAULT false, next_token integer NOT NULL DEFAULT 1 CHECK (next_token > 0),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    FOREIGN KEY (hospital_id,doctor_id) REFERENCES medqueue.doctor_assignment(hospital_id,doctor_id),
    CHECK (ends_at > starts_at AND ends_at - starts_at <= interval '24 hours'),
    CHECK (mod(extract(epoch FROM ends_at - starts_at), slot_minutes * 60) = 0),
    CONSTRAINT session_no_overlap EXCLUDE USING gist (
        (medqueue.doctor_uuid_range(doctor_id,doctor_id,'[]')) WITH &&,
        (tstzrange(starts_at,ends_at,'[)')) WITH &&
    ) WHERE (queue_state='OPEN')
);
CREATE INDEX session_doctor_time ON medqueue.consultation_session(doctor_id,starts_at,ends_at);
CREATE INDEX session_hospital_time ON medqueue.consultation_session(hospital_id,starts_at);
CREATE TABLE medqueue.slot (
    session_id uuid NOT NULL REFERENCES medqueue.consultation_session(id),
    slot_no smallint NOT NULL CHECK (slot_no BETWEEN 1 AND 288),
    blocked boolean NOT NULL DEFAULT false, PRIMARY KEY(session_id,slot_no)
);
-- No extension provisioning required: serialize all schedule/identity writers on the existing
-- transaction lock. The trigger also enforces interval rules for direct runtime INSERTs.
CREATE FUNCTION medqueue.validate_session_insert() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE zone text;
BEGIN
    PERFORM pg_advisory_xact_lock(73921001);
    SELECT h.zone_id INTO zone FROM medqueue.hospital h
      JOIN medqueue.doctor_assignment d ON d.hospital_id=h.id
      JOIN medqueue.department dep ON dep.hospital_id=h.id AND dep.id=d.department_id
      JOIN medqueue.membership m ON m.hospital_id=h.id AND m.user_id=d.doctor_id AND m.role='DOCTOR'
      JOIN medqueue.account a ON a.id=d.doctor_id
      WHERE h.id=NEW.hospital_id AND d.doctor_id=NEW.doctor_id AND h.active AND dep.active AND m.active AND a.active AND a.password_hash IS NOT NULL;
    IF NOT FOUND OR NEW.queue_state <> 'OPEN' OR NEW.starts_at <= now() OR NEW.starts_at > now()+interval '90 days'
        OR (NEW.starts_at AT TIME ZONE zone)::date <> (NEW.ends_at AT TIME ZONE zone)::date THEN
        RAISE EXCEPTION 'Invalid schedule' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER session_validate BEFORE INSERT ON medqueue.consultation_session FOR EACH ROW EXECUTE FUNCTION medqueue.validate_session_insert();
CREATE FUNCTION medqueue.materialize_slots() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    INSERT INTO medqueue.slot(session_id,slot_no)
        SELECT NEW.id,n FROM generate_series(1,(extract(epoch FROM NEW.ends_at-NEW.starts_at)/(NEW.slot_minutes*60))::integer) n;
    RETURN NEW;
END; $$;
CREATE TRIGGER session_slots AFTER INSERT ON medqueue.consultation_session FOR EACH ROW EXECUTE FUNCTION medqueue.materialize_slots();
REVOKE ALL ON FUNCTION medqueue.validate_session_insert(),medqueue.materialize_slots() FROM PUBLIC;
CREATE VIEW medqueue.public_doctor AS SELECT d.hospital_id,d.doctor_id,d.department_id,a.display_name,d.specialty,d.default_minutes
    FROM medqueue.doctor_assignment d JOIN medqueue.hospital h ON h.id=d.hospital_id AND h.active
    JOIN medqueue.department dep ON dep.id=d.department_id AND dep.hospital_id=d.hospital_id AND dep.active
    JOIN medqueue.membership m ON m.hospital_id=d.hospital_id AND m.user_id=d.doctor_id AND m.role='DOCTOR' AND m.active
    JOIN medqueue.account a ON a.id=d.doctor_id AND a.active AND a.password_hash IS NOT NULL;
GRANT SELECT ON medqueue.department,medqueue.doctor_assignment,medqueue.consultation_session,medqueue.slot,medqueue.public_doctor TO medqueue_app;
GRANT INSERT(id,hospital_id,name) ON medqueue.department TO medqueue_app;
GRANT INSERT(hospital_id,doctor_id,department_id,specialty,default_minutes) ON medqueue.doctor_assignment TO medqueue_app;
GRANT INSERT(id,hospital_id,doctor_id,starts_at,ends_at,slot_minutes) ON medqueue.consultation_session TO medqueue_app;
CREATE FUNCTION medqueue.validate_session_close() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.queue_state <> 'OPEN' OR NEW.queue_state <> 'CLOSED' OR OLD.starts_at <= now() THEN
        RAISE EXCEPTION 'Invalid session retirement' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER session_close BEFORE UPDATE OF queue_state ON medqueue.consultation_session
    FOR EACH ROW WHEN (OLD.queue_state IS DISTINCT FROM NEW.queue_state) EXECUTE FUNCTION medqueue.validate_session_close();
REVOKE ALL ON FUNCTION medqueue.validate_session_close() FROM PUBLIC;
GRANT UPDATE(queue_state) ON medqueue.consultation_session TO medqueue_app;
GRANT UPDATE(blocked) ON medqueue.slot TO medqueue_app;

ALTER TABLE medqueue.audit_event
    DROP CONSTRAINT identity_lifecycle_audit_shape,
    ADD CONSTRAINT scheduling_audit_shape CHECK (
        reason_code IS NULL AND (
            (resource_type = 'ACCOUNT' AND hospital_id IS NULL AND resource_id = actor_id::text AND before_code IS NULL AND (
                (action = 'BOOTSTRAP_ADMIN' AND actor_role = 'SUPER_ADMIN' AND after_code = 'SUPER_ADMIN')
                OR (action = 'REGISTER_PATIENT' AND actor_role = 'PATIENT' AND after_code = 'PATIENT')
                OR (action = 'UPDATE_OWN_PROFILE' AND actor_role IN ('PATIENT','STAFF','SUPER_ADMIN') AND after_code = 'DISPLAY_NAME_CHANGED')
            ))
            OR (resource_type = 'ACCOUNT' AND hospital_id IS NULL AND action = 'DEACTIVATE_ACCOUNT'
                AND actor_role = 'SUPER_ADMIN' AND resource_id <> actor_id::text
                AND before_code IS NOT NULL AND before_code = 'ACTIVE' AND after_code = 'INACTIVE')
            OR (resource_type = 'HOSPITAL' AND hospital_id IS NOT NULL AND resource_id = hospital_id::text
                AND actor_role = 'SUPER_ADMIN' AND (
                    (action = 'CREATE_HOSPITAL' AND before_code IS NULL AND after_code = 'ACTIVE')
                    OR (action = 'RENAME_HOSPITAL' AND before_code IS NULL AND after_code = 'NAME_CHANGED')
                    OR (action = 'SET_HOSPITAL_ACTIVE' AND before_code IS NOT NULL
                        AND ((before_code = 'ACTIVE' AND after_code = 'INACTIVE') OR (before_code = 'INACTIVE' AND after_code = 'ACTIVE')))
                ))
            OR (resource_type = 'ACCOUNT' AND hospital_id IS NOT NULL AND action = 'CREATE_STAFF'
                AND actor_role IN ('SUPER_ADMIN','HOSPITAL_ADMIN') AND before_code IS NULL AND after_code = 'STAFF')
            OR (resource_type = 'MEMBERSHIP' AND hospital_id IS NOT NULL AND (
                (action = 'GRANT_ROLE' AND (before_code IS NULL OR before_code = 'REVOKED') AND (
                    (actor_role = 'SUPER_ADMIN' AND after_code = 'HOSPITAL_ADMIN')
                    OR (actor_role = 'HOSPITAL_ADMIN' AND after_code IN ('DOCTOR','RECEPTIONIST','CLINICAL_STAFF'))))
                OR (action = 'REVOKE_ROLE' AND before_code IS NOT NULL AND after_code = 'REVOKED' AND (
                    (actor_role = 'SUPER_ADMIN' AND before_code = 'HOSPITAL_ADMIN')
                    OR (actor_role = 'HOSPITAL_ADMIN' AND before_code IN ('DOCTOR','RECEPTIONIST','CLINICAL_STAFF'))))
            ))
            OR (hospital_id IS NOT NULL AND actor_role = 'HOSPITAL_ADMIN' AND
                ((resource_type = 'DEPARTMENT' AND action = 'CREATE_DEPARTMENT' AND before_code IS NULL AND after_code = 'ACTIVE')
                 OR (resource_type = 'DOCTOR_ASSIGNMENT' AND action = 'ASSIGN_DOCTOR' AND before_code IS NULL AND after_code = 'ASSIGNED')))
            OR (hospital_id IS NOT NULL AND actor_role IN ('HOSPITAL_ADMIN','DOCTOR') AND resource_type = 'SESSION' AND
                ((action = 'PUBLISH_SESSION' AND before_code IS NULL AND after_code = 'OPEN')
                 OR (action = 'RETIRE_SESSION' AND before_code IS NOT NULL AND before_code = 'OPEN' AND after_code = 'CLOSED')))
            OR (hospital_id IS NOT NULL AND actor_role IN ('HOSPITAL_ADMIN','DOCTOR') AND resource_type = 'SLOT'
                AND action = 'SET_SLOT_BLOCKED' AND before_code IS NOT NULL
                AND ((before_code='AVAILABLE' AND after_code='BLOCKED') OR (before_code='BLOCKED' AND after_code='AVAILABLE')))
        )
    );


CREATE OR REPLACE FUNCTION medqueue.provision_hospital(p_actor uuid, p_id uuid, p_create boolean,
    p_name text, p_zone text, p_active boolean)
RETURNS TABLE(code text, hospital_id uuid, hospital_name text, zone_id text, active boolean)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE h medqueue.hospital%ROWTYPE; outcome text;
BEGIN
    IF p_id IS NULL OR p_create IS NULL THEN
        RETURN QUERY SELECT 'VALIDATION_FAILED'::text, NULL::uuid, NULL::text, NULL::text, NULL::boolean;
        RETURN;
    END IF;
    PERFORM pg_advisory_xact_lock(73921001);
    outcome := medqueue.provisioning_actor(p_actor, NULL, true);
    IF outcome = 'OK' THEN
        IF p_create THEN
            IF p_name IS NULL OR p_zone IS NULL OR p_active IS NOT NULL THEN
                outcome := 'VALIDATION_FAILED';
            ELSE
                INSERT INTO medqueue.hospital(id,name,zone_id) VALUES (p_id,p_name,p_zone)
                    ON CONFLICT DO NOTHING RETURNING * INTO h;
                IF FOUND THEN outcome := 'CREATED'; ELSE outcome := 'NAME_IN_USE'; END IF;
            END IF;
        ELSIF p_zone IS NOT NULL OR (p_name IS NULL) = (p_active IS NULL) THEN
            outcome := 'VALIDATION_FAILED';
        ELSE
            SELECT * INTO h FROM medqueue.hospital x WHERE x.id = p_id FOR UPDATE;
            IF NOT FOUND THEN outcome := 'NOT_FOUND';
            ELSIF p_name IS NOT NULL AND p_name IS DISTINCT FROM h.name THEN
                BEGIN
                    UPDATE medqueue.hospital x SET name = p_name WHERE x.id = p_id RETURNING * INTO h;
                    outcome := 'RENAMED';
                EXCEPTION WHEN unique_violation THEN outcome := 'NAME_IN_USE';
                END;
            ELSIF p_active IS NOT NULL AND p_active IS DISTINCT FROM h.active THEN
                IF NOT p_active AND EXISTS (SELECT 1 FROM medqueue.consultation_session s
                    WHERE s.hospital_id = p_id AND s.queue_state = 'OPEN' AND s.ends_at > now()) THEN
                    RETURN QUERY SELECT 'UNRESOLVED_VISITS'::text, NULL::uuid, NULL::text, NULL::text, NULL::boolean;
                    RETURN;
                END IF;
                UPDATE medqueue.hospital x SET active = p_active WHERE x.id = p_id RETURNING * INTO h;
                IF p_active THEN outcome := 'ACTIVATED'; ELSE outcome := 'DEACTIVATED'; END IF;
            ELSE outcome := 'UNCHANGED';
            END IF;
        END IF;
    END IF;
    IF outcome IN ('CREATED','RENAMED','ACTIVATED','DEACTIVATED','UNCHANGED') THEN
        RETURN QUERY SELECT outcome, h.id, h.name::text, h.zone_id, h.active;
    ELSE
        RETURN QUERY SELECT outcome, NULL::uuid, NULL::text, NULL::text, NULL::boolean;
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION medqueue.provision_membership(p_actor uuid, p_hospital uuid, p_user uuid,
    p_role text, p_revoke boolean) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE outcome text; target medqueue.account%ROWTYPE; previous_active boolean;
BEGIN
    IF p_hospital IS NULL OR p_user IS NULL OR p_revoke IS NULL OR p_role IS NULL OR p_role NOT IN ('HOSPITAL_ADMIN','DOCTOR','RECEPTIONIST','CLINICAL_STAFF') THEN
        RETURN 'VALIDATION_FAILED';
    END IF;
    PERFORM pg_advisory_xact_lock(73921001);
    outcome := medqueue.provisioning_actor(p_actor, p_hospital, p_role = 'HOSPITAL_ADMIN');
    IF outcome <> 'OK' THEN RETURN outcome; END IF;
    -- Hospital row serializes last-admin changes, even if the coarse lock is later refined.
    PERFORM 1 FROM medqueue.hospital h WHERE h.id = p_hospital AND h.active FOR UPDATE;
    IF NOT FOUND THEN RETURN 'NOT_FOUND'; END IF;
    SELECT * INTO target FROM medqueue.account a WHERE a.id = p_user AND a.kind = 'STAFF' FOR UPDATE;
    IF NOT FOUND THEN
        IF p_revoke THEN RETURN 'NOT_FOUND'; ELSE RETURN 'ACCOUNT_UNAVAILABLE'; END IF;
    END IF;
    IF NOT p_revoke AND (NOT target.active OR target.password_hash IS NULL) THEN RETURN 'ACCOUNT_UNAVAILABLE'; END IF;
    SELECT m.active INTO previous_active FROM medqueue.membership m
        WHERE m.hospital_id = p_hospital AND m.user_id = p_user AND m.role = p_role FOR UPDATE;
    IF p_revoke THEN
        IF NOT FOUND THEN RETURN 'NOT_FOUND'; END IF;
        IF NOT previous_active THEN RETURN 'UNCHANGED'; END IF;
        IF p_role = 'HOSPITAL_ADMIN' AND target.active AND NOT EXISTS (
            SELECT FROM medqueue.membership m JOIN medqueue.account a ON a.id = m.user_id
            WHERE m.hospital_id = p_hospital AND m.role = 'HOSPITAL_ADMIN' AND m.active
                AND a.active AND a.password_hash IS NOT NULL AND m.user_id <> p_user
        ) THEN RETURN 'LAST_ADMIN'; END IF;
        IF p_role = 'DOCTOR' AND EXISTS (SELECT 1 FROM medqueue.consultation_session s
            WHERE s.hospital_id = p_hospital AND s.doctor_id = p_user AND s.queue_state = 'OPEN' AND s.ends_at > now()) THEN
            RETURN 'UNRESOLVED_VISITS';
        END IF;
        UPDATE medqueue.membership m SET active = false
            WHERE m.hospital_id = p_hospital AND m.user_id = p_user AND m.role = p_role;
        RETURN 'REVOKED';
    ELSE
        IF FOUND THEN
            IF previous_active THEN RETURN 'GRANT_EXISTS'; END IF;
            UPDATE medqueue.membership m SET active = true
                WHERE m.hospital_id = p_hospital AND m.user_id = p_user AND m.role = p_role;
            RETURN 'REACTIVATED';
        END IF;
        INSERT INTO medqueue.membership(hospital_id,user_id,role) VALUES (p_hospital,p_user,p_role);
        RETURN 'CREATED';
    END IF;
END;
$$;


CREATE OR REPLACE FUNCTION medqueue.deactivate_account(p_actor uuid, p_target uuid) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE outcome text; target medqueue.account%ROWTYPE;
BEGIN
    IF p_actor IS NULL OR p_target IS NULL THEN RETURN 'VALIDATION_FAILED'; END IF;
    PERFORM pg_advisory_xact_lock(73921001);
    outcome := medqueue.provisioning_actor(p_actor, NULL, true);
    IF outcome <> 'OK' THEN RETURN outcome; END IF;
    IF p_actor = p_target THEN RETURN 'LAST_ADMIN'; END IF;
    SELECT * INTO target FROM medqueue.account a WHERE a.id = p_target FOR UPDATE;
    IF NOT FOUND THEN RETURN 'NOT_FOUND'; END IF;
    IF NOT target.active THEN RETURN 'UNCHANGED'; END IF;
    IF target.kind = 'SUPER_ADMIN' AND NOT EXISTS (
        SELECT FROM medqueue.account a WHERE a.kind = 'SUPER_ADMIN' AND a.active
            AND a.password_hash IS NOT NULL AND a.id <> p_target
    ) THEN RETURN 'LAST_ADMIN'; END IF;
    -- Lock affected hospitals in UUID order. All supported writes take the coarse lock first.
    PERFORM h.id FROM medqueue.hospital h JOIN medqueue.membership m ON m.hospital_id = h.id
        WHERE m.user_id = p_target AND m.role = 'HOSPITAL_ADMIN' AND m.active
        ORDER BY h.id FOR UPDATE OF h;
    IF EXISTS (
        SELECT FROM medqueue.membership m WHERE m.user_id = p_target AND m.role = 'HOSPITAL_ADMIN' AND m.active
        AND NOT EXISTS (SELECT FROM medqueue.membership other JOIN medqueue.account a ON a.id = other.user_id
            WHERE other.hospital_id = m.hospital_id AND other.role = 'HOSPITAL_ADMIN' AND other.active
                AND a.active AND a.password_hash IS NOT NULL AND a.id <> p_target)
    ) THEN RETURN 'LAST_ADMIN'; END IF;
    IF EXISTS (SELECT 1 FROM medqueue.consultation_session s WHERE s.doctor_id = p_target
        AND s.queue_state = 'OPEN' AND s.ends_at > now()) THEN RETURN 'UNRESOLVED_VISITS'; END IF;
    UPDATE medqueue.account SET active = false WHERE id = p_target;
    RETURN 'DEACTIVATED';
END;
$$;
