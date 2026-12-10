package com.medqueue.identity.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ProfileAccounts {
    private final JdbcTemplate jdbc;
    public ProfileAccounts(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean insertPatient(UUID id, String email, String displayName, String hash) {
        return jdbc.update("""
                INSERT INTO account(id,email,display_name,password_hash,kind)
                VALUES (?,?,?,?,'PATIENT') ON CONFLICT (email) DO NOTHING
                """, id, email, displayName, hash) == 1;
    }

    /** Serialize own-profile updates with account deactivation and other account-row writers. */
    public boolean lockActive(UUID id) {
        return !jdbc.query("SELECT id FROM account WHERE id=? AND active AND password_hash IS NOT NULL FOR UPDATE",
                (rs, row) -> rs.getObject("id", UUID.class), id).isEmpty();
    }

    public void changeDisplayName(UUID id, String name) {
        if (jdbc.update("UPDATE account SET display_name=? WHERE id=? AND active AND password_hash IS NOT NULL",
                name, id) != 1) throw new IllegalStateException("Locked account unavailable.");
    }
}
