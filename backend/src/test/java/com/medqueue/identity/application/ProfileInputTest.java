package com.medqueue.identity.application;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProfileInputTest {
    @Test void emailUsesExistingCanonicalNormalization() {
        assertEquals("patient@example.test", ProfileInput.email(" Patient@Example.TEST "));
    }

    @Test void emailRejectsMissingMalformedControlAndOversizedInput() {
        for (String email : new String[]{null, "", "no-domain", "a@b", "a b@example.test", "a\u00a0b@example.test", "a" + (char) 0 + "@example.test",
                "a".repeat(250) + "@example.test"}) {
            assertThrows(IllegalArgumentException.class, () -> ProfileInput.email(email));
        }
    }

    @Test void displayNameStripsEdgesAndPreservesInternalUnicode() {
        assertEquals("Asha  Sen", ProfileInput.displayName("  Asha  Sen  "));
        assertEquals("\u09b0\u09bf\u09df\u09be", ProfileInput.displayName("\u09b0\u09bf\u09df\u09be"));
        assertEquals("x".repeat(80), ProfileInput.displayName("x".repeat(80)));
    }

    @Test void displayNameRejectsBlankControlMalformedUnicodeAndOversizedInput() {
        for (String name : new String[]{null, "", "   ", "\u00a0", "a\nb", "a" + (char) 0 + "b", String.valueOf((char) 0xD800), "x".repeat(81)}) {
            assertThrows(IllegalArgumentException.class, () -> ProfileInput.displayName(name));
        }
    }

    @Test void passwordBoundsDoNotTrimWhitespace() {
        assertDoesNotThrow(() -> ProfileInput.password(" " + "x".repeat(10) + " "));
        assertDoesNotThrow(() -> ProfileInput.password("x".repeat(128)));
        for (String password : new String[]{null, "x".repeat(11), "x".repeat(129), "x".repeat(12) + String.valueOf((char) 0xD800)}) {
            assertThrows(IllegalArgumentException.class, () -> ProfileInput.password(password));
        }
    }
}
