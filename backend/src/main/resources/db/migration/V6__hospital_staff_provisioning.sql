-- Forward-only provisioning and durable authorization change detection.
-- Existing account INSERT/SELECT, display_name UPDATE and audit INSERT remain unchanged.
ALTER TABLE medqueue.account ADD COLUMN authorization_version bigint NOT NULL DEFAULT 0
    CHECK (authorization_version >= 0);

CREATE FUNCTION medqueue.bump_account_authorization() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF OLD.active IS DISTINCT FROM NEW.active OR OLD.password_hash IS DISTINCT FROM NEW.password_hash THEN
        NEW.authorization_version := OLD.authorization_version + 1;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER account_authorization_version BEFORE UPDATE OF active, password_hash ON medqueue.account
    FOR EACH ROW EXECUTE FUNCTION medqueue.bump_account_authorization();

-- The runtime role cannot write the epoch directly. These owner-defined triggers also protect
-- against revoke/regrant between two HTTP requests, including direct operator fixture changes.
CREATE FUNCTION medqueue.bump_membership_authorization() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD IS NOT DISTINCT FROM NEW THEN RETURN NULL; END IF;
        IF OLD.user_id <> NEW.user_id THEN
            UPDATE medqueue.account SET authorization_version = authorization_version + 1 WHERE id = OLD.user_id;
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN
        UPDATE medqueue.account SET authorization_version = authorization_version + 1 WHERE id = OLD.user_id;
    ELSE
        UPDATE medqueue.account SET authorization_version = authorization_version + 1 WHERE id = NEW.user_id;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER membership_authorization_version AFTER INSERT OR UPDATE OR DELETE ON medqueue.membership
    FOR EACH ROW EXECUTE FUNCTION medqueue.bump_membership_authorization();

CREATE FUNCTION medqueue.bump_hospital_authorization() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    UPDATE medqueue.account a SET authorization_version = a.authorization_version + 1
    WHERE EXISTS (SELECT FROM medqueue.membership m WHERE m.hospital_id = NEW.id AND m.user_id = a.id AND m.active);
    RETURN NULL;
END;
$$;
CREATE TRIGGER hospital_authorization_version AFTER UPDATE OF active ON medqueue.hospital
    FOR EACH ROW WHEN (OLD.active IS DISTINCT FROM NEW.active) EXECUTE FUNCTION medqueue.bump_hospital_authorization();

ALTER TABLE medqueue.audit_event
    DROP CONSTRAINT identity_audit_shape,
    DROP CONSTRAINT audit_event_resource_type_check,
    ADD CONSTRAINT identity_and_provisioning_audit_shape CHECK (
        reason_code IS NULL AND (
            (resource_type = 'ACCOUNT' AND hospital_id IS NULL AND resource_id = actor_id::text AND before_code IS NULL AND (
                (action = 'BOOTSTRAP_ADMIN' AND actor_role = 'SUPER_ADMIN' AND after_code = 'SUPER_ADMIN')
                OR (action = 'REGISTER_PATIENT' AND actor_role = 'PATIENT' AND after_code = 'PATIENT')
                OR (action = 'UPDATE_OWN_PROFILE' AND actor_role IN ('PATIENT','STAFF','SUPER_ADMIN') AND after_code = 'DISPLAY_NAME_CHANGED')
            ))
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

-- The shared transaction lock is the one already used by first-admin bootstrap. All
-- privileged identity writes take it before row locks. This deliberately serializes rare
-- provisioning commands; future platform account deactivation must take the same lock.
-- Functions expose only named operations, not direct hospital/membership table privileges.
CREATE FUNCTION medqueue.provisioning_actor(p_actor uuid, p_hospital uuid, p_platform boolean) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE actor_kind text;
BEGIN
    SELECT a.kind INTO actor_kind FROM medqueue.account a
        WHERE a.id = p_actor AND a.active AND a.password_hash IS NOT NULL FOR UPDATE;
    IF NOT FOUND THEN RETURN 'AUTH_REQUIRED'; END IF;
    IF p_platform THEN
        IF actor_kind = 'SUPER_ADMIN' THEN RETURN 'OK'; END IF;
        RETURN 'FORBIDDEN';
    END IF;
    IF actor_kind <> 'STAFF' OR NOT EXISTS (
        SELECT FROM medqueue.membership m JOIN medqueue.hospital h ON h.id = m.hospital_id
        WHERE m.user_id = p_actor AND m.role = 'HOSPITAL_ADMIN' AND m.active AND h.active
    ) THEN RETURN 'FORBIDDEN'; END IF;
    IF NOT EXISTS (
        SELECT FROM medqueue.membership m JOIN medqueue.hospital h ON h.id = m.hospital_id
        WHERE m.user_id = p_actor AND m.hospital_id = p_hospital AND m.role = 'HOSPITAL_ADMIN' AND m.active AND h.active
    ) THEN RETURN 'NOT_FOUND'; END IF;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION medqueue.provision_hospital(p_actor uuid, p_id uuid, p_create boolean,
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
                -- Scheduling/visits do not exist in Phase 2. Before Phase 3 ships, extend this
                -- guard to refuse deactivation with unresolved visits in the same transaction.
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

CREATE FUNCTION medqueue.provision_membership(p_actor uuid, p_hospital uuid, p_user uuid,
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
        -- A future DOCTOR revocation must also reject unresolved clinical commitments.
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

-- PostgreSQL defaults to PUBLIC EXECUTE; remove it explicitly from every new function.
REVOKE ALL ON FUNCTION medqueue.bump_account_authorization(), medqueue.bump_membership_authorization(),
    medqueue.bump_hospital_authorization(), medqueue.provisioning_actor(uuid,uuid,boolean),
    medqueue.provision_hospital(uuid,uuid,boolean,text,text,boolean),
    medqueue.provision_membership(uuid,uuid,uuid,text,boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION medqueue.provision_hospital(uuid,uuid,boolean,text,text,boolean),
    medqueue.provision_membership(uuid,uuid,uuid,text,boolean) TO medqueue_app;
