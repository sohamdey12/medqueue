package com.medqueue.identity.application;

import com.medqueue.audit.application.AuditWriter;
import com.medqueue.identity.infrastructure.BootstrapAccounts;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BootstrapAdministrator {
    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
    private final BootstrapAccounts accounts;
    private final AuditWriter audit;
    private final PasswordEncoder passwords;

    public BootstrapAdministrator(BootstrapAccounts accounts, AuditWriter audit, PasswordEncoder passwords) {
        this.accounts = accounts;
        this.audit = audit;
        this.passwords = passwords;
    }

    @Transactional
    public boolean createFirst(String email, CharSequence password) {
        String normalized = normalizeEmail(email);
        validatePassword(password);
        if (accounts.administratorExistsUnderLock()) {
            return false;
        }
        UUID id = UUID.randomUUID();
        if (!accounts.insertFirst(id, normalized, passwords.encode(password))) {
            throw new IllegalStateException("Bootstrap email is unavailable.");
        }
        audit.recordAdministratorBootstrap(id);
        return true;
    }

    static String normalizeEmail(String email) {
        String normalized = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > 254 || !EMAIL.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Provide a valid bootstrap email.");
        }
        return normalized;
    }

    static void validatePassword(CharSequence password) {
        if (password == null || password.length() < 12 || password.length() > 128) {
            throw new IllegalArgumentException("Bootstrap password must contain 12 to 128 characters.");
        }
    }
}
