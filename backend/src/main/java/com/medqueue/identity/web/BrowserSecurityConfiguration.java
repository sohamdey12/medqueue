package com.medqueue.identity.web;

import com.medqueue.identity.application.BrowserAuthentication;
import com.medqueue.identity.application.LoginLimiter;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.time.Clock;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class BrowserSecurityConfiguration {
    @Bean Clock browserClock() { return Clock.systemUTC(); }
    @Bean BrowserAccounts browserAccounts(JdbcTemplate jdbc) { return new BrowserAccounts(jdbc); }
    @Bean BrowserAuthentication browserAuthentication(BrowserAccounts accounts, PasswordEncoder encoder) {
        return new BrowserAuthentication(accounts, encoder);
    }
    @Bean AuthenticationManager authenticationManager(BrowserAuthentication provider) { return new ProviderManager(provider); }
    @Bean LoginLimiter loginLimiter(Clock clock) { return new LoginLimiter(clock, 4096); }
    @Bean HttpSessionSecurityContextRepository browserContextRepository() { return new HttpSessionSecurityContextRepository(); }
    @Bean HttpSessionCsrfTokenRepository browserCsrfRepository() { return new HttpSessionCsrfTokenRepository(); }
    @Bean BrowserProblems browserProblems(JsonMapper json) { return new BrowserProblems(json); }

    @Bean BrowserPolicy browserPolicy(Environment env) {
        boolean local = env.acceptsProfiles(Profiles.of("local-browser"));
        if (local && env.acceptsProfiles(Profiles.of("production", "prod"))) {
            throw new IllegalStateException("Local browser mode cannot be used with production.");
        }
        if (!"/".equals(env.getProperty("server.servlet.session.cookie.path"))
                || !"true".equalsIgnoreCase(env.getProperty("server.servlet.session.cookie.http-only"))
                || !"lax".equalsIgnoreCase(env.getProperty("server.servlet.session.cookie.same-site"))
                || !env.getProperty("server.servlet.session.cookie.domain", "").isBlank()
                || !env.getProperty("server.servlet.session.cookie.max-age", "").isBlank()
                || !"cookie".equalsIgnoreCase(env.getProperty("server.servlet.session.tracking-modes"))
                || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy"))) {
            throw new IllegalStateException("Unsafe browser session configuration.");
        }
        return new BrowserPolicy(local, env.getProperty("medqueue.browser.origin", ""),
                env.getProperty("server.servlet.session.cookie.name", ""),
                env.getProperty("server.servlet.session.cookie.secure", Boolean.class, true));
    }

    @Bean SecurityFilterChain browserSecurity(HttpSecurity http, BrowserPolicy policy, BrowserProblems problems,
            BrowserAccounts accounts, Clock clock, HttpSessionSecurityContextRepository contexts,
            HttpSessionCsrfTokenRepository csrf) throws Exception {
        http.httpBasic(AbstractHttpConfigurer::disable).formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
                .rememberMe(AbstractHttpConfigurer::disable)
                .securityContext(c -> c.securityContextRepository(contexts).requireExplicitSave(true))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .csrf(c -> c.csrfTokenRepository(csrf).csrfTokenRequestHandler(headerOnlyCsrf()))
                .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives("default-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'self'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .addFilterBefore(new BrowserSessionFilter(policy, problems, accounts, clock), CsrfFilter.class)
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> {
                    if (protectedRoute(req)) {
                        if (req.getRequestedSessionId() != null && !req.isRequestedSessionIdValid()) policy.clearCookie(res);
                        problems.write(req, res, 401, "AUTH_REQUIRED", "Authentication required.");
                    } else problems.write(req, res, 404, "NOT_FOUND", "Resource not found.");
                }).accessDeniedHandler((req, res, ex) -> {
                    if (ex instanceof CsrfException) problems.write(req, res, 403, "CSRF_INVALID", "CSRF token required or invalid.");
                    else if (protectedRoute(req)) problems.write(req, res, 403, "FORBIDDEN", "Access denied.");
                    else problems.write(req, res, 404, "NOT_FOUND", "Resource not found.");
                }))
                .authorizeHttpRequests(a -> a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf", "/api/v1/hospitals", "/api/v1/doctors").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/hospitals/{h}/departments", "/api/v1/hospitals/{h}/doctors",
                                "/api/v1/hospitals/{h}/doctors/{d}", "/api/v1/hospitals/{h}/doctors/{d}/slots").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/hospitals/{h}/staff", "/api/v1/hospitals/{h}/sessions").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/hospitals/{h}/departments", "/api/v1/hospitals/{h}/sessions", "/api/v1/sessions/{s}/retire").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/hospitals/{h}/doctors/{d}", "/api/v1/hospitals/{h}/doctors/{d}/qualifications", "/api/v1/sessions/{s}/slots/{n}/block").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/verification", "/api/v1/auth/verification/check", "/api/v1/auth/reset").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/me", "/api/v1/me/contact", "/api/v1/appointments/me", "/api/v1/appointments/{a}", "/api/v1/appointments/{a}/queue", "/api/v1/sessions/{s}/queue").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/me/contact", "/api/v1/appointments", "/api/v1/appointments/{a}/cancel", "/api/v1/appointments/{a}/check-in", "/api/v1/appointments/{a}/reschedule", "/api/v1/hospitals/{h}/appointments", "/api/v1/sessions/{s}/queue/{a}").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout", "/api/v1/platform/hospitals",
                                "/api/v1/platform/hospitals/{h}/admins", "/api/v1/hospitals/{h}/staff").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/platform/hospitals/{h}", "/api/v1/platform/accounts/{u}").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/platform/hospitals/{h}/admins/{u}",
                                "/api/v1/hospitals/{h}/staff/{u}/roles/{role}").authenticated()
                        .anyRequest().denyAll());
        return http.build();
    }

    private static CsrfTokenRequestHandler headerOnlyCsrf() {
        var masked = new XorCsrfTokenRequestAttributeHandler();
        return new CsrfTokenRequestHandler() {
            @Override public void handle(HttpServletRequest req, HttpServletResponse res, Supplier<CsrfToken> deferred) {
                masked.handle(req, res, deferred);
            }
            @Override public String resolveCsrfTokenValue(HttpServletRequest req, CsrfToken token) {
                var headers = Collections.list(req.getHeaders(token.getHeaderName()));
                return headers.size() == 1 && !headers.getFirst().isBlank()
                        ? masked.resolveCsrfTokenValue(req, token) : null;
            }
        };
    }

    private static boolean protectedRoute(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return (path.equals("/api/v1/me") || path.equals("/api/v1/me/contact")) || path.equals("/api/v1/auth/logout")
                || ("GET".equals(request.getMethod()) && (path.matches("/api/v1/appointments/[^/]+(/queue)?") || path.matches("/api/v1/sessions/[^/]+/queue")))
                || ("POST".equals(request.getMethod()) && (path.equals("/api/v1/appointments") || path.matches("/api/v1/appointments/[^/]+/(cancel|check-in|reschedule)") || path.matches("/api/v1/sessions/[^/]+/queue/[^/]+")))
                || ("GET".equals(request.getMethod()) && path.matches("/api/v1/hospitals/[^/]+/sessions"))
                || ("POST".equals(request.getMethod()) && (path.matches("/api/v1/hospitals/[^/]+/(departments|sessions|appointments)") || path.matches("/api/v1/sessions/[^/]+/retire")))
                || ("PUT".equals(request.getMethod()) && (path.matches("/api/v1/hospitals/[^/]+/doctors/[^/]+(?:/qualifications)?") || path.matches("/api/v1/sessions/[^/]+/slots/[^/]+/block")))
                || (("GET".equals(request.getMethod()) || "POST".equals(request.getMethod())) && path.matches("/api/v1/hospitals/[^/]+/staff"))
                || ("POST".equals(request.getMethod()) && (path.equals("/api/v1/platform/hospitals")
                    || path.matches("/api/v1/platform/hospitals/[^/]+/admins")))
                || ("PATCH".equals(request.getMethod()) && (path.matches("/api/v1/platform/hospitals/[^/]+") || path.matches("/api/v1/platform/accounts/[^/]+")))
                || ("DELETE".equals(request.getMethod()) && (path.matches("/api/v1/platform/hospitals/[^/]+/admins/[^/]+")
                    || path.matches("/api/v1/hospitals/[^/]+/staff/[^/]+/roles/[^/]+")));
    }
}
