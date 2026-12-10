-- Read-only projection for the authenticated Self DTO and grant-change detection.
-- V1/V2 remain immutable; no membership or hospital write privilege is added.
CREATE VIEW medqueue.active_identity_membership AS
    SELECT m.user_id, m.hospital_id, m.role
    FROM medqueue.membership m
    JOIN medqueue.hospital h ON h.id = m.hospital_id
    WHERE m.active AND h.active;
GRANT SELECT ON medqueue.active_identity_membership TO medqueue_app;
