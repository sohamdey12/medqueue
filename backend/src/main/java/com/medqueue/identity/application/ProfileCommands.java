package com.medqueue.identity.application;

import com.medqueue.audit.application.AuditWriter;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import com.medqueue.identity.infrastructure.ProfileAccounts;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ProfileCommands {
    public record Profile(UUID id, String displayName) {}
    public static final class AccountUnavailable extends RuntimeException {}
    public static final class AuthenticationRequired extends RuntimeException {}

    private final ProfileAccounts writes;
    private final BrowserAccounts reads;
    private final PasswordEncoder passwords;
    private final AuditWriter audit;

    public ProfileCommands(ProfileAccounts writes, BrowserAccounts reads, PasswordEncoder passwords, AuditWriter audit) {
        this.writes = writes;
        this.reads = reads;
        this.passwords = passwords;
        this.audit = audit;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Profile registerPatient(String email, String displayName, String password, ProfileAccounts.Details details) {
        email = ProfileInput.email(email);
        displayName = ProfileInput.displayName(displayName);
        ProfileInput.password(password);
        UUID id = UUID.randomUUID();
        // The unique email constraint arbitrates concurrent attempts without a check-then-insert race.
        if (!writes.insertPatient(id, email, displayName, passwords.encode(password))) throw new AccountUnavailable();
        writes.saveDetails(id,details);
        audit.recordPatientRegistration(id);
        return new Profile(id, displayName);
    }

    @Transactional
    public void enrollContact(BrowserAccounts.CurrentAccount actor,String password,ProfileAccounts.Details details) {
        if (!writes.lockActive(actor.id())) throw new AuthenticationRequired();
        var login=reads.byEmail(actor.email()).orElseThrow(AuthenticationRequired::new);
        if (!actor.kind().equals("PATIENT") || login.authorizationVersion()!=actor.authorizationVersion()
                || !passwords.matches(password,login.passwordHash())) throw new AuthenticationRequired();
        if (writes.details(actor.id()).isPresent()) throw new AccountUnavailable();
        writes.saveDetails(actor.id(),details);
    }
    public ProfileAccounts.Details details(UUID patient) { return writes.details(patient).orElse(null); }
    public ProfileAccounts.Recovery recovery(String phone) { return writes.recovery(phone); }
    @Transactional
    public void reset(ProfileAccounts.Recovery r,String phone,String password) {
        ProfileInput.password(password);
        if (r==null || !writes.resetPassword(r,phone,passwords.encode(password))) throw new IllegalArgumentException();
        audit.recordProvisioning(r.patient(),"PATIENT",null,"RESET_PASSWORD","ACCOUNT",r.patient(),null,"PASSWORD_CHANGED",UUID.randomUUID());
    }
    @Transactional
    public void verifyPhone(UUID patient,String phone) {
        if (!writes.verifyPhone(patient,phone)) throw new IllegalArgumentException();
        audit.recordProvisioning(patient,"PATIENT",null,"VERIFY_PHONE","ACCOUNT",patient,null,"VERIFIED",UUID.randomUUID());
    }
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BrowserAccounts.CurrentAccount changeOwnDisplayName(BrowserAccounts.CurrentAccount actor, String displayName) {
        if (actor == null) throw new AuthenticationRequired();
        displayName = ProfileInput.displayName(displayName);
        if (!writes.lockActive(actor.id())) throw new AuthenticationRequired();
        var current = reads.byId(actor.id()).orElseThrow(AuthenticationRequired::new);
        if (!current.active() || !current.passwordBacked() || !current.kind().equals(actor.kind())
                || current.authorizationVersion() != actor.authorizationVersion()
                || !current.memberships().equals(actor.memberships())) throw new AuthenticationRequired();
        // Setting the same value is a successful no-op: no duplicate mutation audit on retry.
        if (current.displayName().equals(displayName)) return current;
        writes.changeDisplayName(actor.id(), displayName);
        audit.recordOwnProfileChange(actor.id(), current.kind());
        return new BrowserAccounts.CurrentAccount(current.id(), current.email(), displayName, current.kind(),
                current.active(), current.passwordBacked(), current.memberships(), current.authorizationVersion());
    }
}
