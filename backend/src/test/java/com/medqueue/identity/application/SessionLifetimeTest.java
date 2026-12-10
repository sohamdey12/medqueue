package com.medqueue.identity.application;

import java.time.Instant;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionLifetimeTest {
    private static final Instant START = Instant.parse("2026-12-10T00:00:00Z");

    @Test void pollingDoesNotExtendIdleDeadline() {
        var state = new SessionLifetime(START);
        assertTrue(state.validAt(START.plusSeconds(1799)));
        assertFalse(state.validAt(START.plusSeconds(1800)));
        state.activityAt(START.plusSeconds(1801));
        assertFalse(state.validAt(START.plusSeconds(1802)));
    }

    @Test void explicitActivityCannotExtendAbsoluteDeadline() {
        var state = new SessionLifetime(START);
        for (int minute = 20; minute < 480; minute += 20) {
            Instant now = START.plus(Duration.ofMinutes(minute));
            assertTrue(state.validAt(now));
            state.activityAt(now);
        }
        assertTrue(state.validAt(START.plusSeconds(8 * 3600 - 1)));
        assertFalse(state.validAt(START.plus(Duration.ofHours(8))));
    }

    @Test void closingOrBackwardClockFailsClosed() {
        var state = new SessionLifetime(START);
        state.close();
        assertFalse(state.validAt(START));
        assertFalse(new SessionLifetime(START).validAt(START.minusSeconds(1)));
    }
}
