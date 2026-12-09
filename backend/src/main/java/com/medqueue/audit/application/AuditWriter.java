package com.medqueue.audit.application;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AuditWriter {
    private final JdbcTemplate jdbc;

    public AuditWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAdministratorBootstrap(UUID accountId) {
        jdbc.update("""
                INSERT INTO audit_event
                    (actor_id, actor_role, action, resource_type, resource_id, after_code, correlation_id)
                VALUES (?, 'SUPER_ADMIN', 'BOOTSTRAP_ADMIN', 'ACCOUNT', ?, 'SUPER_ADMIN', ?)
                """, accountId, accountId.toString(), UUID.randomUUID());
    }
}
