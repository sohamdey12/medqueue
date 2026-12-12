package com.medqueue.identity.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The SQL functions own narrow hospital/membership writes; no direct runtime table grants. */
@Repository
public class ProvisioningRepository {
    public record Hospital(UUID id, String name, String zoneId, boolean active) {}
    public record HospitalResult(String code, Hospital hospital) {}
    private final JdbcTemplate jdbc;

    public ProvisioningRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void lockPrivilegedIdentityWrites() {
        // Shared with BootstrapAccounts and future platform account deactivation.
        jdbc.execute("SELECT pg_advisory_xact_lock(73921001)");
    }

    public boolean activeHospital(UUID hospital) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT FROM hospital_directory WHERE id=?)",
                Boolean.class, hospital));
    }

    public HospitalResult hospital(UUID actor, UUID hospital, boolean create, String name, String zone, Boolean active) {
        return jdbc.queryForObject("""
                SELECT code,hospital_id,hospital_name,zone_id,active
                FROM medqueue.provision_hospital(?,?,?,CAST(? AS text),CAST(? AS text),CAST(? AS boolean))
                """, (rs, n) -> {
            UUID id = rs.getObject("hospital_id", UUID.class);
            return new HospitalResult(rs.getString("code"), id == null ? null : new Hospital(id,
                    rs.getString("hospital_name"), rs.getString("zone_id"), rs.getBoolean("active")));
        }, actor, hospital, create, name, zone, active);
    }

    public void setLocation(UUID actor, UUID facility, String location) {
        jdbc.queryForObject("SELECT medqueue.set_facility_location(?,?,?)",Object.class,actor,facility,location);
    }

    public boolean insertStaff(UUID id, String email, String name, String hash) {
        return jdbc.update("""
                INSERT INTO account(id,email,display_name,password_hash,kind)
                VALUES (?,?,?,?,'STAFF') ON CONFLICT (email) DO NOTHING
                """, id, email, name, hash) == 1;
    }

    public String deactivateAccount(UUID actor, UUID target) {
        return jdbc.queryForObject("SELECT medqueue.deactivate_account(?,?)", String.class, actor, target);
    }

    public String membership(UUID actor, UUID hospital, UUID user, String role, boolean revoke) {
        return jdbc.queryForObject("SELECT medqueue.provision_membership(?,?,?,?,?)", String.class,
                actor, hospital, user, role, revoke);
    }
}
