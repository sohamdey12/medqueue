package com.medqueue.identity.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class BootstrapAccounts {
    private final JdbcTemplate jdbc;

    public BootstrapAccounts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean administratorExistsUnderLock() {
        // Shared with future platform deactivation, held through the caller's transaction.
        jdbc.execute("SELECT pg_advisory_xact_lock(73921001)");
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM account WHERE kind = 'SUPER_ADMIN')", Boolean.class));
    }

    public boolean insertFirst(UUID id, String email, String passwordHash) {
        return jdbc.update("""
                INSERT INTO account (id, email, display_name, password_hash, kind)
                VALUES (?, ?, 'Platform administrator', ?, 'SUPER_ADMIN') ON CONFLICT (email) DO NOTHING
                """, id, email, passwordHash) == 1;
    }
}
