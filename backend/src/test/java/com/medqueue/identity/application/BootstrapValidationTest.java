package com.medqueue.identity.application;

import java.nio.CharBuffer;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BootstrapValidationTest {
    @Test
    void acceptsReportedEmailAndIdentifiesAnInvalidEmail() {
        assertEquals("admin@medqueue.example", BootstrapAdministrator.normalizeEmail("admin@medqueue.example"));
        var error = assertThrows(IllegalArgumentException.class, () -> BootstrapAdministrator.normalizeEmail("invalid"));
        assertEquals("Provide a valid bootstrap email.", error.getMessage());
    }

    @Test
    void appliesInclusivePasswordBoundsToTheRemainingCharBuffer() {
        for (int length : new int[]{12, 128}) {
            BootstrapAdministrator.validatePassword(CharBuffer.wrap(new char[length]));
        }
        for (int length : new int[]{0, 11, 129}) {
            var error = assertThrows(IllegalArgumentException.class,
                    () -> BootstrapAdministrator.validatePassword(CharBuffer.wrap(new char[length])));
            assertEquals("Bootstrap password must contain 12 to 128 characters.", error.getMessage());
        }
    }

    @Test
    void testJvmStartsInUtc() {
        assertEquals(ZoneOffset.UTC, ZoneId.systemDefault().normalized());
    }
}
