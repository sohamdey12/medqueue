-- Only the display_name column is newly writable. V2 already grants account INSERT/SELECT.
GRANT UPDATE (display_name) ON medqueue.account TO medqueue_app;

-- Extend the append-only audit allowlist without weakening the original bootstrap shape.
ALTER TABLE medqueue.audit_event
    DROP CONSTRAINT audit_event_actor_role_check,
    DROP CONSTRAINT audit_event_action_check,
    DROP CONSTRAINT bootstrap_event_shape,
    ADD CONSTRAINT identity_audit_shape CHECK (
        hospital_id IS NULL AND resource_id = actor_id::text AND before_code IS NULL AND reason_code IS NULL
        AND (
            (action = 'BOOTSTRAP_ADMIN' AND actor_role = 'SUPER_ADMIN' AND after_code = 'SUPER_ADMIN')
            OR (action = 'REGISTER_PATIENT' AND actor_role = 'PATIENT' AND after_code = 'PATIENT')
            OR (action = 'UPDATE_OWN_PROFILE' AND actor_role IN ('PATIENT','STAFF','SUPER_ADMIN') AND after_code = 'DISPLAY_NAME_CHANGED')
        )
    );
