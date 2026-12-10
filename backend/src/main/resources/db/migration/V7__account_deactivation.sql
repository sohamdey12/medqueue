-- Preserve all V6 audit shapes; add only the platform lifecycle action.
ALTER TABLE medqueue.audit_event
    DROP CONSTRAINT identity_and_provisioning_audit_shape,
    ADD CONSTRAINT identity_lifecycle_audit_shape CHECK (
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
        )
    );

-- Shared lock serializes every supported privileged identity mutation.
-- Preserve administrators even for inactive hospitals so reactivation cannot strand them.
CREATE FUNCTION medqueue.deactivate_account(p_actor uuid, p_target uuid) RETURNS text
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
    -- Before scheduling ships, reject unresolved clinical commitments here under the same transaction.
    UPDATE medqueue.account SET active = false WHERE id = p_target;
    RETURN 'DEACTIVATED';
END;
$$;
REVOKE ALL ON FUNCTION medqueue.deactivate_account(uuid,uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION medqueue.deactivate_account(uuid,uuid) TO medqueue_app;
