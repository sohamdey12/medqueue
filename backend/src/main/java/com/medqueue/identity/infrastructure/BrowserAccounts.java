package com.medqueue.identity.infrastructure;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

/** Read-only identity and authorization version queries. */
public class BrowserAccounts {
    public record LoginAccount(UUID id, boolean active, String passwordHash, long authorizationVersion) {
        @Override public String toString() { return "LoginAccount[redacted]"; }
    }
    public record Membership(UUID hospitalId, String role) {}
    public record CurrentAccount(UUID id, String email, String displayName, String kind,
                                 boolean active, boolean passwordBacked, List<Membership> memberships, long authorizationVersion) {}

    private final JdbcTemplate jdbc;
    public BrowserAccounts(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<LoginAccount> byEmail(String email) {
        return jdbc.query("SELECT id,active,password_hash,authorization_version FROM account WHERE email = ?",
                (rs, row) -> new LoginAccount(rs.getObject("id", UUID.class), rs.getBoolean("active"),
                        rs.getString("password_hash"), rs.getLong("authorization_version")), email).stream().findFirst();
    }

    public Optional<CurrentAccount> byId(UUID id) {
        // One statement gives the current account and its grants from one database snapshot.
        // Do not retrieve password hashes on ordinary authenticated requests.
        return jdbc.query("""
                SELECT a.id,a.email,a.display_name,a.kind,a.active,a.password_hash IS NOT NULL AS password_backed,
                       a.authorization_version,m.hospital_id,m.role
                FROM account a LEFT JOIN active_identity_membership m ON m.user_id = a.id
                WHERE a.id = ? ORDER BY m.hospital_id,m.role
                """, (ResultSetExtractor<Optional<CurrentAccount>>) rs -> {
            if (!rs.next()) return Optional.empty();
            UUID accountId = rs.getObject("id", UUID.class);
            String email = rs.getString("email"), displayName = rs.getString("display_name"), kind = rs.getString("kind");
            boolean active = rs.getBoolean("active"), passwordBacked = rs.getBoolean("password_backed");
            long authorizationVersion = rs.getLong("authorization_version");
            List<Membership> grants = new ArrayList<>();
            do {
                UUID hospital = rs.getObject("hospital_id", UUID.class);
                if (hospital != null) grants.add(new Membership(hospital, rs.getString("role")));
            } while (rs.next());
            return Optional.of(new CurrentAccount(accountId, email, displayName, kind, active, passwordBacked, List.copyOf(grants), authorizationVersion));
        }, id);
    }
}
