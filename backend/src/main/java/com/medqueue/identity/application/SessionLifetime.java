package com.medqueue.identity.application;

import java.time.Duration;
import java.time.Instant;

/** Logical activity is independent of the servlet container's access timestamp. */
public final class SessionLifetime {
    private static final Duration IDLE = Duration.ofMinutes(30);
    private static final Duration ABSOLUTE = Duration.ofHours(8);
    private final Instant started;
    private Instant lastActivity;
    private boolean closed;

    public SessionLifetime(Instant started) {
        this.started = started;
        this.lastActivity = started;
    }

    public synchronized boolean validAt(Instant now) {
        if (closed || now.isBefore(started) || !now.isBefore(started.plus(ABSOLUTE))
                || !now.isBefore(lastActivity.plus(IDLE))) {
            closed = true;
        }
        return !closed;
    }

    public synchronized void activityAt(Instant now) {
        if (validAt(now) && now.isAfter(lastActivity)) lastActivity = now;
    }

    public synchronized void close() { closed = true; }
}
