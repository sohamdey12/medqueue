package com.medqueue.identity.application;

import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;

/** One password check on both the known and unknown-account paths. */
public final class BrowserAuthentication implements AuthenticationProvider {
    public record Identity(UUID id, long authorizationVersion) implements Principal {
        @Override public String getName() { return id.toString(); }
    }

    private final BrowserAccounts accounts;
    private final PasswordEncoder passwords;
    private final String dummyHash;

    public BrowserAuthentication(BrowserAccounts accounts, PasswordEncoder passwords) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Override public Authentication authenticate(Authentication request) {
        if (!(request.getCredentials() instanceof String password) || password.isEmpty() || password.length() > 128) {
            throw new BadCredentialsException("Invalid credentials.");
        }
        final String email;
        try { email = BootstrapAdministrator.normalizeEmail(request.getName()); }
        catch (IllegalArgumentException invalid) { throw new BadCredentialsException("Invalid credentials."); }
        var account = accounts.byEmail(email).orElse(null);
        String hash = account == null || account.passwordHash() == null ? dummyHash : account.passwordHash();
        boolean matches;
        try { matches = passwords.matches(password, hash); }
        catch (IllegalArgumentException invalidStoredEncoding) {
            // A damaged or unsupported encoding must not expose an account through a different error.
            passwords.matches(password, dummyHash);
            matches = false;
        }
        if (!matches || account == null || !account.active() || account.passwordHash() == null) {
            throw new BadCredentialsException("Invalid credentials.");
        }
        // Carry only the verified UUID and nonsecret version from the credential read.
        // The controller rechecks that version before establishing an authenticated session.
        return UsernamePasswordAuthenticationToken.authenticated(new Identity(account.id(), account.authorizationVersion()), null, List.of());
    }

    @Override public boolean supports(Class<?> type) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
    }
}
