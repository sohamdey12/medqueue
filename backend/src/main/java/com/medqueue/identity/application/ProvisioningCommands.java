package com.medqueue.identity.application;

import com.medqueue.audit.application.AuditWriter;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import com.medqueue.identity.infrastructure.ProfileAccounts;
import com.medqueue.identity.infrastructure.ProvisioningRepository;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ProvisioningCommands {
    public record AccountState(UUID id, boolean active) {}
    public record Grant(UUID hospitalId, UUID userId, String role, boolean active) {}
    public static final class Rejected extends RuntimeException {
        private final String code;
        public Rejected(String code) { super(code); this.code = code; }
        public String code() { return code; }
    }

    private final ProvisioningRepository writes;
    private final ProfileAccounts accountLocks;
    private final BrowserAccounts accounts;
    private final PasswordEncoder passwords;
    private final AuditWriter audit;

    public ProvisioningCommands(ProvisioningRepository writes, ProfileAccounts accountLocks,
                                BrowserAccounts accounts, PasswordEncoder passwords, AuditWriter audit) {
        this.writes = writes;
        this.accountLocks = accountLocks;
        this.accounts = accounts;
        this.passwords = passwords;
        this.audit = audit;
    }

    /** Lock before re-reading the session snapshot and checking actual persisted grants. */
    private BrowserAccounts.CurrentAccount authorize(BrowserAccounts.CurrentAccount session, boolean platform, UUID hospital) {
        if (session == null) throw new Rejected("AUTH_REQUIRED");
        writes.lockPrivilegedIdentityWrites();
        if (!accountLocks.lockActive(session.id())) throw new Rejected("AUTH_REQUIRED");
        var current = accounts.byId(session.id()).orElseThrow(() -> new Rejected("AUTH_REQUIRED"));
        if (!current.active() || !current.passwordBacked() || !current.kind().equals(session.kind())
                || current.authorizationVersion() != session.authorizationVersion()
                || !current.memberships().equals(session.memberships())) throw new Rejected("AUTH_REQUIRED");
        if (platform) {
            if (!"SUPER_ADMIN".equals(current.kind())) throw new Rejected("FORBIDDEN");
        } else {
            var grants = current.memberships().stream().map(m -> new TenantAccess.Grant(m.hospitalId(),
                    TenantAccess.Role.valueOf(m.role()))).toList();
            var decision = TenantAccess.hospitalRole(true, current.kind(), grants, TenantAccess.Role.HOSPITAL_ADMIN, hospital);
            if (decision != TenantAccess.Decision.ALLOW) throw new Rejected(decision.name());
        }
        return current;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProvisioningRepository.Hospital createHospital(BrowserAccounts.CurrentAccount session, String name, String zone, String location) {
        name = ProvisioningInput.hospitalName(name);
        zone = ProvisioningInput.zone(zone);
        var actor = authorize(session, true, null);
        UUID id = UUID.randomUUID();
        var result = writes.hospital(actor.id(), id, true, name, zone, null);
        if (!"CREATED".equals(result.code())) throw new Rejected(result.code());
        if (location != null) {
            writes.setLocation(actor.id(),id,location(location));
        }
        audit.recordProvisioning(actor.id(), "SUPER_ADMIN", id, "CREATE_HOSPITAL", "HOSPITAL", id,
                null, "ACTIVE", UUID.randomUUID());
        return result.hospital();
    }

    private static String location(String value) {
        if (value.isBlank() || value.length()>160 || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
        return value.strip();
    }
    @Transactional
    public void updateLocation(BrowserAccounts.CurrentAccount session,UUID facility,String value) {
        var actor=authorize(session,true,facility);
        if (!writes.activeHospital(facility)) throw new Rejected("NOT_FOUND");
        writes.setLocation(actor.id(),facility,location(value));
        audit.recordProvisioning(actor.id(),"SUPER_ADMIN",facility,"UPDATE_LOCATION","HOSPITAL",facility,null,"LOCATION_CHANGED",UUID.randomUUID());
    }
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProvisioningRepository.Hospital changeHospital(BrowserAccounts.CurrentAccount session, UUID id, String name, Boolean active) {
        if ((name == null) == (active == null)) throw new IllegalArgumentException("Exactly one field required.");
        if (name != null) name = ProvisioningInput.hospitalName(name);
        var actor = authorize(session, true, id);
        var result = writes.hospital(actor.id(), id, false, name, null, active);
        String action;
        String before = null;
        String after;
        switch (result.code()) {
            case "UNCHANGED" -> { return result.hospital(); }
            case "RENAMED" -> { action = "RENAME_HOSPITAL"; after = "NAME_CHANGED"; }
            case "ACTIVATED" -> { action = "SET_HOSPITAL_ACTIVE"; before = "INACTIVE"; after = "ACTIVE"; }
            case "DEACTIVATED" -> { action = "SET_HOSPITAL_ACTIVE"; before = "ACTIVE"; after = "INACTIVE"; }
            default -> throw new Rejected(result.code());
        }
        audit.recordProvisioning(actor.id(), "SUPER_ADMIN", id, action, "HOSPITAL", id, before, after, UUID.randomUUID());
        return result.hospital();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Grant grant(BrowserAccounts.CurrentAccount session, UUID hospital, TenantAccess.Role role,
                       ProvisioningInput.StaffInput input) {
        boolean platform = role == TenantAccess.Role.HOSPITAL_ADMIN;
        var actor = authorize(session, platform, hospital);
        if (!writes.activeHospital(hospital)) throw new Rejected("NOT_FOUND");
        UUID user = input.existingId();
        boolean create = user == null;
        if (create) {
            user = UUID.randomUUID();
            if (!writes.insertStaff(user, input.email(), input.displayName(), passwords.encode(input.initialPassword()))) {
                throw new Rejected("ACCOUNT_UNAVAILABLE");
            }
        }
        String outcome = writes.membership(actor.id(), hospital, user, role.name(), false);
        if (!"CREATED".equals(outcome) && !"REACTIVATED".equals(outcome)) throw new Rejected(outcome);
        String effectiveRole = platform ? "SUPER_ADMIN" : "HOSPITAL_ADMIN";
        UUID correlation = UUID.randomUUID();
        if (create) audit.recordProvisioning(actor.id(), effectiveRole, hospital, "CREATE_STAFF", "ACCOUNT", user,
                null, "STAFF", correlation);
        audit.recordProvisioning(actor.id(), effectiveRole, hospital, "GRANT_ROLE", "MEMBERSHIP", user,
                "REACTIVATED".equals(outcome) ? "REVOKED" : null, role.name(), correlation);
        return new Grant(hospital, user, role.name(), true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AccountState deactivateAccount(BrowserAccounts.CurrentAccount session, UUID target) {
        var actor = authorize(session, true, null);
        String outcome = writes.deactivateAccount(actor.id(), target);
        if ("DEACTIVATED".equals(outcome)) {
            audit.recordProvisioning(actor.id(), "SUPER_ADMIN", null, "DEACTIVATE_ACCOUNT", "ACCOUNT", target,
                    "ACTIVE", "INACTIVE", UUID.randomUUID());
        } else if (!"UNCHANGED".equals(outcome)) throw new Rejected(outcome);
        return new AccountState(target, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void revoke(BrowserAccounts.CurrentAccount session, UUID hospital, UUID user, TenantAccess.Role role) {
        boolean platform = role == TenantAccess.Role.HOSPITAL_ADMIN;
        var actor = authorize(session, platform, hospital);
        String outcome = writes.membership(actor.id(), hospital, user, role.name(), true);
        if ("UNCHANGED".equals(outcome)) return;
        if (!"REVOKED".equals(outcome)) throw new Rejected(outcome);
        audit.recordProvisioning(actor.id(), platform ? "SUPER_ADMIN" : "HOSPITAL_ADMIN", hospital,
                "REVOKE_ROLE", "MEMBERSHIP", user, role.name(), "REVOKED", UUID.randomUUID());
    }
}
