package com.medqueue.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** Bounded, process-local fixed windows. All attempts consume capacity, including successful ones. */
public final class LoginLimiter {
    private record Bucket(Instant expires, int count) {}
    private final Clock clock;
    private final int capacity;
    private final Map<String, Bucket> logins = new HashMap<>();
    private final Map<String, Bucket> sources = new HashMap<>();

    public LoginLimiter(Clock clock, int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Capacity must be positive.");
        this.clock = clock;
        this.capacity = capacity;
    }

    public synchronized boolean allow(String login, String source) {
        Instant now = clock.instant();
        logins.values().removeIf(b -> !now.isBefore(b.expires()));
        sources.values().removeIf(b -> !now.isBefore(b.expires()));
        // Charge source even when the login bucket is already blocked.
        if (!consume(sources, source, 30, now)) return false;
        return consume(logins, login, 5, now);
    }

    private boolean consume(Map<String, Bucket> buckets, String key, int limit, Instant now) {
        Bucket old = buckets.get(key);
        if (old == null) {
            if (buckets.size() >= capacity) return false;
            buckets.put(key, new Bucket(now.plusSeconds(60), 1));
            return true;
        }
        if (old.count() >= limit) return false;
        buckets.put(key, new Bucket(old.expires(), old.count() + 1));
        return true;
    }
}
