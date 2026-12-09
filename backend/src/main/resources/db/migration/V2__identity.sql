CREATE TABLE account (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email text NOT NULL CHECK (length(email) BETWEEN 3 AND 254 AND email = lower(btrim(email))),
    display_name varchar(80) NOT NULL CHECK (btrim(display_name) <> ''),
    password_hash text CHECK (password_hash IS NULL OR btrim(password_hash) <> ''),
    kind text NOT NULL CHECK (kind IN ('PATIENT', 'STAFF', 'SUPER_ADMIN')),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT login_password_required CHECK (password_hash IS NOT NULL OR kind = 'PATIENT'),
    CONSTRAINT email_unique UNIQUE (email)
);

CREATE TABLE hospital (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name varchar(120) NOT NULL CHECK (name = btrim(name) AND name <> ''),
    zone_id text NOT NULL CHECK (btrim(zone_id) <> ''),
    active boolean NOT NULL DEFAULT true
);
CREATE UNIQUE INDEX hospital_name_unique ON hospital (lower(name));

CREATE TABLE membership (
    hospital_id uuid NOT NULL REFERENCES hospital,
    user_id uuid NOT NULL REFERENCES account,
    role text NOT NULL CHECK (role IN ('DOCTOR', 'RECEPTIONIST', 'CLINICAL_STAFF', 'HOSPITAL_ADMIN')),
    active boolean NOT NULL DEFAULT true,
    PRIMARY KEY (hospital_id, user_id, role)
);
CREATE INDEX membership_active_user ON membership (user_id, hospital_id) WHERE active;

CREATE FUNCTION medqueue.require_staff_member() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT FROM medqueue.account WHERE id = NEW.user_id AND kind = 'STAFF') THEN
        RAISE EXCEPTION 'Membership requires a staff account' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER membership_staff BEFORE INSERT OR UPDATE OF user_id ON membership
    FOR EACH ROW EXECUTE FUNCTION medqueue.require_staff_member();

CREATE FUNCTION medqueue.reject_kind_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Account kind is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER account_kind_immutable BEFORE UPDATE OF kind ON account
    FOR EACH ROW WHEN (OLD.kind IS DISTINCT FROM NEW.kind) EXECUTE FUNCTION medqueue.reject_kind_change();

CREATE TABLE audit_event (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id uuid NOT NULL REFERENCES account,
    actor_role text NOT NULL CHECK (actor_role = 'SUPER_ADMIN'),
    hospital_id uuid REFERENCES hospital,
    action text NOT NULL CHECK (action = 'BOOTSTRAP_ADMIN'),
    resource_type text NOT NULL CHECK (resource_type = 'ACCOUNT'),
    resource_id text NOT NULL,
    before_code text,
    after_code text NOT NULL,
    reason_code text,
    correlation_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT bootstrap_event_shape CHECK (
        hospital_id IS NULL AND resource_id = actor_id::text AND before_code IS NULL
        AND after_code = 'SUPER_ADMIN' AND reason_code IS NULL
    )
);

-- Add privileges for grant management when the authorized commands ship.
GRANT SELECT, INSERT ON account TO medqueue_app;
GRANT INSERT ON audit_event TO medqueue_app;
