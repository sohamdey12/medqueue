package com.medqueue.identity.application;

import com.medqueue.identity.infrastructure.BrowserAccounts;
import com.medqueue.identity.infrastructure.IdentityDirectory;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class IdentityDirectoryService {
    private final BrowserAccounts accounts;
    private final IdentityDirectory directory;

    public IdentityDirectoryService(BrowserAccounts accounts, IdentityDirectory directory) {
        this.accounts = accounts;
        this.directory = directory;
    }

    public static final class Denied extends RuntimeException {
        private final TenantAccess.Decision decision;
        Denied(TenantAccess.Decision decision) { super(decision.name()); this.decision = decision; }
        public TenantAccess.Decision decision() { return decision; }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DirectoryPage<IdentityDirectory.Hospital> hospitals(DirectoryPage.Request page, String search) {
        String term = search == null ? "" : search.strip();
        if (term.length() > 100) throw new IllegalArgumentException();
        return directory.hospitals(page, term);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DirectoryPage<IdentityDirectory.Staff> staff(BrowserAccounts.CurrentAccount sessionAccount, UUID hospital,
                                                        String role, DirectoryPage.Request page) {
        if (sessionAccount == null) throw new Denied(TenantAccess.Decision.AUTH_REQUIRED);
        if (role != null) TenantAccess.Role.valueOf(role);
        // Re-read identity, authorization, count and page in one database snapshot. Do not use a
        // request header or cached grant as permission. A read begun before revocation may finish;
        // later reads cannot use the revoked grant. Write commands will need explicit locking.
        var current = accounts.byId(sessionAccount.id()).filter(BrowserAccounts.CurrentAccount::active).orElse(null);
        if (current == null || !current.passwordBacked() || current.authorizationVersion() != sessionAccount.authorizationVersion()
                || !current.memberships().equals(sessionAccount.memberships())) {
            throw new Denied(TenantAccess.Decision.AUTH_REQUIRED);
        }
        var activeGrants = current.memberships().stream()
                .map(m -> new TenantAccess.Grant(m.hospitalId(), TenantAccess.Role.valueOf(m.role()))).toList();
        var decision = TenantAccess.hospitalRole(true, current.kind(), activeGrants, TenantAccess.Role.HOSPITAL_ADMIN, hospital);
        if (decision != TenantAccess.Decision.ALLOW) throw new Denied(decision);
        return directory.staff(hospital, role, page);
    }
}
