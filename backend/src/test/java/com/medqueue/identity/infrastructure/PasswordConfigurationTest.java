package com.medqueue.identity.infrastructure;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordConfigurationTest {
    @Test
    void versionedHashesUseIndependentSaltsAndVerifyOnlyTheOriginalPassword() {
        var encoder = new PasswordConfiguration().passwordEncoder();
        String secret = UUID.randomUUID().toString();
        String first = encoder.encode(secret);
        assertTrue(first.startsWith("{pbkdf2-sha256-v1}"));
        assertFalse(first.equals(encoder.encode(secret)));
        assertTrue(encoder.matches(secret, first));
        assertFalse(encoder.matches(UUID.randomUUID().toString(), first));
    }
}
