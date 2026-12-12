-- Phase 4 patient self-service slice. Existing schedule and identity commands share lock 73921001.
CREATE TABLE medqueue.appointment (
    id uuid PRIMARY KEY, session_id uuid NOT NULL, slot_no smallint NOT NULL,
    patient_id uuid NOT NULL REFERENCES medqueue.account(id),
    status text NOT NULL DEFAULT 'CONFIRMED' CHECK(status IN ('CONFIRMED','CANCELLED')),
    previous_id uuid REFERENCES medqueue.appointment(id),
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(id,session_id), UNIQUE(previous_id), CHECK(previous_id IS NULL),
    FOREIGN KEY(session_id,slot_no) REFERENCES medqueue.slot(session_id,slot_no),
    CHECK(updated_at >= created_at)
);
CREATE UNIQUE INDEX appointment_consuming_slot ON medqueue.appointment(session_id,slot_no) WHERE status='CONFIRMED';
CREATE INDEX appointment_patient_history ON medqueue.appointment(patient_id,created_at DESC,id);
CREATE TABLE medqueue.command_receipt (
    actor_id uuid NOT NULL REFERENCES medqueue.account(id), key uuid NOT NULL,
    request_hash char(64) NOT NULL CHECK(request_hash ~ '^[0-9a-f]{64}$'),
    response_status smallint NOT NULL CHECK(response_status=201), response_body jsonb NOT NULL CHECK(jsonb_typeof(response_body)='object'),
    created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(actor_id,key)
);
CREATE TABLE medqueue.inbox_item (
    id uuid PRIMARY KEY, recipient_id uuid NOT NULL REFERENCES medqueue.account(id),
    appointment_id uuid NOT NULL REFERENCES medqueue.appointment(id),
    kind text NOT NULL CHECK(kind IN ('BOOKED','CANCELLED')),
    created_at timestamptz NOT NULL DEFAULT now(), read_at timestamptz,
    UNIQUE(appointment_id,kind)
);
-- Independent capacity constraint is the last line of defense. This insert guard also
-- rejects direct runtime inserts for a staff account or an ineligible slot.
CREATE FUNCTION medqueue.validate_booking() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(73921001);
    IF NEW.status<>'CONFIRMED' OR NOT EXISTS (SELECT FROM medqueue.account a WHERE a.id=NEW.patient_id AND a.kind='PATIENT' AND a.active AND a.password_hash IS NOT NULL) THEN
        RAISE EXCEPTION 'Invalid booking actor' USING ERRCODE='23514';
    END IF;
    IF NOT EXISTS (SELECT FROM medqueue.slot sl JOIN medqueue.consultation_session s ON s.id=sl.session_id
        JOIN medqueue.public_doctor d ON d.hospital_id=s.hospital_id AND d.doctor_id=s.doctor_id
        WHERE sl.session_id=NEW.session_id AND sl.slot_no=NEW.slot_no AND NOT sl.blocked AND s.queue_state='OPEN'
        AND s.starts_at+(sl.slot_no-1)*s.slot_minutes*interval '1 minute'>now()
        AND s.starts_at+(sl.slot_no-1)*s.slot_minutes*interval '1 minute'<=now()+interval '30 days') THEN
        RAISE EXCEPTION 'Ineligible booking slot' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER booking_validate BEFORE INSERT ON medqueue.appointment FOR EACH ROW EXECUTE FUNCTION medqueue.validate_booking();
CREATE FUNCTION medqueue.validate_cancellation() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    IF OLD.status<>'CONFIRMED' OR NEW.status<>'CANCELLED' OR NOT EXISTS (SELECT FROM medqueue.consultation_session s
        WHERE s.id=OLD.session_id AND s.starts_at+(OLD.slot_no-1)*s.slot_minutes*interval '1 minute'>now()) THEN
        RAISE EXCEPTION 'Invalid cancellation' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER appointment_cancel_guard BEFORE UPDATE ON medqueue.appointment FOR EACH ROW EXECUTE FUNCTION medqueue.validate_cancellation();
