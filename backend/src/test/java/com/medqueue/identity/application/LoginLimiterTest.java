package com.medqueue.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoginLimiterTest {
    static final class MutableClock extends Clock {
        private Instant now = Instant.EPOCH;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
        void advance(long seconds) { now = now.plusSeconds(seconds); }
    }

    @Test void loginLimitSpansSourcesAndExpiresAtBoundary() {
        var clock = new MutableClock();
        var limiter = new LoginLimiter(clock, 100);
        for (int i = 0; i < 5; i++) assertTrue(limiter.allow("same", "ip" + i));
        assertFalse(limiter.allow("same", "different"));
        clock.advance(59);
        assertFalse(limiter.allow("same", "different"));
        clock.advance(1);
        assertTrue(limiter.allow("same", "different"));
    }

    @Test void sourceLimitSpansLoginsAndMemoryIsBounded() {
        var clock = new MutableClock();
        var limiter = new LoginLimiter(clock, 100);
        for (int i = 0; i < 30; i++) assertTrue(limiter.allow("login" + i, "peer"));
        assertFalse(limiter.allow("extra", "peer"));
        var tiny = new LoginLimiter(clock, 1);
        assertTrue(tiny.allow("one", "peer"));
        assertFalse(tiny.allow("two", "peer"));
        assertFalse(tiny.allow("one", "other"));
        clock.advance(60);
        assertTrue(tiny.allow("two", "other"));
    }
}
