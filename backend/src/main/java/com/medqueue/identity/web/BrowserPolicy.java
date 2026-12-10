package com.medqueue.identity.web;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/** Local HTTP is an explicit loopback-only deployment mode, not a production fallback. */
final class BrowserPolicy {
    private final boolean local;
    private final Set<String> origins;
    private final String cookieName;

    BrowserPolicy(boolean local, String configuredOrigins, String cookieName, boolean secureCookie) {
        this.local = local;
        this.cookieName = cookieName;
        if (local ? secureCookie || !"MEDQUEUE_LOCAL_SESSION".equals(cookieName)
                : !secureCookie || !"__Host-MEDQUEUE_SESSION".equals(cookieName)) {
            throw new IllegalStateException("Invalid browser session cookie policy.");
        }
        origins = Arrays.stream(configuredOrigins.split(",", -1)).map(String::strip).collect(Collectors.toUnmodifiableSet());
        for (String origin : origins) {
            URI uri;
            try { uri = URI.create(origin); }
            catch (IllegalArgumentException ex) { throw new IllegalStateException("Invalid browser origin."); }
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !"".equals(uri.getRawPath())
                    || !(local ? "http".equals(uri.getScheme()) && Set.of("localhost", "127.0.0.1").contains(uri.getHost())
                            : "https".equals(uri.getScheme()))) {
                throw new IllegalStateException("Explicit valid browser origin required.");
            }
        }
    }

    boolean transportAllowed(boolean secure) { return local || secure; }
    boolean originAllowed(String origin, boolean safe) {
        return origin == null ? safe : origins.contains(origin);
    }

    void clearCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(cookieName, "")
                .path("/").httpOnly(true).secure(!local).sameSite("Lax")
                .maxAge(Duration.ZERO).build().toString());
    }
}
