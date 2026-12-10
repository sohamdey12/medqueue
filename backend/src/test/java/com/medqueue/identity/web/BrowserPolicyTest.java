package com.medqueue.identity.web;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BrowserPolicyTest {
    @Test void localModeOnlyAcceptsExactLoopbackOrigins() {
        var policy = new BrowserPolicy(true, "http://127.0.0.1:18080,http://localhost:8080", "MEDQUEUE_LOCAL_SESSION", false);
        assertTrue(policy.transportAllowed(false));
        assertTrue(policy.originAllowed("http://127.0.0.1:18080", false));
        assertFalse(policy.originAllowed("http://127.0.0.1:8080", false));
        assertFalse(policy.originAllowed("http://localhost:8080.evil.example", false));
        assertFalse(policy.originAllowed(null, false));
        assertTrue(policy.originAllowed(null, true));
        assertThrows(IllegalStateException.class, () -> new BrowserPolicy(true, "http://example.test", "MEDQUEUE_LOCAL_SESSION", false));
    }

    @Test void productionModeFailsClosedWithoutHttpsOriginAndSecureCookie() {
        var policy = new BrowserPolicy(false, "https://medqueue.example", "__Host-MEDQUEUE_SESSION", true);
        assertFalse(policy.transportAllowed(false));
        assertTrue(policy.transportAllowed(true));
        assertFalse(policy.originAllowed("http://medqueue.example", false));
        assertTrue(policy.originAllowed("https://medqueue.example", false));
        assertThrows(IllegalStateException.class, () -> new BrowserPolicy(false, "", "__Host-MEDQUEUE_SESSION", true));
        assertThrows(IllegalStateException.class, () -> new BrowserPolicy(false, "https://medqueue.example", "__Host-MEDQUEUE_SESSION", false));
        assertThrows(IllegalStateException.class, () -> new BrowserPolicy(false, "https://medqueue.example/path", "__Host-MEDQUEUE_SESSION", true));
    }
}
