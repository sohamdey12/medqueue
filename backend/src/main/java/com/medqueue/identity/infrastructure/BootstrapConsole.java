package com.medqueue.identity.infrastructure;

import com.medqueue.identity.application.BootstrapAdministrator;
import java.io.Console;
import java.nio.CharBuffer;
import java.util.Arrays;
import java.util.function.Predicate;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("bootstrap-admin")
class BootstrapConsole implements ApplicationRunner {
    private final BootstrapAdministrator bootstrap;

    BootstrapConsole(BootstrapAdministrator bootstrap) {
        this.bootstrap = bootstrap;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        Console console = System.console();
        if (console == null) {
            throw new IllegalStateException("Bootstrap requires an interactive private terminal.");
        }
        String email = System.getenv("MEDQUEUE_BOOTSTRAP_EMAIL");
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Set MEDQUEUE_BOOTSTRAP_EMAIL for the one-off bootstrap process.");
        }
        try {
            boolean created = submit(console.readPassword("New administrator password (hidden): "),
                    password -> bootstrap.createFirst(email, password));
            console.printf("%s%n", created ? "Administrator created." : "Administrator already provisioned.");
        } catch (org.springframework.dao.DataAccessException failure) {
            throw new IllegalStateException("Bootstrap database write failed. Check migration and role privileges.");
        }
    }

    static boolean submit(char[] password, Predicate<CharSequence> provision) {
        if (password == null) {
            throw new IllegalStateException("Password entry cancelled.");
        }
        try {
            return provision.test(CharBuffer.wrap(password));
        } finally {
            Arrays.fill(password, '\0');
        }
    }
}
