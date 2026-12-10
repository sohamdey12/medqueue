package com.medqueue.identity.application;

import java.util.List;

/** Stable, bounded pagination shared by the initial identity directory reads. */
public record DirectoryPage<T>(List<T> items, int page, int size, long total) {
    public DirectoryPage { items = List.copyOf(items); }

    public record Request(int page, int size) {
        public Request {
            if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("Invalid pagination.");
        }
        public long offset() { return (long) page * size; }
    }
}
