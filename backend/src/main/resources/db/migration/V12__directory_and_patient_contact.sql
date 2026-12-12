ALTER TABLE medqueue.hospital ADD COLUMN location varchar(160);
ALTER TABLE medqueue.doctor_assignment ADD COLUMN qualifications varchar(100);
GRANT INSERT(qualifications) ON medqueue.doctor_assignment TO medqueue_app;

CREATE OR REPLACE VIEW medqueue.hospital_directory AS
    SELECT id,name,zone_id,location FROM medqueue.hospital WHERE active;
CREATE OR REPLACE VIEW medqueue.public_doctor AS SELECT d.hospital_id,d.doctor_id,d.department_id,a.display_name,d.specialty,d.default_minutes,d.qualifications
    FROM medqueue.doctor_assignment d JOIN medqueue.hospital h ON h.id=d.hospital_id AND h.active
    JOIN medqueue.department dep ON dep.id=d.department_id AND dep.hospital_id=d.hospital_id AND dep.active
    JOIN medqueue.membership m ON m.hospital_id=d.hospital_id AND m.user_id=d.doctor_id AND m.role='DOCTOR' AND m.active
    JOIN medqueue.account a ON a.id=d.doctor_id AND a.active AND a.password_hash IS NOT NULL;

CREATE FUNCTION medqueue.set_facility_location(actor uuid, facility uuid, address text) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    IF NOT EXISTS (SELECT FROM medqueue.account WHERE id=actor AND active AND kind='SUPER_ADMIN') THEN
        RAISE EXCEPTION 'Denied' USING ERRCODE='42501';
    END IF;
    UPDATE medqueue.hospital SET location=address WHERE id=facility;
END; $$;
REVOKE ALL ON FUNCTION medqueue.set_facility_location(uuid,uuid,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION medqueue.set_facility_location(uuid,uuid,text) TO medqueue_app;

CREATE TABLE medqueue.patient_contact (
    patient_id uuid PRIMARY KEY REFERENCES medqueue.account(id),
    phone varchar(16) NOT NULL CHECK (phone ~ '^[+][1-9][0-9]{7,14}$'),
    address varchar(240) NOT NULL CHECK (btrim(address)<>''),
    gender varchar(40) NOT NULL CHECK (btrim(gender)<>''),
    birth_date date NOT NULL,
    phone_verified boolean NOT NULL
);
CREATE UNIQUE INDEX patient_verified_phone ON medqueue.patient_contact(phone) WHERE phone_verified;
GRANT SELECT,INSERT,UPDATE(phone_verified) ON medqueue.patient_contact TO medqueue_app;
CREATE FUNCTION medqueue.reset_patient_password(patient uuid, verified_phone text, expected_version bigint, new_hash text)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    UPDATE medqueue.account a SET password_hash=new_hash
    FROM medqueue.patient_contact c WHERE a.id=patient AND c.patient_id=a.id AND c.phone_verified
        AND c.phone=verified_phone AND a.kind='PATIENT' AND a.active AND a.authorization_version=expected_version;
    RETURN FOUND;
END; $$;
REVOKE ALL ON FUNCTION medqueue.reset_patient_password(uuid,text,bigint,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION medqueue.reset_patient_password(uuid,text,bigint,text) TO medqueue_app;

GRANT UPDATE(qualifications) ON medqueue.doctor_assignment TO medqueue_app;
ALTER TABLE medqueue.audit_event
    DROP CONSTRAINT queue_booking_audit_shape,
    ADD CONSTRAINT contact_audit_shape CHECK (
        reason_code IS NULL AND (
            (resource_type = 'ACCOUNT' AND hospital_id IS NULL AND resource_id = actor_id::text AND before_code IS NULL AND (
                (action = 'BOOTSTRAP_ADMIN' AND actor_role = 'SUPER_ADMIN' AND after_code = 'SUPER_ADMIN')
                OR (actor_role='PATIENT' AND ((action='VERIFY_PHONE' AND after_code='VERIFIED') OR (action='RESET_PASSWORD' AND after_code='PASSWORD_CHANGED')))
                OR (action = 'REGISTER_PATIENT' AND actor_role = 'PATIENT' AND after_code = 'PATIENT')
                OR (action = 'UPDATE_OWN_PROFILE' AND actor_role IN ('PATIENT','STAFF','SUPER_ADMIN') AND after_code = 'DISPLAY_NAME_CHANGED')
            ))
            OR (resource_type = 'ACCOUNT' AND hospital_id IS NULL AND action = 'DEACTIVATE_ACCOUNT'
                AND actor_role = 'SUPER_ADMIN' AND resource_id <> actor_id::text
                AND before_code IS NOT NULL AND before_code = 'ACTIVE' AND after_code = 'INACTIVE')
            OR (resource_type = 'HOSPITAL' AND hospital_id IS NOT NULL AND resource_id = hospital_id::text
                AND actor_role = 'SUPER_ADMIN' AND (
                    (action = 'CREATE_HOSPITAL' AND before_code IS NULL AND after_code = 'ACTIVE')
                    OR (action='UPDATE_LOCATION' AND before_code IS NULL AND after_code='LOCATION_CHANGED')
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
                 OR (resource_type='DOCTOR_ASSIGNMENT' AND action='UPDATE_QUALIFICATIONS' AND before_code IS NULL AND after_code='QUALIFICATIONS_CHANGED')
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
