package com.medqueue.identity.web;

import com.medqueue.identity.application.BrowserAuthentication.Identity;
import com.medqueue.identity.application.SessionLifetime;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.io.IOException;
import java.time.Clock;
import java.util.Collections;
import java.util.Set;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Before CSRF/authorization: validate transport, logical lifetime and current account. */
final class BrowserSessionFilter extends OncePerRequestFilter {
    static final String LIFETIME = BrowserSessionFilter.class.getName() + ".lifetime";
    static final String GRANTS = BrowserSessionFilter.class.getName() + ".grants";
    static final String ACCOUNT = BrowserSessionFilter.class.getName() + ".account";
    private final BrowserPolicy policy;
    private final BrowserProblems problems;
    private final BrowserAccounts accounts;
    private final Clock clock;

    BrowserSessionFilter(BrowserPolicy policy, BrowserProblems problems, BrowserAccounts accounts, Clock clock) {
        this.policy = policy;
        this.problems = problems;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + "/api/");
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                              FilterChain chain) throws IOException, ServletException {
        response.setHeader("Cache-Control", "no-store");
        boolean safe = Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(request.getMethod());
        var origins = Collections.list(request.getHeaders("Origin"));
        if (!policy.transportAllowed(request.isSecure())) {
            problems.write(request, response, 403, "FORBIDDEN", "HTTPS required.");
            return;
        }
        if (origins.size() > 1 || !policy.originAllowed(origins.isEmpty() ? null : origins.getFirst(), safe)
                || "cross-site".equalsIgnoreCase(request.getHeader("Sec-Fetch-Site"))) {
            problems.write(request, response, 403, "FORBIDDEN", "Origin not permitted.");
            return;
        }

        // Identity endpoints accept no query parameters; credentials/tokens never belong in URLs.
        if (request.getQueryString() != null && (request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/auth/")
                || request.getRequestURI().equals(request.getContextPath() + "/api/v1/me"))) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Query parameters not supported.");
            return;
        }
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Identity identity) {
            HttpSession session = request.getSession(false);
            SessionLifetime lifetime = null;
            try {
                if (session != null && session.getAttribute(LIFETIME) instanceof SessionLifetime state) lifetime = state;
                if (lifetime == null || !lifetime.validAt(clock.instant())) {
                    expire(request, response, lifetime);
                    return;
                }
                var current = accounts.byId(identity.id()).filter(BrowserAccounts.CurrentAccount::active).orElse(null);
                if (current == null || !current.passwordBacked()
                        || current.authorizationVersion() != identity.authorizationVersion()
                        || !current.memberships().equals(session.getAttribute(GRANTS))) {
                    expire(request, response, lifetime);
                    return;
                }
                request.setAttribute(ACCOUNT, current);
            } catch (DataAccessException unavailable) {
                problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Identity service unavailable.");
                return;
            } catch (IllegalStateException concurrentInvalidation) {
                expire(request, response, lifetime);
                return;
            }
            // A concurrent logout or expiry may have closed this state during the lookup.
            if (!lifetime.validAt(clock.instant())) {
                expire(request, response, lifetime);
                return;
            }
            chain.doFilter(request, response);
            // Polling /me and token retrieval never renew the logical idle deadline.
            // Only an explicitly user-triggered, successful /me read can renew it in this checkpoint.
            if ("GET".equals(request.getMethod()) && request.getRequestURI().equals(request.getContextPath() + "/api/v1/me")
                    && "user".equals(request.getHeader("X-MedQueue-Activity")) && response.getStatus() < 400) {
                lifetime.activityAt(clock.instant());
            }
            return;
        }
        chain.doFilter(request, response);
    }

    private void expire(HttpServletRequest request, HttpServletResponse response, SessionLifetime lifetime)
            throws IOException {
        if (lifetime != null) lifetime.close();
        HttpSession session = request.getSession(false);
        if (session != null) {
            try { session.invalidate(); } catch (IllegalStateException alreadyInvalidated) { /* concurrent logout */ }
        }
        SecurityContextHolder.clearContext();
        policy.clearCookie(response);
        problems.write(request, response, 401, "AUTH_REQUIRED", "Authentication required.");
    }
}
