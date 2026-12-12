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
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPatientRegistration(UUID accountId) {
        jdbc.update("""
                INSERT INTO audit_event
                    (actor_id, actor_role, action, resource_type, resource_id, after_code, correlation_id)
                VALUES (?, 'PATIENT', 'REGISTER_PATIENT', 'ACCOUNT', ?, 'PATIENT', ?)
                """, accountId, accountId.toString(), UUID.randomUUID());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordOwnProfileChange(UUID accountId, String accountKind) {
        jdbc.update("""
                INSERT INTO audit_event
                    (actor_id, actor_role, action, resource_type, resource_id, after_code, correlation_id)
                VALUES (?, ?, 'UPDATE_OWN_PROFILE', 'ACCOUNT', ?, 'DISPLAY_NAME_CHANGED', ?)
                """, accountId, accountKind, accountId.toString(), UUID.randomUUID());
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordProvisioning(UUID actorId, String effectiveRole, UUID hospital, String action,
                                   String resourceType, UUID resource, String before, String after, UUID correlation) {
        jdbc.update("""
                INSERT INTO audit_event (actor_id, actor_role, hospital_id, action, resource_type,
                    resource_id, before_code, after_code, correlation_id)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, actorId, effectiveRole, hospital, action, resourceType, resource.toString(), before, after, correlation);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSlotChange(UUID actor, String role, UUID hospital, UUID session, int slot, boolean blocked) {
        jdbc.update("""
                INSERT INTO audit_event(actor_id,actor_role,hospital_id,action,resource_type,resource_id,before_code,after_code,correlation_id)
                VALUES (?,?,?,'SET_SLOT_BLOCKED','SLOT',?,?,?,?)
                """, actor, role, hospital, session + ":" + slot, blocked ? "AVAILABLE" : "BLOCKED", blocked ? "BLOCKED" : "AVAILABLE", UUID.randomUUID());
    }
}
