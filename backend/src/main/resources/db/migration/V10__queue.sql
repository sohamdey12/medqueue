-- Queue entries retain the appointment's capacity until the clinical visit is resolved.
ALTER TABLE medqueue.appointment DROP CONSTRAINT appointment_status_check,
 ADD CONSTRAINT appointment_status_check CHECK(status IN ('CONFIRMED','CANCELLED','COMPLETED','NO_SHOW'));
CREATE TABLE medqueue.queue_entry (
 appointment_id uuid PRIMARY KEY, session_id uuid NOT NULL,
 token integer NOT NULL CHECK(token BETWEEN 1 AND 288),
 state text NOT NULL DEFAULT 'WAITING' CHECK(state IN ('WAITING','CALLED','CONSULTING','COMPLETED','NO_SHOW')),
 checked_in_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(session_id,token), FOREIGN KEY(appointment_id,session_id) REFERENCES medqueue.appointment(id,session_id)
);
CREATE UNIQUE INDEX queue_one_active ON medqueue.queue_entry(session_id) WHERE state IN ('CALLED','CONSULTING');
CREATE TABLE medqueue.queue_event (
 id uuid PRIMARY KEY, appointment_id uuid NOT NULL REFERENCES medqueue.appointment(id),
 actor_id uuid NOT NULL REFERENCES medqueue.account(id),
 actor_role text NOT NULL CHECK(actor_role IN ('PATIENT','RECEPTIONIST','DOCTOR')),
 state text NOT NULL CHECK(state IN ('WAITING','CALLED','CONSULTING','COMPLETED','NO_SHOW')),
 created_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT ON medqueue.queue_entry TO medqueue_app;
GRANT INSERT(appointment_id,session_id,token), UPDATE(state) ON medqueue.queue_entry TO medqueue_app;
GRANT INSERT ON medqueue.queue_event TO medqueue_app;
-- Preserve the original cutoff and prevent cancellation once a patient checks in.
CREATE OR REPLACE FUNCTION medqueue.validate_cancellation() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 PERFORM pg_advisory_xact_lock(73921001);
 IF OLD.status='CONFIRMED' AND NEW.status='CANCELLED' AND NOT EXISTS(SELECT FROM medqueue.queue_entry q WHERE q.appointment_id=OLD.id)
 AND EXISTS(SELECT FROM medqueue.consultation_session s WHERE s.id=OLD.session_id AND s.starts_at+(OLD.slot_no-1)*s.slot_minutes*interval '1 minute'>now()) THEN RETURN NEW; END IF;
 IF OLD.status='CONFIRMED' AND NEW.status IN ('COMPLETED','NO_SHOW') AND EXISTS(SELECT FROM medqueue.queue_entry q WHERE q.appointment_id=OLD.id AND q.state=NEW.status) THEN RETURN NEW; END IF;
 RAISE EXCEPTION 'Invalid appointment transition' USING ERRCODE='23514';
END; $$;
CREATE FUNCTION medqueue.validate_queue() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 PERFORM pg_advisory_xact_lock(73921001);
 IF NOT EXISTS(SELECT FROM medqueue.appointment a JOIN medqueue.consultation_session s ON s.id=a.session_id WHERE a.id=NEW.appointment_id AND a.session_id=NEW.session_id AND a.status='CONFIRMED' AND s.queue_state='OPEN') THEN RAISE EXCEPTION 'Invalid queue appointment' USING ERRCODE='23514'; END IF;
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'WAITING' OR NOT EXISTS(SELECT FROM medqueue.appointment a JOIN medqueue.consultation_session s ON s.id=a.session_id WHERE a.id=NEW.appointment_id AND now()>=s.starts_at+(a.slot_no-1)*s.slot_minutes*interval '1 minute'-interval '30 minutes' AND now()<s.ends_at) THEN RAISE EXCEPTION 'Check-in unavailable' USING ERRCODE='23514'; END IF;
 ELSE
  IF NOT ((OLD.state='WAITING' AND NEW.state='CALLED') OR (OLD.state='CALLED' AND NEW.state IN ('CONSULTING','NO_SHOW')) OR (OLD.state='CONSULTING' AND NEW.state='COMPLETED')) THEN RAISE EXCEPTION 'Invalid queue transition' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER queue_guard BEFORE INSERT OR UPDATE ON medqueue.queue_entry FOR EACH ROW EXECUTE FUNCTION medqueue.validate_queue();
REVOKE ALL ON FUNCTION medqueue.validate_queue() FROM PUBLIC;
CREATE UNIQUE INDEX appointment_non_cancelled_slot ON medqueue.appointment(session_id,slot_no) WHERE status<>'CANCELLED';

-- Permit a replacement link only to a cancelled visit belonging to the same patient.
DO $$ DECLARE c text; BEGIN
 SELECT conname INTO STRICT c FROM pg_constraint WHERE conrelid='medqueue.appointment'::regclass AND contype='c' AND regexp_replace(pg_get_expr(conbin,conrelid),'[()[:space:]]','','g')='previous_idISNULL';
 EXECUTE format('ALTER TABLE medqueue.appointment DROP CONSTRAINT %I',c);
END $$;
GRANT INSERT(previous_id) ON medqueue.appointment TO medqueue_app;
CREATE FUNCTION medqueue.validate_replacement() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NEW.previous_id IS NOT NULL AND NOT EXISTS(SELECT FROM medqueue.appointment a WHERE a.id=NEW.previous_id AND a.patient_id=NEW.patient_id AND a.status='CANCELLED' AND a.id<>NEW.id) THEN RAISE EXCEPTION 'Invalid replacement' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER replacement_guard BEFORE INSERT ON medqueue.appointment FOR EACH ROW EXECUTE FUNCTION medqueue.validate_replacement();
REVOKE ALL ON FUNCTION medqueue.validate_replacement() FROM PUBLIC;

ALTER TABLE medqueue.audit_event
    DROP CONSTRAINT booking_audit_shape,
    ADD CONSTRAINT queue_booking_audit_shape CHECK (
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
            OR (hospital_id IS NOT NULL AND actor_role IN ('PATIENT','RECEPTIONIST') AND resource_type='APPOINTMENT' AND
                ((action='BOOK_APPOINTMENT' AND before_code IS NULL AND after_code='CONFIRMED')
                 OR (actor_role='PATIENT' AND action='CANCEL_APPOINTMENT' AND before_code IS NOT NULL AND before_code='CONFIRMED' AND after_code='CANCELLED')))
        )
    );
