-- Checkpoint 3A: read-only directory projections. No new direct table or write privileges.
CREATE VIEW medqueue.hospital_directory AS
    SELECT id, name, zone_id FROM medqueue.hospital WHERE active;

CREATE VIEW medqueue.hospital_staff_roster AS
    SELECT m.hospital_id, m.user_id, a.display_name, m.role, (m.active AND a.active) AS active
    FROM medqueue.membership m
    JOIN medqueue.hospital h ON h.id = m.hospital_id
    JOIN medqueue.account a ON a.id = m.user_id
    WHERE h.active AND a.kind = 'STAFF';

GRANT SELECT ON medqueue.hospital_directory, medqueue.hospital_staff_roster TO medqueue_app;
