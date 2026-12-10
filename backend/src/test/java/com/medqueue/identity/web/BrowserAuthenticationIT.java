package com.medqueue.identity.web;

import com.medqueue.MedQueueApplication;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Real TCP HTTP, servlet container, Spring Security and PostgreSQL. No laptop data is used. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BrowserAuthenticationIT {
    private static final String ORIGIN = "http://127.0.0.1:18080";
    private static final String API = "/api/v1";
    private static final AtomicReference<Instant> TIME = new AtomicReference<>(Instant.parse("2026-12-10T00:00:00Z"));
    @Configuration(proxyBeanMethods = false)
    static class TestClockConfig {
        @Bean @Primary Clock testClock() {
            return new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) { return Clock.fixed(TIME.get(), zone); }
                @Override public Instant instant() { return TIME.get(); }
            };
        }
    }

    private final PostgreSQLContainer db = new PostgreSQLContainer("postgres:18.7");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private ConfigurableApplicationContext app;
    private JdbcTemplate owner;
    private PasswordEncoder encoder;
    private String base;
    private String management;
    private String runtimeSecret;
    private String migrationSecret;

    @BeforeAll void start() {
        db.start();
        var admin = new JdbcTemplate(new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword()));
        runtimeSecret = UUID.randomUUID().toString();
        migrationSecret = UUID.randomUUID().toString();
        admin.execute("CREATE ROLE medqueue_app LOGIN PASSWORD '" + runtimeSecret + "'");
        admin.execute("CREATE ROLE medqueue_migrator LOGIN PASSWORD '" + migrationSecret + "'");
        admin.execute("CREATE SCHEMA medqueue AUTHORIZATION medqueue_migrator");
        admin.execute("ALTER ROLE medqueue_app SET search_path TO medqueue");
        owner = new JdbcTemplate(new DriverManagerDataSource(db.getJdbcUrl(), "medqueue_migrator", migrationSecret));
        app = new SpringApplicationBuilder(MedQueueApplication.class, TestClockConfig.class)
                .run("--spring.profiles.active=local-browser", "--server.address=127.0.0.1", "--server.port=0",
                        "--management.server.port=0", "--management.server.address=127.0.0.1",
                        "--spring.datasource.url=" + db.getJdbcUrl(), "--spring.datasource.password=" + runtimeSecret,
                        "--spring.flyway.url=" + db.getJdbcUrl(), "--spring.flyway.password=" + migrationSecret,
                        "--spring.main.banner-mode=off", "--medqueue.browser.origin=" + ORIGIN);
        base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
        management = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.management.port");
        encoder = app.getBean(PasswordEncoder.class);
        assertEquals(0, owner.queryForObject("SELECT count(*) FROM medqueue.account", Integer.class));
        assertTrue(owner.queryForObject("SELECT has_table_privilege('medqueue_app','medqueue.active_identity_membership','SELECT')", Boolean.class));
        assertFalse(owner.queryForObject("SELECT has_table_privilege('medqueue_app','medqueue.membership','SELECT')", Boolean.class));
        assertFalse(owner.queryForObject("SELECT has_table_privilege('medqueue_app','medqueue.active_identity_membership','INSERT')", Boolean.class));
    }

    @AfterAll void stop() {
        if (app != null) app.close();
        db.stop();
    }

    @BeforeEach void separateLimiterWindows() { TIME.updateAndGet(t -> t.plusSeconds(61)); }
    private record Fixture(UUID id, String email, String password) {}
    private Fixture fixture(boolean active) {
        String email = UUID.randomUUID() + "@example.test";
        String password = " " + UUID.randomUUID() + " ";
        UUID id = UUID.randomUUID();
        owner.update("INSERT INTO medqueue.account(id,email,display_name,kind,password_hash,active) VALUES (?,?,?,'SUPER_ADMIN',?,?)",
                id, email, "Synthetic administrator", encoder.encode(password), active);
        return new Fixture(id, email, password);
    }
    private record Session(String cookie, String header, String token) {}
    private HttpResponse<String> request(String method, String path, String cookie, String origin,
                                         String header, String token, String body, boolean activity) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base + API + path)).timeout(Duration.ofSeconds(20));
        if (cookie != null) b.header("Cookie", cookie);
        if (origin != null) b.header("Origin", origin);
        if (header != null) b.header(header, token);
        if (activity) b.header("X-MedQueue-Activity", "user");
        if (body != null) b.header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
    private JsonNode body(HttpResponse<String> response) { return json.readTree(response.body()); }
    private String cookie(HttpResponse<String> response) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("MEDQUEUE_LOCAL_SESSION=")).findFirst().orElseThrow().split(";", 2)[0];
    }
    private Session csrf(String existingCookie) throws Exception {
        var response = request("GET", "/auth/csrf", existingCookie, null, null, null, null, false);
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        return new Session(existingCookie == null ? cookie(response) : existingCookie,
                body(response).path("headerName").asText(), body(response).path("token").asText());
    }
    private String loginBody(String email, String password) { return json.writeValueAsString(Map.of("email", email, "password", password)); }
    private HttpResponse<String> login(Session session, String email, String password) throws Exception {
        return request("POST", "/auth/login", session.cookie(), ORIGIN, session.header(), session.token(), loginBody(email, password), false);
    }
    private String authenticated(Fixture f) throws Exception {
        Session pre = csrf(null);
        var response = login(pre, f.email(), f.password());
        assertEquals(200, response.statusCode());
        assertEquals(f.id().toString(), body(response).path("id").asText());
        return cookie(response);
    }
    private void problem(HttpResponse<String> response, int status, String code) {
        assertEquals(status, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/problem+json"));
        assertEquals(code, body(response).path("code").asText());
    }
    private HttpResponse<String> me(String cookie, boolean activity) throws Exception {
        return request("GET", "/me", cookie, null, null, null, null, activity);
    }

    @Test void loginRotatesCookieAndCsrfAndLogoutInvalidatesSession() throws Exception {
        Fixture f = fixture(true);
        problem(me(null, false), 401, "AUTH_REQUIRED");
        Session pre = csrf(null);
        var result = login(pre, f.email().toUpperCase(Locale.ROOT), f.password());
        assertEquals(200, result.statusCode());
        var dto = body(result);
        assertEquals(f.id().toString(), dto.path("id").asText());
        assertEquals("SUPER_ADMIN", dto.path("kind").asText());
        assertTrue(dto.path("memberships").isArray());
        assertEquals(5, dto.size());
        assertFalse(result.body().contains(f.password()));
        String rotated = cookie(result);
        assertNotEquals(pre.cookie(), rotated);
        String setCookie = result.headers().firstValue("Set-Cookie").orElseThrow().toLowerCase(Locale.ROOT);
        assertTrue(setCookie.contains("httponly"));
        assertTrue(setCookie.contains("samesite=lax"));
        assertTrue(setCookie.contains("path=/"));
        assertFalse(setCookie.contains("domain="));
        assertFalse(setCookie.contains("; secure"));
        problem(me(pre.cookie(), false), 401, "AUTH_REQUIRED");
        assertEquals(200, me(rotated, false).statusCode());
        problem(request("POST", "/auth/logout", rotated, ORIGIN, pre.header(), pre.token(), null, false), 403, "CSRF_INVALID");
        Session fresh = csrf(rotated);
        var logout = request("POST", "/auth/logout", rotated, ORIGIN, fresh.header(), fresh.token(), null, false);
        assertEquals(204, logout.statusCode());
        assertTrue(logout.headers().allValues("Set-Cookie").stream().anyMatch(c -> c.contains("Max-Age=0")));
        problem(me(rotated, false), 401, "AUTH_REQUIRED");
    }

    @Test void wrongUnknownInactiveCredentialsAreGenericAndAttemptsAreBounded() throws Exception {
        Fixture active = fixture(true);
        Fixture inactive = fixture(false);
        Session pre = csrf(null);
        var wrong = login(pre, active.email(), active.password().strip());
        var unknown = login(pre, "unknown-" + UUID.randomUUID() + "@example.test", active.password());
        var disabled = login(pre, inactive.email(), inactive.password());
        for (var r : java.util.List.of(wrong, unknown, disabled)) {
            problem(r, 401, "BAD_CREDENTIALS");
            assertEquals(body(wrong).path("detail"), body(r).path("detail"));
        }
        for (int i = 0; i < 4; i++) problem(login(pre, active.email(), "wrong"), 401, "BAD_CREDENTIALS");
        var blocked = login(pre, active.email(), active.password());
        problem(blocked, 429, "RATE_LIMITED");
        assertEquals("60", blocked.headers().firstValue("Retry-After").orElseThrow());
        TIME.updateAndGet(t -> t.plusSeconds(60));
        assertEquals(200, login(pre, active.email(), active.password()).statusCode());
    }

    @Test void originCsrfAndStrictJsonAreEnforcedBeforeAuthentication() throws Exception {
        Fixture f = fixture(true);
        Session pre = csrf(null);
        String payload = loginBody(f.email(), f.password());
        problem(request("POST", "/auth/login", pre.cookie(), "https://foreign.example", pre.header(), pre.token(), payload, false), 403, "FORBIDDEN");
        problem(request("POST", "/auth/login", pre.cookie(), null, pre.header(), pre.token(), payload, false), 403, "FORBIDDEN");
        problem(request("POST", "/auth/login", pre.cookie(), ORIGIN, null, null, payload, false), 403, "CSRF_INVALID");
        problem(request("POST", "/auth/login", pre.cookie(), ORIGIN, pre.header(), "bad", payload, false), 403, "CSRF_INVALID");
        problem(request("POST", "/auth/login", pre.cookie(), ORIGIN, pre.header(), pre.token(), "{\"email\":\"a\",\"password\":\"b\",\"kind\":\"SUPER_ADMIN\"}", false), 400, "VALIDATION_FAILED");
        problem(request("POST", "/auth/login", pre.cookie(), ORIGIN, pre.header(), pre.token(), "{\"email\":\"a\",\"email\":\"b\",\"password\":\"c\"}", false), 400, "VALIDATION_FAILED");
        problem(request("POST", "/auth/login", pre.cookie(), ORIGIN, pre.header(), pre.token(), "x".repeat(4097), false), 400, "VALIDATION_FAILED");
        assertEquals(200, login(pre, f.email(), f.password()).statusCode());
    }

    @Test void logicalIdleAndAbsoluteDeadlinesAndAccountDeactivationInvalidateAccess() throws Exception {
        Fixture f = fixture(true);
        String idle = authenticated(f);
        TIME.updateAndGet(t -> t.plusSeconds(1799));
        assertEquals(200, me(idle, false).statusCode());
        TIME.updateAndGet(t -> t.plusSeconds(1));
        problem(me(idle, false), 401, "AUTH_REQUIRED");
        String absolute = authenticated(f);
        for (int i = 0; i < 23; i++) {
            TIME.updateAndGet(t -> t.plusSeconds(1200));
            assertEquals(200, me(absolute, true).statusCode());
        }
        TIME.updateAndGet(t -> t.plusSeconds(1200));
        problem(me(absolute, true), 401, "AUTH_REQUIRED");
        String revoked = authenticated(f);
        owner.update("UPDATE medqueue.account SET active=false WHERE id=?", f.id());
        problem(me(revoked, false), 401, "AUTH_REQUIRED");
    }

    @Test void selfReturnsOnlyCurrentActiveGrantsAndGrantChangeEndsSession() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String password = UUID.randomUUID().toString();
        UUID user = UUID.randomUUID(), other = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString();
        owner.update("INSERT INTO medqueue.account(id,email,display_name,kind,password_hash) VALUES (?,?,?,'STAFF',?)",
                user, email, "Synthetic staff", encoder.encode(password));
        owner.update("INSERT INTO medqueue.account(id,email,display_name,kind,password_hash) VALUES (?,?,?,'STAFF',?)",
                other, UUID.randomUUID() + "@example.test", "Other staff", encoder.encode(password));
        owner.update("INSERT INTO medqueue.hospital(id,name,zone_id) VALUES (?,?,'Asia/Kolkata')", first, "Active " + suffix);
        owner.update("INSERT INTO medqueue.hospital(id,name,zone_id,active) VALUES (?,?,'Asia/Kolkata',false)", second, "Inactive " + suffix);
        owner.update("INSERT INTO medqueue.membership(hospital_id,user_id,role) VALUES (?,?,'DOCTOR')", first, user);
        owner.update("INSERT INTO medqueue.membership(hospital_id,user_id,role) VALUES (?,?,'RECEPTIONIST')", second, user);
        owner.update("INSERT INTO medqueue.membership(hospital_id,user_id,role) VALUES (?,?,'HOSPITAL_ADMIN')", first, other);
        String cookie = authenticated(new Fixture(user, email, password));
        var self = me(cookie, false);
        assertEquals(200, self.statusCode());
        assertEquals(1, body(self).path("memberships").size());
        assertEquals(first.toString(), body(self).path("memberships").get(0).path("hospitalId").asText());
        assertEquals("DOCTOR", body(self).path("memberships").get(0).path("role").asText());
        owner.update("UPDATE medqueue.membership SET active=false WHERE hospital_id=? AND user_id=?", first, user);
        problem(me(cookie, false), 401, "AUTH_REQUIRED");
    }

    @Test void productionHttpsUsesHostOnlySecureCookieAndHsts() throws Exception {
        // A disposable loopback TLS certificate is generated by the same Java 21 JDK as the test.
        Path folder = Files.createTempDirectory("medqueue-tls-");
        Path storePath = folder.resolve("test.p12");
        String storePassword = UUID.randomUUID().toString();
        String keytoolName = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "keytool.exe" : "keytool";
        Path keytool = Path.of(System.getProperty("java.home"), "bin", keytoolName);
        try {
            var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "loopback", "-keyalg", "RSA",
                    "-keysize", "2048", "-validity", "1", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1",
                    "-storetype", "PKCS12", "-keystore", storePath.toString(), "-storepass", storePassword,
                    "-keypass", storePassword, "-noprompt").redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail("Disposable TLS fixture generation timed out.");
            }
            assertEquals(0, process.exitValue());
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (var in = Files.newInputStream(storePath)) { store.load(in, storePassword.toCharArray()); }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, trust.getTrustManagers(), null);
            var https = HttpClient.newBuilder().sslContext(ssl).connectTimeout(Duration.ofSeconds(10)).build();
            try (var production = new SpringApplicationBuilder(MedQueueApplication.class, TestClockConfig.class)
                    .run("--spring.profiles.active=production", "--server.address=127.0.0.1", "--server.port=0",
                            "--management.server.port=-1", "--server.ssl.enabled=true",
                            "--server.ssl.key-store=" + storePath.toUri(), "--server.ssl.key-store-password=" + storePassword,
                            "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-alias=loopback",
                            "--spring.datasource.url=" + db.getJdbcUrl(), "--spring.datasource.password=" + runtimeSecret,
                            "--spring.flyway.url=" + db.getJdbcUrl(), "--spring.flyway.password=" + migrationSecret,
                            "--spring.main.banner-mode=off", "--medqueue.browser.origin=https://localhost")) {
                String tlsBase = "https://localhost:" + production.getEnvironment().getRequiredProperty("local.server.port");
                var response = https.send(HttpRequest.newBuilder(URI.create(tlsBase + API + "/auth/csrf"))
                        .timeout(Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(200, response.statusCode());
                String cookie = response.headers().firstValue("Set-Cookie").orElseThrow().toLowerCase(Locale.ROOT);
                assertTrue(cookie.startsWith("__host-medqueue_session="));
                assertTrue(cookie.contains("; secure"));
                assertTrue(cookie.contains("httponly"));
                assertTrue(cookie.contains("samesite=lax"));
                assertTrue(cookie.contains("path=/"));
                assertFalse(cookie.contains("domain="));
                assertTrue(response.headers().firstValue("Strict-Transport-Security").orElse("").contains("max-age="));
            }
        } finally {
            Files.deleteIfExists(storePath);
            Files.deleteIfExists(folder);
        }
    }

    @Test void healthAndUnknownRoutesPreserveFoundationBoundary() throws Exception {
        var health = http.send(HttpRequest.newBuilder(URI.create(management + "/actuator/health/readiness")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, health.statusCode());
        assertEquals("UP", body(health).path("status").asText());
        problem(request("GET", "/missing", null, null, null, null, null, false), 404, "NOT_FOUND");
    }
}
