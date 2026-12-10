package com.medqueue.identity.infrastructure;

import com.medqueue.identity.application.DirectoryPage;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Narrow projections only; the caller owns the authorization and consistent read transaction. */
@Repository
public class IdentityDirectory {
    public record Hospital(UUID id, String name, String zoneId) {}
    public record Staff(UUID userId, String displayName, String role, boolean active) {}
    private final JdbcTemplate jdbc;

    public IdentityDirectory(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public DirectoryPage<Hospital> hospitals(DirectoryPage.Request page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM hospital_directory", Long.class);
        var items = jdbc.query("""
                SELECT id,name,zone_id FROM hospital_directory
                ORDER BY lower(name),id LIMIT ? OFFSET ?
                """, (rs, n) -> new Hospital(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("zone_id")), page.size(), page.offset());
        return new DirectoryPage<>(items, page.page(), page.size(), total);
    }

    public DirectoryPage<Staff> staff(UUID hospital, String role, DirectoryPage.Request page) {
        // The hospital predicate applies to both total and results; no caller-controlled SQL fragments.
        String predicate = " WHERE hospital_id = ? AND (CAST(? AS text) IS NULL OR role = ?)";
        long total = jdbc.queryForObject("SELECT count(*) FROM hospital_staff_roster" + predicate,
                Long.class, hospital, role, role);
        var items = jdbc.query("""
                SELECT user_id,display_name,role,active FROM hospital_staff_roster
                """ + predicate + " ORDER BY lower(display_name),user_id,role LIMIT ? OFFSET ?",
                (rs, n) -> new Staff(rs.getObject("user_id", UUID.class), rs.getString("display_name"),
                        rs.getString("role"), rs.getBoolean("active")), hospital, role, role, page.size(), page.offset());
        return new DirectoryPage<>(items, page.page(), page.size(), total);
    }
}