-- All supported writes take the shared identity lock before changing parent rows.
-- Block retirement, slot blocking and lifecycle operations that would strand a confirmed visit.
CREATE FUNCTION medqueue.guard_booked_slot() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    IF NEW.blocked AND NOT OLD.blocked AND EXISTS(SELECT FROM medqueue.appointment a WHERE a.session_id=OLD.session_id AND a.slot_no=OLD.slot_no AND a.status='CONFIRMED') THEN
        RAISE EXCEPTION 'Slot in use' USING ERRCODE='MQ002';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER booked_slot_guard BEFORE UPDATE OF blocked ON medqueue.slot FOR EACH ROW EXECUTE FUNCTION medqueue.guard_booked_slot();
CREATE FUNCTION medqueue.guard_booked_session() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    IF NEW.queue_state='CLOSED' AND OLD.queue_state<>'CLOSED' AND EXISTS(SELECT FROM medqueue.appointment a WHERE a.session_id=OLD.id AND a.status='CONFIRMED') THEN
        RAISE EXCEPTION 'Unresolved visits' USING ERRCODE='MQ001';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER booked_session_guard BEFORE UPDATE OF queue_state ON medqueue.consultation_session FOR EACH ROW EXECUTE FUNCTION medqueue.guard_booked_session();
CREATE FUNCTION medqueue.guard_visit_scope() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
DECLARE has_visit boolean;
BEGIN
    IF OLD.active AND NOT NEW.active THEN
        IF TG_TABLE_NAME='hospital' THEN
            SELECT EXISTS(SELECT FROM medqueue.appointment a JOIN medqueue.consultation_session s ON s.id=a.session_id WHERE a.status='CONFIRMED' AND s.hospital_id=OLD.id) INTO has_visit;
        ELSIF TG_TABLE_NAME='membership' THEN
            IF OLD.role<>'DOCTOR' THEN RETURN NEW; END IF;
            SELECT EXISTS(SELECT FROM medqueue.appointment a JOIN medqueue.consultation_session s ON s.id=a.session_id WHERE a.status='CONFIRMED' AND s.hospital_id=OLD.hospital_id AND s.doctor_id=OLD.user_id) INTO has_visit;
        ELSE
            SELECT EXISTS(SELECT FROM medqueue.appointment a JOIN medqueue.consultation_session s ON s.id=a.session_id WHERE a.status='CONFIRMED' AND (a.patient_id=OLD.id OR s.doctor_id=OLD.id)) INTO has_visit;
        END IF;
        IF has_visit THEN RAISE EXCEPTION 'Unresolved visits' USING ERRCODE='MQ001'; END IF;
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER hospital_visit_guard BEFORE UPDATE OF active ON medqueue.hospital FOR EACH ROW EXECUTE FUNCTION medqueue.guard_visit_scope();
CREATE TRIGGER membership_visit_guard BEFORE UPDATE OF active ON medqueue.membership FOR EACH ROW EXECUTE FUNCTION medqueue.guard_visit_scope();
CREATE TRIGGER account_visit_guard BEFORE UPDATE OF active ON medqueue.account FOR EACH ROW EXECUTE FUNCTION medqueue.guard_visit_scope();
REVOKE ALL ON FUNCTION medqueue.validate_booking(),medqueue.validate_cancellation(),medqueue.guard_booked_slot(),medqueue.guard_booked_session(),medqueue.guard_visit_scope() FROM PUBLIC;
GRANT SELECT ON medqueue.appointment,medqueue.command_receipt,medqueue.inbox_item TO medqueue_app;
GRANT INSERT(id,session_id,slot_no,patient_id) ON medqueue.appointment TO medqueue_app;
GRANT UPDATE(status,updated_at) ON medqueue.appointment TO medqueue_app;
GRANT INSERT ON medqueue.command_receipt,medqueue.inbox_item TO medqueue_app;

ALTER TABLE medqueue.audit_event
    DROP CONSTRAINT scheduling_audit_shape,
    ADD CONSTRAINT booking_audit_shape CHECK (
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
            OR (hospital_id IS NOT NULL AND actor_role='PATIENT' AND resource_type='APPOINTMENT' AND
                ((action='BOOK_APPOINTMENT' AND before_code IS NULL AND after_code='CONFIRMED')
                 OR (action='CANCEL_APPOINTMENT' AND before_code IS NOT NULL AND before_code='CONFIRMED' AND after_code='CANCELLED')))
        )
    );


CREATE VIEW medqueue.booking_hospital_zone AS SELECT id,zone_id FROM medqueue.hospital;
GRANT SELECT ON medqueue.booking_hospital_zone TO medqueue_app;
