package com.medqueue.identity.web;

import com.medqueue.identity.application.BrowserAuthentication.Identity;
import com.medqueue.identity.application.LoginLimiter;
import com.medqueue.identity.application.SessionLifetime;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class BrowserAuthController {
    private static final int MAX_BODY_BYTES = 4096;
    private static final JsonMapper LOGIN_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    record Self(UUID id, String displayName, String email, String kind, List<BrowserAccounts.Membership> memberships) {}

    private final AuthenticationManager manager;
    private final BrowserAccounts accounts;
    private final LoginLimiter limiter;
    private final Clock clock;
    private final BrowserPolicy policy;
    private final BrowserProblems problems;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository csrf;

    BrowserAuthController(AuthenticationManager manager, BrowserAccounts accounts, LoginLimiter limiter, Clock clock,
            BrowserPolicy policy, BrowserProblems problems, HttpSessionSecurityContextRepository contexts,
            HttpSessionCsrfTokenRepository csrf) {
        this.manager = manager;
        this.accounts = accounts;
        this.limiter = limiter;
        this.clock = clock;
        this.policy = policy;
        this.problems = problems;
        this.contexts = contexts;
        this.csrf = csrf;
    }

    @GetMapping("/auth/csrf")
    Map<String, String> csrf(HttpServletRequest request) {
        CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    @PostMapping("/auth/login")
    Self login(HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            if (request.getContentType() == null || !MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(request.getContentType()))) {
                problems.write(request, response, 415, "UNSUPPORTED_MEDIA_TYPE", "JSON required.");
                return null;
            }
        } catch (IllegalArgumentException malformedType) {
            problems.write(request, response, 415, "UNSUPPORTED_MEDIA_TYPE", "JSON required.");
            return null;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        JsonNode parsed;
        try {
            if (body.length > MAX_BODY_BYTES) throw new IllegalArgumentException();
            parsed = LOGIN_JSON.readTree(body);
        } catch (RuntimeException malformed) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid login body.");
            return null;
        } finally {
            java.util.Arrays.fill(body, (byte) 0);
        }
        if (parsed == null || !parsed.isObject() || parsed.size() != 2 || !parsed.path("email").isTextual()
                || !parsed.path("password").isTextual()) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid login body.");
            return null;
        }
        String email = parsed.path("email").asText();
        String password = parsed.path("password").asText();
        if (email.length() > 254 || password.length() > 128 || password.isEmpty()) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid login body.");
            return null;
        }
        email = email.strip().toLowerCase(Locale.ROOT);
        // The socket peer is trusted; client-supplied forwarding headers are not. A reverse proxy
        // shares a conservative source bucket until trusted proxy identity is explicitly configured.
        if (!limiter.allow(email, request.getRemoteAddr())) {
            problems.write(request, response, 429, "RATE_LIMITED", "Too many login attempts.");
            return null;
        }
        try {
            var authentication = manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, password));
            var identity = (Identity) authentication.getPrincipal();
            var account = accounts.byId(identity.id()).filter(BrowserAccounts.CurrentAccount::active).orElse(null);
            if (account == null || !account.passwordBacked() || account.authorizationVersion() != identity.authorizationVersion()) {
                problems.write(request, response, 401, "BAD_CREDENTIALS", "Invalid credentials.");
                return null;
            }
            var session = request.getSession(true);
            request.changeSessionId();
            if (session.getAttribute(BrowserSessionFilter.LIFETIME) instanceof SessionLifetime old) old.close();
            session.setAttribute(BrowserSessionFilter.LIFETIME, new SessionLifetime(clock.instant()));
            session.setAttribute(BrowserSessionFilter.GRANTS, account.memberships());
            session.setMaxInactiveInterval(1800);
            csrf.saveToken(null, request, response);
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            contexts.saveContext(context, request, response);
            return self(account);
        } catch (AuthenticationException denied) {
            problems.write(request, response, 401, "BAD_CREDENTIALS", "Invalid credentials.");
            return null;
        } catch (DataAccessException unavailable) {
            problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Identity service unavailable.");
            return null;
        }
    }

    @GetMapping("/me")
    Self me(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!(request.getAttribute(BrowserSessionFilter.ACCOUNT) instanceof BrowserAccounts.CurrentAccount account)) {
            problems.write(request, response, 401, "AUTH_REQUIRED", "Authentication required.");
            return null;
        }
        return self(account);
    }

    @PostMapping("/auth/logout")
    void logout(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (request.getInputStream().read() != -1) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Logout body must be empty.");
            return;
        }
        var session = request.getSession(false);
        if (session != null) {
            try {
                if (session.getAttribute(BrowserSessionFilter.LIFETIME) instanceof SessionLifetime state) state.close();
                session.invalidate();
            } catch (IllegalStateException alreadyInvalidated) { /* concurrent logout */ }
        }
        SecurityContextHolder.clearContext();
        policy.clearCookie(response);
        response.setStatus(204);
    }

    static Self self(BrowserAccounts.CurrentAccount account) {
        return new Self(account.id(), account.displayName(), account.email(), account.kind(), account.memberships());
    }
}
