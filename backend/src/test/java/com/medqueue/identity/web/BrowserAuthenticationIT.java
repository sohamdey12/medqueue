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
    private static final AtomicReference<Instant> TIME = new AtomicReference<>(Instant.now());
    @Configuration(proxyBeanMethods = false)
    static class TestClockConfig {
        @Bean @Primary com.medqueue.identity.infrastructure.VerifyDelivery syntheticDelivery(org.springframework.core.env.Environment env) {
            return new com.medqueue.identity.infrastructure.VerifyDelivery(env) {
                @Override public String send(String destination,String channel) { return "VE"+UUID.randomUUID().toString().replace("-",""); }
                @Override public boolean approve(String sid,String code) { return code.equals("382701"); }
            };
        }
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

    // Checkpoint 3A: real HTTP and PostgreSQL, with unique disposable two-hospital fixtures.
    private UUID directoryHospital(boolean active) {
        UUID id = UUID.randomUUID();
        owner.update("INSERT INTO medqueue.hospital(id,name,zone_id,active) VALUES (?,?,'Asia/Kolkata',?)",
                id, "Directory " + id, active);
        return id;
    }

    private Fixture directoryAccount(String kind, boolean active) {
        UUID id = UUID.randomUUID();
        String email = id + "@example.test", password = UUID.randomUUID().toString();
        owner.update("INSERT INTO medqueue.account(id,email,display_name,kind,password_hash,active) VALUES (?,?,?,?,?,?)",
                id, email, "Staff " + id, kind, encoder.encode(password), active);
        return new Fixture(id, email, password);
    }

    private void directoryGrant(UUID hospital, Fixture fixture, String role, boolean active) {
        owner.update("INSERT INTO medqueue.membership(hospital_id,user_id,role,active) VALUES (?,?,?,?)",
                hospital, fixture.id(), role, active);
    }

    private HttpResponse<String> roster(String cookie, UUID hospital, String query) throws Exception {
        return request("GET", "/hospitals/" + hospital + "/staff" + query, cookie, null, null, null, null, false);
    }

    @Test void publicDirectoryOnlyExposesActiveHospitalsAndStableBoundedPages() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true), hidden = directoryHospital(false);
        var response = request("GET", "/hospitals?size=100", null, null, null, null, null, false);
        assertEquals(200, response.statusCode());
        var page = body(response);
        assertEquals(0, page.path("page").asInt());
        assertEquals(100, page.path("size").asInt());
        assertEquals(owner.queryForObject("SELECT count(*) FROM medqueue.hospital WHERE active", Long.class).longValue(),
                page.path("total").asLong());
        var ids = new java.util.HashSet<String>();
        for (int i = 0; i < page.path("items").size(); i++) {
            JsonNode hospital = page.path("items").get(i);
            assertEquals(4, hospital.size());
            assertTrue(hospital.has("location"));
            assertTrue(hospital.has("id") && hospital.has("name") && hospital.has("zoneId"));
            ids.add(hospital.path("id").asText());
        }
        assertTrue(ids.contains(first.toString()) && ids.contains(second.toString()));
        assertFalse(ids.contains(hidden.toString()));
        var one = body(request("GET", "/hospitals?size=1&page=0", null, null, null, null, null, false));
        var two = body(request("GET", "/hospitals?size=1&page=1", null, null, null, null, null, false));
        assertEquals(page.path("items").get(0), one.path("items").get(0));
        assertEquals(page.path("items").get(1), two.path("items").get(0));
        var empty = body(request("GET", "/hospitals?page=2147483647&size=100", null, null, null, null, null, false));
        assertEquals(0, empty.path("items").size());
        assertEquals(page.path("total"), empty.path("total"));
        for (String query : java.util.List.of("?size=101", "?page=-1", "?size=0", "?size=1&size=2", "?sort=email")) {
            problem(request("GET", "/hospitals" + query, null, null, null, null, null, false), 400, "VALIDATION_FAILED");
        }
    }

    @Test void staffRosterRequiresExactLocalAdminGrantNotPlatformOrClinicalRole() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true);
        Fixture admin = directoryAccount("STAFF", true), doctor = directoryAccount("STAFF", true);
        directoryGrant(first, admin, "HOSPITAL_ADMIN", true);
        directoryGrant(second, admin, "DOCTOR", true);
        directoryGrant(first, doctor, "DOCTOR", true);
        problem(roster(null, first, ""), 401, "AUTH_REQUIRED");
        String local = authenticated(admin);
        assertEquals(200, roster(local, first, "").statusCode());
        problem(roster(local, second, ""), 404, "NOT_FOUND");
        var forged = HttpRequest.newBuilder(URI.create(base + API + "/hospitals/" + second + "/staff"))
                .timeout(Duration.ofSeconds(20)).header("Cookie", local).header("X-Hospital-Id", first.toString())
                .header("X-Role", "HOSPITAL_ADMIN").GET().build();
        problem(http.send(forged, HttpResponse.BodyHandlers.ofString()), 404, "NOT_FOUND");
        problem(roster(local, UUID.randomUUID(), ""), 404, "NOT_FOUND");
        problem(roster(authenticated(doctor), first, ""), 403, "FORBIDDEN");
        problem(roster(authenticated(directoryAccount("PATIENT", true)), first, ""), 403, "FORBIDDEN");
        problem(roster(authenticated(directoryAccount("SUPER_ADMIN", true)), first, ""), 403, "FORBIDDEN");
        problem(roster(local, first, "?role=SUPER_ADMIN"), 400, "VALIDATION_FAILED");
        problem(roster(local, first, "?hospitalId=" + second), 400, "VALIDATION_FAILED");
        problem(request("GET", "/hospitals/not-a-uuid/staff", local, null, null, null, null, false), 400, "VALIDATION_FAILED");
        Session fresh = csrf(local);
        // Staff and department POST are implemented; malformed commands fail and unknown routes remain closed.
        problem(request("POST", "/hospitals/" + first + "/staff", local, ORIGIN, fresh.header(), fresh.token(),
                "{}", false), 400, "VALIDATION_FAILED");
        problem(request("POST", "/hospitals/" + first + "/departments", local, ORIGIN, fresh.header(), fresh.token(),
                "{}", false), 400, "VALIDATION_FAILED");
        problem(request("POST", "/hospitals/" + first + "/unimplemented-route", local, ORIGIN, fresh.header(), fresh.token(),
                "{}", false), 404, "NOT_FOUND");
    }

    @Test void staffRosterProjectsOnlyLocalMembershipsIncludingInactiveState() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true);
        Fixture admin = directoryAccount("STAFF", true), shared = directoryAccount("STAFF", true),
                inactive = directoryAccount("STAFF", false), foreign = directoryAccount("STAFF", true);
        directoryGrant(first, admin, "HOSPITAL_ADMIN", true);
        directoryGrant(first, shared, "DOCTOR", true);
        directoryGrant(first, shared, "RECEPTIONIST", false);
        directoryGrant(first, inactive, "DOCTOR", true);
        directoryGrant(second, shared, "CLINICAL_STAFF", true);
        directoryGrant(second, foreign, "DOCTOR", true);
        String cookie = authenticated(admin);
        var response = roster(cookie, first, "");
        assertEquals(200, response.statusCode());
        var page = body(response);
        assertEquals(4, page.path("total").asInt());
        assertEquals(4, page.path("items").size());
        var roles = new java.util.HashSet<String>();
        for (int i = 0; i < page.path("items").size(); i++) {
            JsonNode member = page.path("items").get(i);
            assertEquals(4, member.size());
            assertTrue(member.has("userId") && member.has("displayName") && member.has("role") && member.has("active"));
            assertNotEquals(foreign.id().toString(), member.path("userId").asText());
            assertNotEquals("CLINICAL_STAFF", member.path("role").asText());
            if (member.path("userId").asText().equals(shared.id().toString())) {
                roles.add(member.path("role").asText());
                assertEquals("DOCTOR".equals(member.path("role").asText()), member.path("active").asBoolean());
            }
            if (member.path("userId").asText().equals(inactive.id().toString())) assertFalse(member.path("active").asBoolean());
        }
        assertEquals(java.util.Set.of("DOCTOR", "RECEPTIONIST"), roles);
        assertFalse(response.body().contains(shared.email()));
        var filtered = body(roster(cookie, first, "?role=DOCTOR&size=1"));
        assertEquals(2, filtered.path("total").asInt());
        assertEquals(1, filtered.path("items").size());
        assertEquals("DOCTOR", filtered.path("items").get(0).path("role").asText());
    }

    @Test void revocationAndInactiveHospitalRejectExistingRosterSession() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true);
        Fixture admin = directoryAccount("STAFF", true);
        directoryGrant(first, admin, "HOSPITAL_ADMIN", true);
        directoryGrant(second, admin, "HOSPITAL_ADMIN", true);
        String cookie = authenticated(admin);
        assertEquals(200, roster(cookie, first, "").statusCode());
        owner.update("UPDATE medqueue.membership SET active=false WHERE hospital_id=? AND user_id=? AND role='HOSPITAL_ADMIN'",
                first, admin.id());
        problem(roster(cookie, first, ""), 401, "AUTH_REQUIRED");
        String fresh = authenticated(admin);
        problem(roster(fresh, first, ""), 404, "NOT_FOUND");
        assertEquals(200, roster(fresh, second, "").statusCode());
        owner.update("UPDATE medqueue.hospital SET active=false WHERE id=?", second);
        problem(roster(fresh, second, ""), 401, "AUTH_REQUIRED");
        problem(roster(authenticated(admin), second, ""), 403, "FORBIDDEN");
    }

    @Test void directoryMigrationAddsOnlySelectOnNarrowViews() {
        for (String view : java.util.List.of("hospital_directory", "hospital_staff_roster")) {
            assertTrue(owner.queryForObject("SELECT has_table_privilege('medqueue_app', ?, 'SELECT')", Boolean.class, "medqueue." + view));
            for (String privilege : java.util.List.of("INSERT", "UPDATE", "DELETE")) {
                assertFalse(owner.queryForObject("SELECT has_table_privilege('medqueue_app', ?, ?)", Boolean.class, "medqueue." + view, privilege));
            }
        }
        for (String table : java.util.List.of("hospital", "membership")) {
            for (String privilege : java.util.List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
                assertFalse(owner.queryForObject("SELECT has_table_privilege('medqueue_app', ?, ?)", Boolean.class, "medqueue." + table, privilege));
            }
        }
    }

    private String registrationBody(String email, String name, String password) {
        return json.writeValueAsString(Map.of("email", email, "displayName", name, "password", password,"phone","+919876543210","address","Synthetic address","gender","Unspecified","birthDate","1990-01-01"));
    }

    private HttpResponse<String> register(Session session, String email, String name, String password) throws Exception {
        var start=request("POST","/auth/verification",session.cookie(),ORIGIN,session.header(),session.token(),
                json.writeValueAsString(Map.of("purpose","register","channel","email","destination",email)),false);
        if (start.statusCode()!=204) return start;
        var check=request("POST","/auth/verification/check",session.cookie(),ORIGIN,session.header(),session.token(),"{\"code\":\"382701\"}",false);
        if (check.statusCode()!=204) return check;
        return request("POST", "/auth/register", session.cookie(), ORIGIN, session.header(), session.token(),
                registrationBody(email, name, password), false);
    }

    private HttpResponse<String> patchProfile(Session session, String payload) throws Exception {
        return request("PATCH", "/me", session.cookie(), ORIGIN, session.header(), session.token(), payload, false);
    }

    private long accountCount(String email) {
        return owner.queryForObject("SELECT count(*) FROM medqueue.account WHERE email=?", Long.class, email);
    }

    private long identityAuditCount(UUID id, String action) {
        return owner.queryForObject("SELECT count(*) FROM medqueue.audit_event WHERE actor_id=? AND action=? AND resource_id=?",
                Long.class, id, action, id.toString());
    }

    @Test void patientRegistrationCreatesOnlyPatientAndRequiresSeparateLogin() throws Exception {
        String email = UUID.randomUUID() + "@example.test", password = " " + UUID.randomUUID() + " ";
        Session pre = csrf(null);
        var response = register(pre, " " + email.toUpperCase(Locale.ROOT) + " ", " Synthetic Patient ", password);
        assertEquals(201, response.statusCode());
        assertEquals("/api/v1/me", response.headers().firstValue("Location").orElseThrow());
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        var profile = body(response);
        assertEquals(2, profile.size());
        assertEquals("Synthetic Patient", profile.path("displayName").asText());
        UUID id = UUID.fromString(profile.path("id").asText());
        assertEquals("PATIENT", owner.queryForObject("SELECT kind FROM medqueue.account WHERE id=?", String.class, id));
        assertEquals(0L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE user_id=?", Long.class, id));
        assertTrue(encoder.matches(password, owner.queryForObject("SELECT password_hash FROM medqueue.account WHERE id=?", String.class, id)));
        assertEquals(1L, identityAuditCount(id, "REGISTER_PATIENT"));
        problem(me(pre.cookie(), false), 401, "AUTH_REQUIRED");
        problem(register(pre, email, "Duplicate", password), 409, "ACCOUNT_UNAVAILABLE");
        assertEquals(1L, accountCount(email));
        assertEquals(1L, identityAuditCount(id, "REGISTER_PATIENT"));
        problem(login(pre, email, password.strip()), 401, "BAD_CREDENTIALS");
        var loggedIn = login(pre, email, password);
        assertEquals(200, loggedIn.statusCode());
        assertEquals(id.toString(), body(loggedIn).path("id").asText());
        assertEquals("PATIENT", body(loggedIn).path("kind").asText());
        assertNotEquals(pre.cookie(), cookie(loggedIn));
        Session signedIn = csrf(cookie(loggedIn));
        var another = register(signedIn, UUID.randomUUID() + "@example.test", "Another patient", password);
        assertEquals(201, another.statusCode());
        assertNotEquals(id.toString(), body(another).path("id").asText());
        assertEquals(id.toString(), body(me(signedIn.cookie(), false)).path("id").asText());
    }

    private HttpResponse<String> identityPost(Session s,String path,Map<String,String> body) throws Exception {
        return request("POST",path,s.cookie(),ORIGIN,s.header(),s.token(),json.writeValueAsString(body),false);
    }

    @Test void olderPatientCanEnrollContactOnceWithCurrentPassword() throws Exception {
        var patient=directoryAccount("PATIENT",true);
        var member=csrf(authenticated(patient));
        var fields=new java.util.HashMap<>(Map.of("phone","+918888888888","address","Synthetic address",
                "gender","Unspecified","birthDate","1990-01-01","password","incorrect"));
        problem(identityPost(member,"/me/contact",fields),403,"FORBIDDEN");
        fields.put("password",patient.password());
        assertEquals(204,identityPost(member,"/me/contact",fields).statusCode());
        problem(identityPost(member,"/me/contact",fields),409,"ACCOUNT_UNAVAILABLE");
        assertFalse(body(request("GET","/me/contact",member.cookie(),null,null,null,null,false)).path("details").path("phoneVerified").asBoolean());
    }

    @Test void verifiedPhoneRecoveryRequiresPossessionAndInvalidatesPriorSessions() throws Exception {
        String email=UUID.randomUUID()+"@example.test", password=UUID.randomUUID().toString();
        Session anon=csrf(null);
        assertEquals(201,register(anon,email,"Recovery sample",password).statusCode());
        Session member=csrf(cookie(login(anon,email,password)));
        String phone="+919876543210";
        var contact=body(request("GET","/me/contact",member.cookie(),null,null,null,null,false)).path("details");
        assertEquals(phone,contact.path("phone").asText());
        assertFalse(contact.path("phoneVerified").asBoolean());
        Session reset=csrf(null);
        Map<String,String> recover=Map.of("purpose","recover","channel","sms","destination",phone);
        var correct=Map.of("code","382701");
        assertEquals(204,identityPost(reset,"/auth/verification",recover).statusCode());
        problem(identityPost(reset,"/auth/verification/check",correct),400,"INVALID_CODE");
        assertEquals(204,identityPost(member,"/auth/verification",Map.of("purpose","phone","channel","sms","destination",phone)).statusCode());
        assertEquals(204,identityPost(member,"/auth/verification/check",correct).statusCode());
        assertEquals(204,identityPost(reset,"/auth/verification",recover).statusCode());
        problem(identityPost(reset,"/auth/verification/check",Map.of("code","000000")),400,"INVALID_CODE");
        problem(identityPost(csrf(null),"/auth/verification/check",correct),400,"INVALID_CODE");
        assertEquals(204,identityPost(reset,"/auth/verification/check",correct).statusCode());
        var replacement=Map.of("password",UUID.randomUUID().toString());
        assertEquals(204,identityPost(reset,"/auth/reset",replacement).statusCode());
        problem(identityPost(reset,"/auth/reset",replacement),400,"VALIDATION_FAILED");
        problem(me(member.cookie(),false),401,"AUTH_REQUIRED");
        problem(login(reset,email,password),401,"BAD_CREDENTIALS");
        assertEquals(200,login(reset,email,replacement.get("password")).statusCode());
    }

    @Test void registrationRejectsPrivilegeInjectionMalformedBodiesAndMissingSecurityHeaders() throws Exception {
        String email = UUID.randomUUID() + "@example.test", password = UUID.randomUUID().toString();
        String payload = registrationBody(email, "Synthetic Patient", password);
        var noProof=csrf(null);
        problem(request("POST","/auth/register",noProof.cookie(),ORIGIN,noProof.header(),noProof.token(),payload,false),400,"VALIDATION_FAILED");
        Session pre = csrf(null);
        problem(request("POST", "/auth/register", pre.cookie(), null, pre.header(), pre.token(), payload, false), 403, "FORBIDDEN");
        problem(request("POST", "/auth/register", pre.cookie(), "https://foreign.example", pre.header(), pre.token(), payload, false), 403, "FORBIDDEN");
        problem(request("POST", "/auth/register", pre.cookie(), ORIGIN, null, null, payload, false), 403, "CSRF_INVALID");
        for (String field : java.util.List.of("kind", "role", "active", "hospitalId", "id", "memberships")) {
            String injected = payload.substring(0, payload.length() - 1) + ",\"" + field + "\":\"SUPER_ADMIN\"}";
            problem(request("POST", "/auth/register", pre.cookie(), ORIGIN, pre.header(), pre.token(), injected, false), 400, "VALIDATION_FAILED");
        }
        for (String invalid : java.util.List.of("{}", "[]", "null", payload + "{}",
                payload.substring(0, payload.length() - 1) + ",\"email\":\"other@example.test\"}",
                registrationBody(email, " ", password), registrationBody(email, "Name", "short"),
                registrationBody("invalid", "Name", password), "x".repeat(4097))) {
            problem(request("POST", "/auth/register", pre.cookie(), ORIGIN, pre.header(), pre.token(), invalid, false), 400, "VALIDATION_FAILED");
        }
        problem(request("POST", "/auth/register?role=PATIENT", pre.cookie(), ORIGIN, pre.header(), pre.token(), payload, false), 400, "VALIDATION_FAILED");
        var wrongType = HttpRequest.newBuilder(URI.create(base + API + "/auth/register"))
                .header("Cookie", pre.cookie()).header("Origin", ORIGIN).header(pre.header(), pre.token())
                .header("Content-Type", "text/plain").POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        problem(http.send(wrongType, HttpResponse.BodyHandlers.ofString()), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertEquals(0L, accountCount(email));
    }

    @Test void concurrentRegistrationHasOneWinnerAndNeverClaimsExistingAccounts() throws Exception {
        String email = UUID.randomUUID() + "@example.test", password = UUID.randomUUID().toString();
        Session first = csrf(null), second = csrf(null);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var a = pool.submit(() -> { gate.await(); return register(first, email, "First", password); });
            var b = pool.submit(() -> { gate.await(); return register(second, email.toUpperCase(Locale.ROOT), "Second", password); });
            gate.countDown();
            var r1 = a.get(30, java.util.concurrent.TimeUnit.SECONDS);
            var r2 = b.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(java.util.List.of(201, 409), java.util.stream.Stream.of(r1.statusCode(), r2.statusCode()).sorted().toList());
            problem(r1.statusCode() == 409 ? r1 : r2, 409, "ACCOUNT_UNAVAILABLE");
        }
        assertEquals(1L, accountCount(email));
        UUID winner = owner.queryForObject("SELECT id FROM medqueue.account WHERE email=?", UUID.class, email);
        assertEquals(1L, identityAuditCount(winner, "REGISTER_PATIENT"));
        for (String kind : java.util.List.of("STAFF", "SUPER_ADMIN")) {
            Fixture privileged = directoryAccount(kind, false);
            String originalHash = owner.queryForObject("SELECT password_hash FROM medqueue.account WHERE id=?", String.class, privileged.id());
            problem(register(first, privileged.email(), "Claim", password), 409, "ACCOUNT_UNAVAILABLE");
            assertEquals(kind, owner.queryForObject("SELECT kind FROM medqueue.account WHERE id=?", String.class, privileged.id()));
            assertTrue(originalHash.equals(owner.queryForObject("SELECT password_hash FROM medqueue.account WHERE id=?", String.class, privileged.id())),
                    "Registration must not overwrite existing credentials.");
        }
        String walkIn = UUID.randomUUID() + "@example.test";
        owner.update("INSERT INTO medqueue.account(email,display_name,kind) VALUES (?, 'Walk-in', 'PATIENT')", walkIn);
        problem(register(first, walkIn, "Claim", password), 409, "ACCOUNT_UNAVAILABLE");
        assertNull(owner.queryForObject("SELECT password_hash FROM medqueue.account WHERE email=?", String.class, walkIn));
    }

    @Test void registrationThrottleIsBoundedAndSeparateFromLogin() throws Exception {
        Fixture existing = directoryAccount("PATIENT", true);
        Session pre = csrf(null);
        for (int i = 0; i < 5; i++) problem(register(pre, existing.email(), "Attempt", existing.password()), 409, "ACCOUNT_UNAVAILABLE");
        var limited = register(pre, existing.email(), "Attempt", existing.password());
        problem(limited, 429, "RATE_LIMITED");
        assertEquals("60", limited.headers().firstValue("Retry-After").orElseThrow());
        // Every structurally valid attempt charges the socket-peer budget, even blocked emails.
        for (int i = 0; i < 24; i++) problem(register(pre, existing.email(), "Attempt", existing.password()), 429, "RATE_LIMITED");
        String different = UUID.randomUUID() + "@example.test";
        problem(register(pre, different, "Other", existing.password()), 429, "RATE_LIMITED");
        assertEquals(0L, accountCount(different));
        assertEquals(200, login(pre, existing.email(), existing.password()).statusCode());
        TIME.updateAndGet(t -> t.plusSeconds(60));
        problem(register(csrf(null), existing.email(), "Attempt", existing.password()), 409, "ACCOUNT_UNAVAILABLE");
    }

    @Test void allAccountKindsCanEditOnlyOwnDisplayNameAndRetriesAreNoOps() throws Exception {
        Fixture other = directoryAccount("PATIENT", true);
        String original = owner.queryForObject("SELECT display_name FROM medqueue.account WHERE id=?", String.class, other.id());
        problem(patchProfile(csrf(null), "{\"displayName\":\"Anonymous\"}"), 401, "AUTH_REQUIRED");
        for (String kind : java.util.List.of("PATIENT", "STAFF", "SUPER_ADMIN")) {
            Fixture actor = directoryAccount(kind, true);
            if (kind.equals("STAFF")) directoryGrant(directoryHospital(true), actor, "DOCTOR", true);
            Session session = csrf(authenticated(actor));
            String payload = "{\"displayName\":\" New display name \"}";
            problem(request("PATCH", "/me", session.cookie(), ORIGIN, null, null, payload, false), 403, "CSRF_INVALID");
            problem(request("PATCH", "/me", session.cookie(), null, session.header(), session.token(), payload, false), 403, "FORBIDDEN");
            for (String extra : java.util.List.of("id", "email", "kind", "active", "password", "memberships", "role")) {
                problem(patchProfile(session, "{\"displayName\":\"Changed\",\"" + extra + "\":\"" + other.id() + "\"}"), 400, "VALIDATION_FAILED");
            }
            problem(patchProfile(session, "{\"displayName\":\" \"}"), 400, "VALIDATION_FAILED");
            problem(request("PATCH", "/me?id=" + other.id(), session.cookie(), ORIGIN, session.header(), session.token(), payload, false), 400, "VALIDATION_FAILED");
            problem(patchProfile(session, "{\"displayName\":\"First\",\"displayName\":\"Second\"}"), 400, "VALIDATION_FAILED");
            var forged = HttpRequest.newBuilder(URI.create(base + API + "/me")).timeout(Duration.ofSeconds(20))
                    .header("Cookie", session.cookie()).header("Origin", ORIGIN).header(session.header(), session.token())
                    .header("Content-Type", "application/json").header("X-User-Id", other.id().toString())
                    .header("X-Role", "SUPER_ADMIN").method("PATCH", HttpRequest.BodyPublishers.ofString(payload)).build();
            var result = http.send(forged, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, result.statusCode());
            assertTrue(result.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
            var self = body(result);
            assertEquals(5, self.size());
            assertEquals(actor.id().toString(), self.path("id").asText());
            assertEquals(actor.email(), self.path("email").asText());
            assertEquals(kind, self.path("kind").asText());
            assertEquals(kind.equals("STAFF") ? 1 : 0, self.path("memberships").size());
            assertEquals("New display name", self.path("displayName").asText());
            assertEquals(self, body(me(session.cookie(), false)));
            assertEquals(200, patchProfile(session, payload).statusCode());
            assertEquals(1L, identityAuditCount(actor.id(), "UPDATE_OWN_PROFILE"));
            assertEquals(original, owner.queryForObject("SELECT display_name FROM medqueue.account WHERE id=?", String.class, other.id()));
        }
    }

    @Test void concurrentSameValueProfileEditsAreSerializedAndAuditedOnce() throws Exception {
        Fixture actor = directoryAccount("PATIENT", true);
        Session first = csrf(authenticated(actor)), second = csrf(authenticated(actor));
        String payload = "{\"displayName\":\"Same requested name\"}";
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var a = pool.submit(() -> { gate.await(); return patchProfile(first, payload); });
            var b = pool.submit(() -> { gate.await(); return patchProfile(second, payload); });
            gate.countDown();
            assertEquals(200, a.get(30, java.util.concurrent.TimeUnit.SECONDS).statusCode());
            assertEquals(200, b.get(30, java.util.concurrent.TimeUnit.SECONDS).statusCode());
        }
        assertEquals("Same requested name", owner.queryForObject("SELECT display_name FROM medqueue.account WHERE id=?", String.class, actor.id()));
        assertEquals(1L, identityAuditCount(actor.id(), "UPDATE_OWN_PROFILE"));
    }

    @Test void identityMutationsRollBackWhenAuditFailsAndDisabledAccountCannotEdit() throws Exception {
        String email = UUID.randomUUID() + "@example.test", password = UUID.randomUUID().toString();
        Fixture actor = directoryAccount("PATIENT", true);
        Session profileSession = csrf(authenticated(actor)), registrationSession = csrf(null);
        String original = owner.queryForObject("SELECT display_name FROM medqueue.account WHERE id=?", String.class, actor.id());
        owner.execute("REVOKE INSERT ON medqueue.audit_event FROM medqueue_app");
        try {
            problem(register(registrationSession, email, "No audit", password), 503, "TEMPORARILY_UNAVAILABLE");
            assertEquals(0L, accountCount(email));
            problem(patchProfile(profileSession, "{\"displayName\":\"No audit\"}"), 503, "TEMPORARILY_UNAVAILABLE");
            assertEquals(original, owner.queryForObject("SELECT display_name FROM medqueue.account WHERE id=?", String.class, actor.id()));
            assertEquals(0L, identityAuditCount(actor.id(), "UPDATE_OWN_PROFILE"));
        } finally { owner.execute("GRANT INSERT ON medqueue.audit_event TO medqueue_app"); }
        assertEquals(201, register(registrationSession, email, "Retry", password).statusCode());
        assertEquals(200, patchProfile(profileSession, "{\"displayName\":\"Retry\"}").statusCode());
        assertEquals(1L, identityAuditCount(actor.id(), "UPDATE_OWN_PROFILE"));
        owner.update("UPDATE medqueue.account SET active=false WHERE id=?", actor.id());
        problem(patchProfile(profileSession, "{\"displayName\":\"Disabled\"}"), 401, "AUTH_REQUIRED");
        assertEquals("Retry", owner.queryForObject("SELECT display_name FROM medqueue.account WHERE id=?", String.class, actor.id()));
    }

    @Test void profileMigrationOnlyAddsDisplayNameUpdateAndPreservesAuditShape() {
        assertTrue(owner.queryForObject("SELECT has_column_privilege('medqueue_app','medqueue.account','display_name','UPDATE')", Boolean.class));
        assertFalse(owner.queryForObject("SELECT has_table_privilege('medqueue_app','medqueue.account','UPDATE')", Boolean.class));
        for (String column : java.util.List.of("id", "email", "kind", "active", "password_hash", "created_at")) {
            assertFalse(owner.queryForObject("SELECT has_column_privilege('medqueue_app','medqueue.account',?,'UPDATE')", Boolean.class, column));
        }
        for (String privilege : java.util.List.of("SELECT", "UPDATE", "DELETE")) {
            assertFalse(owner.queryForObject("SELECT has_table_privilege('medqueue_app','medqueue.audit_event',?)", Boolean.class, privilege));
        }
        Fixture patient = directoryAccount("PATIENT", true);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> owner.update("""
                INSERT INTO medqueue.audit_event(actor_id,actor_role,action,resource_type,resource_id,after_code,correlation_id)
                VALUES (?,'PATIENT','BOOTSTRAP_ADMIN','ACCOUNT',?,'SUPER_ADMIN',?)
                """, patient.id(), patient.id().toString(), UUID.randomUUID()));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> owner.update("""
                INSERT INTO medqueue.audit_event(actor_id,actor_role,action,resource_type,resource_id,after_code,correlation_id)
                VALUES (?,'PATIENT','UPDATE_OWN_PROFILE','ACCOUNT',?,'DISPLAY_NAME_CHANGED',?)
                """, patient.id(), UUID.randomUUID().toString(), UUID.randomUUID()));
    }

    // Checkpoint 3C: provisioning commands, scope, transactional invariants and authorization epochs.
    private HttpResponse<String> provision(Session session, String method, String path, String payload) throws Exception {
        return request(method, path, session.cookie(), ORIGIN, session.header(), session.token(), payload, false);
    }

    private String hospitalBody(String name, String zone) {
        return json.writeValueAsString(Map.of("name", name, "zoneId", zone));
    }

    private String existingGrant(UUID user, String role) {
        return role == null ? json.writeValueAsString(Map.of("staffUserId", user.toString()))
                : json.writeValueAsString(Map.of("staffUserId", user.toString(), "role", role));
    }

    private String newStaffBody(String email, String name, String password, String role) {
        var fields = new java.util.HashMap<String, String>();
        fields.put("email", email); fields.put("displayName", name); fields.put("initialPassword", password);
        if (role != null) fields.put("role", role);
        return json.writeValueAsString(fields);
    }

    private String platformAdmins(UUID hospital) { return "/platform/hospitals/" + hospital + "/admins"; }
    private String localStaff(UUID hospital) { return "/hospitals/" + hospital + "/staff"; }
    private String staffRole(UUID hospital, UUID user, String role) { return localStaff(hospital) + "/" + user + "/roles/" + role; }

    private long provisioningAuditCount(UUID hospital, String action) {
        return owner.queryForObject("SELECT count(*) FROM medqueue.audit_event WHERE hospital_id=? AND action=?", Long.class, hospital, action);
    }

    private long version(UUID id) {
        return owner.queryForObject("SELECT authorization_version FROM medqueue.account WHERE id=?", Long.class, id);
    }

    @Test void platformHospitalCreateRenameAndActivationAreValidatedAndAudited() throws Exception {
        Fixture platform = directoryAccount("SUPER_ADMIN", true);
        Session session = csrf(authenticated(platform));
        String name = "Provisioned " + UUID.randomUUID();
        var created = provision(session, "POST", "/platform/hospitals", hospitalBody(" " + name + " ", "Asia/Kolkata"));
        assertEquals(201, created.statusCode());
        JsonNode hospital = body(created);
        UUID id = UUID.fromString(hospital.path("id").asText());
        assertEquals(4, hospital.size());
        assertEquals(name, hospital.path("name").asText());
        assertEquals("Asia/Kolkata", hospital.path("zoneId").asText());
        assertTrue(hospital.path("active").asBoolean());
        assertEquals("/api/v1/platform/hospitals/" + id, created.headers().firstValue("Location").orElseThrow());
        assertTrue(created.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        assertEquals(1L, provisioningAuditCount(id, "CREATE_HOSPITAL"));
        problem(provision(session, "POST", "/platform/hospitals", hospitalBody(name.toUpperCase(Locale.ROOT), "Asia/Kolkata")), 409, "NAME_IN_USE");
        problem(provision(session, "POST", "/platform/hospitals", hospitalBody("Invalid", "+05:30")), 400, "VALIDATION_FAILED");
        String path = "/platform/hospitals/" + id;
        String renamed = "Renamed " + UUID.randomUUID();
        String rename = json.writeValueAsString(Map.of("name", renamed));
        assertEquals(renamed, body(provision(session, "PATCH", path, rename)).path("name").asText());
        assertEquals(200, provision(session, "PATCH", path, rename).statusCode());
        assertEquals(1L, provisioningAuditCount(id, "RENAME_HOSPITAL"));
        UUID other = directoryHospital(true);
        String otherName = owner.queryForObject("SELECT name FROM medqueue.hospital WHERE id=?", String.class, other);
        problem(provision(session, "PATCH", path, json.writeValueAsString(Map.of("name", otherName))), 409, "NAME_IN_USE");
        for (String invalid : java.util.List.of("{\"zoneId\":\"UTC\"}", "{\"active\":\"false\"}", "{\"name\":\"x\",\"active\":false}")) {
            problem(provision(session, "PATCH", path, invalid), 400, "VALIDATION_FAILED");
        }
        assertFalse(body(provision(session, "PATCH", path, "{\"active\":false}")).path("active").asBoolean());
        assertEquals(0L, owner.queryForObject("SELECT count(*) FROM medqueue.hospital_directory WHERE id=?", Long.class, id));
        assertEquals(200, provision(session, "PATCH", path, "{\"active\":false}").statusCode());
        assertTrue(body(provision(session, "PATCH", path, "{\"active\":true}")).path("active").asBoolean());
        assertEquals(2L, provisioningAuditCount(id, "SET_HOSPITAL_ACTIVE"));
        assertEquals("Asia/Kolkata", owner.queryForObject("SELECT zone_id FROM medqueue.hospital WHERE id=?", String.class, id));
        problem(provision(session, "PATCH", "/platform/hospitals/" + UUID.randomUUID(), rename), 404, "NOT_FOUND");
    }

    @Test void provisioningRejectsAnonymousForeignRolesOriginCsrfAndForgedScope() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true);
        Fixture platform = directoryAccount("SUPER_ADMIN", true), local = directoryAccount("STAFF", true),
                doctor = directoryAccount("STAFF", true), target = directoryAccount("STAFF", true), patient = directoryAccount("PATIENT", true);
        directoryGrant(first, local, "HOSPITAL_ADMIN", true);
        directoryGrant(first, doctor, "DOCTOR", true);
        String create = hospitalBody("Denied " + UUID.randomUUID(), "Asia/Kolkata");
        String grant = existingGrant(target.id(), "DOCTOR");
        Session anonymous = csrf(null), platformSession = csrf(authenticated(platform)), localSession = csrf(authenticated(local));
        problem(provision(anonymous, "POST", "/platform/hospitals", create), 401, "AUTH_REQUIRED");
        problem(provision(anonymous, "POST", localStaff(first), grant), 401, "AUTH_REQUIRED");
        problem(request("POST", "/platform/hospitals", platformSession.cookie(), ORIGIN, null, null, create, false), 403, "CSRF_INVALID");
        problem(request("POST", "/platform/hospitals", platformSession.cookie(), null, platformSession.header(), platformSession.token(), create, false), 403, "FORBIDDEN");
        problem(provision(localSession, "POST", "/platform/hospitals", create), 403, "FORBIDDEN");
        problem(provision(localSession, "POST", platformAdmins(first), existingGrant(target.id(), null)), 403, "FORBIDDEN");
        problem(provision(platformSession, "POST", localStaff(first), grant), 403, "FORBIDDEN");
        problem(provision(csrf(authenticated(doctor)), "POST", localStaff(first), grant), 403, "FORBIDDEN");
        problem(provision(csrf(authenticated(patient)), "POST", localStaff(first), grant), 403, "FORBIDDEN");
        problem(provision(localSession, "POST", localStaff(second), grant), 404, "NOT_FOUND");
        problem(provision(localSession, "POST", localStaff(UUID.randomUUID()), grant), 404, "NOT_FOUND");
        problem(provision(localSession, "DELETE", staffRole(second, target.id(), "DOCTOR"), null), 404, "NOT_FOUND");
        var forged = HttpRequest.newBuilder(URI.create(base + API + localStaff(second))).timeout(Duration.ofSeconds(20))
                .header("Cookie", localSession.cookie()).header("Origin", ORIGIN).header(localSession.header(), localSession.token())
                .header("Content-Type", "application/json").header("X-Hospital-Id", first.toString()).header("X-Role", "SUPER_ADMIN")
                .POST(HttpRequest.BodyPublishers.ofString(grant)).build();
        problem(http.send(forged, HttpResponse.BodyHandlers.ofString()), 404, "NOT_FOUND");
        assertEquals(0L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE user_id=?", Long.class, target.id()));
        assertEquals(0L, provisioningAuditCount(first, "GRANT_ROLE"));
        assertEquals(0L, provisioningAuditCount(second, "GRANT_ROLE"));
    }

    @Test void platformAndLocalProvisioningCreateAndReuseOnlyEligibleStaff() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true);
        Session platform = csrf(authenticated(directoryAccount("SUPER_ADMIN", true)));
        String adminEmail = UUID.randomUUID() + "@example.test", adminPassword = " " + UUID.randomUUID() + " ";
        var created = provision(platform, "POST", platformAdmins(first), newStaffBody(" " + adminEmail.toUpperCase(Locale.ROOT) + " ", " New admin ", adminPassword, null));
        assertEquals(201, created.statusCode());
        JsonNode adminGrant = body(created);
        UUID admin = UUID.fromString(adminGrant.path("userId").asText());
        assertEquals(4, adminGrant.size());
        assertEquals(first.toString(), adminGrant.path("hospitalId").asText());
        assertEquals("HOSPITAL_ADMIN", adminGrant.path("role").asText());
        assertTrue(adminGrant.path("active").asBoolean());
        assertFalse(created.body().contains(adminEmail));
        assertFalse(created.body().contains(adminPassword));
        assertEquals(platformAdmins(first).replace("/platform", "/api/v1/platform") + "/" + admin, created.headers().firstValue("Location").orElseThrow());
        assertEquals("STAFF", owner.queryForObject("SELECT kind FROM medqueue.account WHERE id=?", String.class, admin));
        assertTrue(encoder.matches(adminPassword, owner.queryForObject("SELECT password_hash FROM medqueue.account WHERE id=?", String.class, admin)));
        assertEquals(1L, provisioningAuditCount(first, "CREATE_STAFF"));
        assertEquals(1L, provisioningAuditCount(first, "GRANT_ROLE"));
        assertEquals(1L, owner.queryForObject("SELECT count(DISTINCT correlation_id) FROM medqueue.audit_event WHERE hospital_id=?", Long.class, first));
        Session local = csrf(authenticated(new Fixture(admin, adminEmail, adminPassword)));
        Fixture existing = directoryAccount("STAFF", true);
        directoryGrant(second, existing, "CLINICAL_STAFF", true);
        var staff = provision(local, "POST", localStaff(first), existingGrant(existing.id(), "DOCTOR"));
        assertEquals(201, staff.statusCode());
        assertEquals(existing.id().toString(), body(staff).path("userId").asText());
        assertEquals("/api/v1" + staffRole(first, existing.id(), "DOCTOR"), staff.headers().firstValue("Location").orElseThrow());
        problem(provision(local, "POST", localStaff(first), existingGrant(existing.id(), "DOCTOR")), 409, "GRANT_EXISTS");
        String doctorEmail = UUID.randomUUID() + "@example.test", password = UUID.randomUUID().toString();
        var newDoctor = provision(local, "POST", localStaff(first), newStaffBody(doctorEmail, "New doctor", password, "DOCTOR"));
        assertEquals(201, newDoctor.statusCode());
        UUID doctor = UUID.fromString(body(newDoctor).path("userId").asText());
        assertEquals("STAFF", owner.queryForObject("SELECT kind FROM medqueue.account WHERE id=?", String.class, doctor));
        assertTrue(encoder.matches(password, owner.queryForObject("SELECT password_hash FROM medqueue.account WHERE id=?", String.class, doctor)));
        assertEquals(2L, provisioningAuditCount(first, "CREATE_STAFF"));
        assertEquals(3L, provisioningAuditCount(first, "GRANT_ROLE"));
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE hospital_id=? AND user_id=? AND role='CLINICAL_STAFF' AND active", Long.class, second, existing.id()));
        assertEquals(200, roster(local.cookie(), first, "").statusCode());
        assertEquals(200, me(authenticated(new Fixture(doctor, doctorEmail, password)), false).statusCode());
    }

    @Test void provisioningRejectsMixedFieldsInvalidRolesAndUnavailableAccounts() throws Exception {
        UUID hospital = directoryHospital(true);
        Fixture local = directoryAccount("STAFF", true), patient = directoryAccount("PATIENT", true),
                inactive = directoryAccount("STAFF", false), privileged = directoryAccount("SUPER_ADMIN", true);
        directoryGrant(hospital, local, "HOSPITAL_ADMIN", true);
        Session session = csrf(authenticated(local)), platform = csrf(authenticated(privileged));
        for (Fixture unavailable : java.util.List.of(patient, inactive, privileged)) {
            problem(provision(session, "POST", localStaff(hospital), existingGrant(unavailable.id(), "DOCTOR")), 409, "ACCOUNT_UNAVAILABLE");
            problem(provision(session, "POST", localStaff(hospital), newStaffBody(unavailable.email(), "No claim", unavailable.password(), "DOCTOR")), 409, "ACCOUNT_UNAVAILABLE");
        }
        problem(provision(session, "POST", localStaff(hospital), existingGrant(UUID.randomUUID(), "DOCTOR")), 409, "ACCOUNT_UNAVAILABLE");
        problem(provision(session, "POST", localStaff(hospital), existingGrant(patient.id(), "HOSPITAL_ADMIN")), 400, "VALIDATION_FAILED");
        problem(provision(session, "DELETE", staffRole(hospital, local.id(), "HOSPITAL_ADMIN"), null), 400, "VALIDATION_FAILED");
        problem(provision(platform, "POST", platformAdmins(hospital), existingGrant(patient.id(), "DOCTOR")), 400, "VALIDATION_FAILED");
        String valid = existingGrant(local.id(), "DOCTOR");
        for (String field : java.util.List.of("kind", "email", "active", "hospitalId", "initialPassword")) {
            String mixed = valid.substring(0, valid.length()-1) + ",\"" + field + "\":\"injected\"}";
            problem(provision(session, "POST", localStaff(hospital), mixed), 400, "VALIDATION_FAILED");
        }
        problem(provision(session, "POST", localStaff(hospital) + "?role=DOCTOR", valid), 400, "VALIDATION_FAILED");
        problem(provision(session, "POST", localStaff(hospital), "{\"role\":\"DOCTOR\",\"role\":\"RECEPTIONIST\",\"staffUserId\":\"" + local.id() + "\"}"), 400, "VALIDATION_FAILED");
        problem(provision(session, "POST", localStaff(hospital), valid + "{}"), 400, "VALIDATION_FAILED");
        problem(provision(session, "POST", localStaff(hospital), "x".repeat(4097)), 400, "VALIDATION_FAILED");
        problem(provision(session, "DELETE", staffRole(hospital, local.id(), "DOCTOR"), "{}"), 400, "VALIDATION_FAILED");
        assertEquals(0L, provisioningAuditCount(hospital, "GRANT_ROLE"));
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE hospital_id=?", Long.class, hospital));
    }

    @Test void revokeAndRegrantInvalidateEveryOldSessionWithoutRemovingOtherHospitalRoles() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true);
        Fixture local = directoryAccount("STAFF", true), doctor = directoryAccount("STAFF", true);
        directoryGrant(first, local, "HOSPITAL_ADMIN", true);
        directoryGrant(second, doctor, "CLINICAL_STAFF", true);
        Session session = csrf(authenticated(local));
        String grant = existingGrant(doctor.id(), "DOCTOR");
        assertEquals(201, provision(session, "POST", localStaff(first), grant).statusCode());
        String old1 = authenticated(doctor), old2 = authenticated(doctor);
        long before = version(doctor.id());
        String revoke = staffRole(first, doctor.id(), "DOCTOR");
        assertEquals(204, provision(session, "DELETE", revoke, null).statusCode());
        assertEquals(204, provision(session, "DELETE", revoke, null).statusCode());
        assertEquals(before+1, version(doctor.id()));
        assertEquals(1L, provisioningAuditCount(first, "REVOKE_ROLE"));
        assertEquals(201, provision(session, "POST", localStaff(first), grant).statusCode());
        assertEquals(before+2, version(doctor.id()));
        // Do not touch either old cookie between revoke and regrant: the grant set is identical again.
        problem(me(old1, false), 401, "AUTH_REQUIRED");
        problem(me(old2, false), 401, "AUTH_REQUIRED");
        var fresh = me(authenticated(doctor), false);
        assertEquals(200, fresh.statusCode());
        assertEquals(2, body(fresh).path("memberships").size());
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE hospital_id=? AND user_id=? AND role='CLINICAL_STAFF' AND active", Long.class, second, doctor.id()));
        assertEquals(2L, provisioningAuditCount(first, "GRANT_ROLE"));
    }

    @Test void competingLastAdministratorRevocationsCannotRemoveBoth() throws Exception {
        UUID hospital = directoryHospital(true);
        Fixture first = directoryAccount("STAFF", true), second = directoryAccount("STAFF", true), platform = directoryAccount("SUPER_ADMIN", true);
        directoryGrant(hospital, first, "HOSPITAL_ADMIN", true);
        directoryGrant(hospital, second, "HOSPITAL_ADMIN", true);
        Session a = csrf(authenticated(platform)), b = csrf(authenticated(platform));
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var x = pool.submit(() -> { gate.await(); return provision(a, "DELETE", platformAdmins(hospital) + "/" + first.id(), null); });
            var y = pool.submit(() -> { gate.await(); return provision(b, "DELETE", platformAdmins(hospital) + "/" + second.id(), null); });
            gate.countDown();
            var one = x.get(30, java.util.concurrent.TimeUnit.SECONDS); var two = y.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(java.util.Set.of(204,409), java.util.Set.of(one.statusCode(), two.statusCode()));
            problem(one.statusCode() == 409 ? one : two, 409, "LAST_ADMIN");
        }
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE hospital_id=? AND role='HOSPITAL_ADMIN' AND active", Long.class, hospital));
        assertEquals(1L, provisioningAuditCount(hospital, "REVOKE_ROLE"));
        UUID remaining = owner.queryForObject("SELECT user_id FROM medqueue.membership WHERE hospital_id=? AND role='HOSPITAL_ADMIN' AND active", UUID.class, hospital);
        problem(provision(a, "DELETE", platformAdmins(hospital) + "/" + remaining, null), 409, "LAST_ADMIN");
        assertEquals(1L, provisioningAuditCount(hospital, "REVOKE_ROLE"));
    }

    @Test void competingExistingStaffGrantsCreateOneMembershipAndAudit() throws Exception {
        UUID hospital = directoryHospital(true);
        Fixture local = directoryAccount("STAFF", true), target = directoryAccount("STAFF", true);
        directoryGrant(hospital, local, "HOSPITAL_ADMIN", true);
        Session a = csrf(authenticated(local)), b = csrf(authenticated(local));
        long before = version(target.id());
        String grant = existingGrant(target.id(), "RECEPTIONIST");
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var x = pool.submit(() -> { gate.await(); return provision(a, "POST", localStaff(hospital), grant); });
            var y = pool.submit(() -> { gate.await(); return provision(b, "POST", localStaff(hospital), grant); });
            gate.countDown();
            var one = x.get(30, java.util.concurrent.TimeUnit.SECONDS); var two = y.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(java.util.Set.of(201,409), java.util.Set.of(one.statusCode(), two.statusCode()));
            problem(one.statusCode() == 409 ? one : two, 409, "GRANT_EXISTS");
        }
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE hospital_id=? AND user_id=? AND role='RECEPTIONIST'", Long.class, hospital, target.id()));
        assertEquals(before+1, version(target.id()));
        assertEquals(1L, provisioningAuditCount(hospital, "GRANT_ROLE"));
    }

    @Test void competingNewStaffProvisioningDoesNotCreateDuplicateAccountOrAudit() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(true);
        Fixture local = directoryAccount("STAFF", true);
        directoryGrant(first, local, "HOSPITAL_ADMIN", true); directoryGrant(second, local, "HOSPITAL_ADMIN", true);
        Session a = csrf(authenticated(local)), b = csrf(authenticated(local));
        String email = UUID.randomUUID() + "@example.test", password = UUID.randomUUID().toString();
        String grant = newStaffBody(email, "Concurrent staff", password, "DOCTOR");
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var x = pool.submit(() -> { gate.await(); return provision(a, "POST", localStaff(first), grant); });
            var y = pool.submit(() -> { gate.await(); return provision(b, "POST", localStaff(second), grant); });
            gate.countDown();
            var one = x.get(30, java.util.concurrent.TimeUnit.SECONDS); var two = y.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(java.util.Set.of(201,409), java.util.Set.of(one.statusCode(), two.statusCode()));
            problem(one.statusCode() == 409 ? one : two, 409, "ACCOUNT_UNAVAILABLE");
        }
        assertEquals(1L, accountCount(email));
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.membership m JOIN medqueue.account a ON a.id=m.user_id WHERE a.email=?", Long.class, email));
        assertEquals(1L, provisioningAuditCount(first, "GRANT_ROLE") + provisioningAuditCount(second, "GRANT_ROLE"));
        assertEquals(1L, provisioningAuditCount(first, "CREATE_STAFF") + provisioningAuditCount(second, "CREATE_STAFF"));
    }

    @Test void provisioningAuditFailureRollsBackHospitalAccountGrantRevocationAndVersion() throws Exception {
        UUID hospital = directoryHospital(true);
        Fixture local = directoryAccount("STAFF", true), doctor = directoryAccount("STAFF", true), target = directoryAccount("STAFF", true);
        directoryGrant(hospital, local, "HOSPITAL_ADMIN", true); directoryGrant(hospital, doctor, "DOCTOR", true);
        Session session = csrf(authenticated(local)), platform = csrf(authenticated(directoryAccount("SUPER_ADMIN", true)));
        String name = "Rollback " + UUID.randomUUID(), email = UUID.randomUUID() + "@example.test", password = UUID.randomUUID().toString();
        long doctorVersion = version(doctor.id()), targetVersion = version(target.id()), localVersion = version(local.id());
        owner.execute("REVOKE INSERT ON medqueue.audit_event FROM medqueue_app");
        try {
            problem(provision(platform, "POST", "/platform/hospitals", hospitalBody(name, "Asia/Kolkata")), 503, "TEMPORARILY_UNAVAILABLE");
            problem(provision(platform, "PATCH", "/platform/hospitals/" + hospital, "{\"active\":false}"), 503, "TEMPORARILY_UNAVAILABLE");
            problem(provision(session, "POST", localStaff(hospital), newStaffBody(email, "No audit", password, "DOCTOR")), 503, "TEMPORARILY_UNAVAILABLE");
            problem(provision(session, "POST", localStaff(hospital), existingGrant(target.id(), "RECEPTIONIST")), 503, "TEMPORARILY_UNAVAILABLE");
            problem(provision(session, "DELETE", staffRole(hospital, doctor.id(), "DOCTOR"), null), 503, "TEMPORARILY_UNAVAILABLE");
            assertEquals(0L, owner.queryForObject("SELECT count(*) FROM medqueue.hospital WHERE name=?", Long.class, name));
            assertTrue(owner.queryForObject("SELECT active FROM medqueue.hospital WHERE id=?", Boolean.class, hospital));
            assertEquals(0L, accountCount(email));
            assertEquals(0L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE hospital_id=? AND user_id=?", Long.class, hospital, target.id()));
            assertTrue(owner.queryForObject("SELECT active FROM medqueue.membership WHERE hospital_id=? AND user_id=? AND role='DOCTOR'", Boolean.class, hospital, doctor.id()));
            assertEquals(doctorVersion, version(doctor.id())); assertEquals(targetVersion, version(target.id())); assertEquals(localVersion, version(local.id()));
            assertEquals(0L, owner.queryForObject("SELECT count(*) FROM medqueue.audit_event WHERE hospital_id=?", Long.class, hospital));
        } finally { owner.execute("GRANT INSERT ON medqueue.audit_event TO medqueue_app"); }
        assertEquals(201, provision(platform, "POST", "/platform/hospitals", hospitalBody(name, "Asia/Kolkata")).statusCode());
        assertEquals(201, provision(session, "POST", localStaff(hospital), newStaffBody(email, "Retry", password, "DOCTOR")).statusCode());
        assertEquals(204, provision(session, "DELETE", staffRole(hospital, doctor.id(), "DOCTOR"), null).statusCode());
    }

    @Test void hospitalDeactivateReactivateAndAccountToggleCannotResurrectOldCookies() throws Exception {
        UUID hospital = directoryHospital(true);
        Fixture local = directoryAccount("STAFF", true);
        directoryGrant(hospital, local, "HOSPITAL_ADMIN", true);
        Session platform = csrf(authenticated(directoryAccount("SUPER_ADMIN", true)));
        String old = authenticated(local);
        long before = version(local.id());
        String path = "/platform/hospitals/" + hospital;
        assertEquals(200, provision(platform, "PATCH", path, "{\"active\":false}").statusCode());
        problem(provision(platform, "POST", platformAdmins(hospital), existingGrant(local.id(), null)), 404, "NOT_FOUND");
        assertEquals(200, provision(platform, "PATCH", path, "{\"active\":true}").statusCode());
        assertEquals(before+2, version(local.id()));
        problem(roster(old, hospital, ""), 401, "AUTH_REQUIRED");
        String fresh = authenticated(local);
        assertEquals(200, roster(fresh, hospital, "").statusCode());
        owner.update("UPDATE medqueue.account SET active=false WHERE id=?", local.id());
        owner.update("UPDATE medqueue.account SET active=true WHERE id=?", local.id());
        problem(me(fresh, false), 401, "AUTH_REQUIRED");
        assertEquals(200, roster(authenticated(local), hospital, "").statusCode());
    }

    @Test void transactionalProvisioningRechecksStaleActorSnapshotEvenWhenGrantsMatchAgain() {
        UUID hospital = directoryHospital(true);
        Fixture local = directoryAccount("STAFF", true), target = directoryAccount("STAFF", true);
        directoryGrant(hospital, local, "HOSPITAL_ADMIN", true);
        var accounts = app.getBean(com.medqueue.identity.infrastructure.BrowserAccounts.class);
        var snapshot = accounts.byId(local.id()).orElseThrow();
        owner.update("UPDATE medqueue.membership SET active=false WHERE hospital_id=? AND user_id=? AND role='HOSPITAL_ADMIN'", hospital, local.id());
        owner.update("UPDATE medqueue.membership SET active=true WHERE hospital_id=? AND user_id=? AND role='HOSPITAL_ADMIN'", hospital, local.id());
        assertEquals(snapshot.memberships(), accounts.byId(local.id()).orElseThrow().memberships());
        var commands = app.getBean(com.medqueue.identity.application.ProvisioningCommands.class);
        var failure = assertThrows(com.medqueue.identity.application.ProvisioningCommands.Rejected.class, () -> commands.grant(snapshot, hospital,
                com.medqueue.identity.application.TenantAccess.Role.DOCTOR,
                new com.medqueue.identity.application.ProvisioningInput.StaffInput(target.id(), null, null, null)));
        assertEquals("AUTH_REQUIRED", failure.code());
        assertEquals(0L, provisioningAuditCount(hospital, "GRANT_ROLE"));
        assertEquals(0L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE hospital_id=? AND user_id=?", Long.class, hospital, target.id()));
    }

    @Test void provisioningFunctionsDoNotGrantDirectTableWritesAndAuditRejectsWrongRole() {
        for (String function : java.util.List.of("provision_hospital(uuid,uuid,boolean,text,text,boolean)", "provision_membership(uuid,uuid,uuid,text,boolean)")) {
            assertTrue(owner.queryForObject("SELECT has_function_privilege('medqueue_app',?,'EXECUTE')", Boolean.class, "medqueue." + function));
        }
        for (String function : java.util.List.of("provisioning_actor(uuid,uuid,boolean)", "bump_account_authorization()", "bump_membership_authorization()", "bump_hospital_authorization()")) {
            assertFalse(owner.queryForObject("SELECT has_function_privilege('medqueue_app',?,'EXECUTE')", Boolean.class, "medqueue." + function));
        }
        assertEquals(0L, owner.queryForObject("""
                SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace,
                    LATERAL aclexplode(p.proacl) a
                WHERE n.nspname='medqueue' AND p.proname IN ('provision_hospital','provision_membership','provisioning_actor',
                    'bump_account_authorization','bump_membership_authorization','bump_hospital_authorization')
                    AND a.grantee=0 AND a.privilege_type='EXECUTE'
                """, Long.class));
        assertFalse(owner.queryForObject("SELECT has_column_privilege('medqueue_app','medqueue.account','authorization_version','UPDATE')", Boolean.class));
        UUID hospital = directoryHospital(true);
        Fixture patient = directoryAccount("PATIENT", true), staff = directoryAccount("STAFF", true), platform = directoryAccount("SUPER_ADMIN", true);
        var runtime = new JdbcTemplate(new DriverManagerDataSource(db.getJdbcUrl(), "medqueue_app", runtimeSecret));
        assertEquals("FORBIDDEN", runtime.queryForObject("SELECT medqueue.provision_membership(?,?,?,'HOSPITAL_ADMIN',false)", String.class, patient.id(), hospital, staff.id()));
        assertEquals("FORBIDDEN", runtime.queryForObject("SELECT medqueue.provision_membership(?,?,?,'DOCTOR',false)", String.class, platform.id(), hospital, staff.id()));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> owner.update("""
                INSERT INTO medqueue.audit_event(actor_id,actor_role,hospital_id,action,resource_type,resource_id,after_code,correlation_id)
                VALUES (?,'HOSPITAL_ADMIN',?,'GRANT_ROLE','MEMBERSHIP',?,'HOSPITAL_ADMIN',?)
                """, staff.id(), hospital, patient.id().toString(), UUID.randomUUID()));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> owner.update("""
                INSERT INTO medqueue.audit_event(actor_id,actor_role,hospital_id,action,resource_type,resource_id,after_code,correlation_id)
                VALUES (?,'SUPER_ADMIN',?,'CREATE_HOSPITAL','HOSPITAL',?,'ACTIVE',?)
                """, platform.id(), hospital, UUID.randomUUID().toString(), UUID.randomUUID()));
        assertEquals(0L, provisioningAuditCount(hospital, "GRANT_ROLE"));
    }
    private String accountPath(UUID id) { return "/platform/accounts/" + id; }
    private long deactivationAudits(UUID id) {
        return owner.queryForObject("SELECT count(*) FROM medqueue.audit_event WHERE action='DEACTIVATE_ACCOUNT' AND resource_id=?", Long.class, id.toString());
    }
    @Test void platformDeactivationIsIdempotentAndInvalidatesAllOldSessions() throws Exception {
        Fixture target = directoryAccount("PATIENT", true);
        Session platform = csrf(authenticated(directoryAccount("SUPER_ADMIN", true)));
        String a = authenticated(target), b = authenticated(target);
        long before = version(target.id());
        var result = provision(platform, "PATCH", accountPath(target.id()), "{\"active\":false}");
        assertEquals(200, result.statusCode());
        assertEquals(target.id().toString(), body(result).path("id").asText());
        assertFalse(body(result).path("active").asBoolean());
        assertEquals(before+1, version(target.id()));
        assertEquals(1L, deactivationAudits(target.id()));
        assertEquals(200, provision(platform, "PATCH", accountPath(target.id()), "{\"active\":false}").statusCode());
        assertEquals(before+1, version(target.id()));
        assertEquals(1L, deactivationAudits(target.id()));
        problem(me(a, false), 401, "AUTH_REQUIRED");
        owner.update("UPDATE medqueue.account SET active=true WHERE id=?", target.id());
        problem(me(b, false), 401, "AUTH_REQUIRED");
        assertEquals(200, me(authenticated(target), false).statusCode());
    }

    @Test void deactivationRejectsSelfLockoutAndUnauthorizedOrMalformedRequests() throws Exception {
        Fixture actor = directoryAccount("SUPER_ADMIN", true), target = directoryAccount("STAFF", true);
        Session platform = csrf(authenticated(actor)), local = csrf(authenticated(target)), anonymous = csrf(null);
        String payload = "{\"active\":false}";
        problem(provision(platform, "PATCH", accountPath(actor.id()), payload), 409, "LAST_ADMIN");
        problem(provision(local, "PATCH", accountPath(target.id()), payload), 403, "FORBIDDEN");
        problem(provision(anonymous, "PATCH", accountPath(target.id()), payload), 401, "AUTH_REQUIRED");
        problem(provision(platform, "PATCH", accountPath(UUID.randomUUID()), payload), 404, "NOT_FOUND");
        for (String invalid : java.util.List.of("{\"active\":true}", "{\"active\":false,\"kind\":\"SUPER_ADMIN\"}", "{\"active\":\"false\"}"))
            problem(provision(platform, "PATCH", accountPath(target.id()), invalid), 400, "VALIDATION_FAILED");
        problem(request("PATCH", accountPath(target.id()), platform.cookie(), ORIGIN, null, null, payload, false), 403, "CSRF_INVALID");
        assertTrue(owner.queryForObject("SELECT active FROM medqueue.account WHERE id=?", Boolean.class, target.id()));
        assertEquals(0L, deactivationAudits(target.id()));
    }

    @Test void deactivationProtectsEveryHospitalIncludingInactiveOnes() throws Exception {
        UUID first = directoryHospital(true), second = directoryHospital(false);
        Fixture target = directoryAccount("STAFF", true), backup = directoryAccount("STAFF", true);
        directoryGrant(first, target, "HOSPITAL_ADMIN", true);
        directoryGrant(second, target, "HOSPITAL_ADMIN", true);
        directoryGrant(first, backup, "HOSPITAL_ADMIN", true);
        Session platform = csrf(authenticated(directoryAccount("SUPER_ADMIN", true)));
        long before = version(target.id());
        problem(provision(platform, "PATCH", accountPath(target.id()), "{\"active\":false}"), 409, "LAST_ADMIN");
        assertEquals(before, version(target.id()));
        assertEquals(0L, deactivationAudits(target.id()));
        directoryGrant(second, backup, "HOSPITAL_ADMIN", true);
        assertEquals(200, provision(platform, "PATCH", accountPath(target.id()), "{\"active\":false}").statusCode());
        assertEquals(1L, deactivationAudits(target.id()));
        assertEquals(2L, owner.queryForObject("SELECT count(*) FROM medqueue.membership WHERE user_id=? AND active", Long.class, target.id()));
    }

    @Test void competingPlatformDeactivationsCannotDisableBothActors() throws Exception {
        Fixture first = directoryAccount("SUPER_ADMIN", true), second = directoryAccount("SUPER_ADMIN", true);
        Session a = csrf(authenticated(first)), b = csrf(authenticated(second));
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var x = pool.submit(() -> { gate.await(); return provision(a, "PATCH", accountPath(second.id()), "{\"active\":false}"); });
            var y = pool.submit(() -> { gate.await(); return provision(b, "PATCH", accountPath(first.id()), "{\"active\":false}"); });
            gate.countDown();
            var one = x.get(30, java.util.concurrent.TimeUnit.SECONDS); var two = y.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(java.util.Set.of(200,401), java.util.Set.of(one.statusCode(), two.statusCode()));
        }
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.account WHERE id IN (?,?) AND active", Long.class, first.id(), second.id()));
        assertEquals(1L, deactivationAudits(first.id()) + deactivationAudits(second.id()));
    }

    @Test void deactivationAndMembershipRevocationCannotStrandHospital() throws Exception {
        UUID hospital = directoryHospital(true);
        Fixture first = directoryAccount("STAFF", true), second = directoryAccount("STAFF", true);
        directoryGrant(hospital, first, "HOSPITAL_ADMIN", true); directoryGrant(hospital, second, "HOSPITAL_ADMIN", true);
        Session platform = csrf(authenticated(directoryAccount("SUPER_ADMIN", true)));
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var x = pool.submit(() -> { gate.await(); return provision(platform, "PATCH", accountPath(first.id()), "{\"active\":false}"); });
            var y = pool.submit(() -> { gate.await(); return provision(platform, "DELETE", platformAdmins(hospital)+"/"+second.id(), null); });
            gate.countDown();
            int a = x.get(30, java.util.concurrent.TimeUnit.SECONDS).statusCode(), b = y.get(30, java.util.concurrent.TimeUnit.SECONDS).statusCode();
            assertTrue((a==200 && b==409) || (a==409 && b==204));
        }
        assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.membership m JOIN medqueue.account a ON a.id=m.user_id WHERE m.hospital_id=? AND m.active AND a.active AND m.role='HOSPITAL_ADMIN'", Long.class, hospital));
    }

    @Test void deactivationAuditFailureRollsBackAccountAndVersion() throws Exception {
        Fixture target = directoryAccount("PATIENT", true);
        Session platform = csrf(authenticated(directoryAccount("SUPER_ADMIN", true)));
        String old = authenticated(target); long before = version(target.id());
        owner.execute("REVOKE INSERT ON medqueue.audit_event FROM medqueue_app");
        try {
            problem(provision(platform, "PATCH", accountPath(target.id()), "{\"active\":false}"), 503, "TEMPORARILY_UNAVAILABLE");
            assertEquals(before, version(target.id()));
            assertEquals(200, me(old, false).statusCode());
            assertEquals(0L, deactivationAudits(target.id()));
        } finally { owner.execute("GRANT INSERT ON medqueue.audit_event TO medqueue_app"); }
        assertEquals(200, provision(platform, "PATCH", accountPath(target.id()), "{\"active\":false}").statusCode());
    }

    @Test void deactivationFunctionIsNarrowAndNotPublic() {
        assertTrue(owner.queryForObject("SELECT has_function_privilege('medqueue_app','medqueue.deactivate_account(uuid,uuid)','EXECUTE')", Boolean.class));
        assertFalse(owner.queryForObject("SELECT has_column_privilege('medqueue_app','medqueue.account','active','UPDATE')", Boolean.class));
        assertEquals(0L, owner.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace, LATERAL aclexplode(p.proacl) a WHERE n.nspname='medqueue' AND p.proname='deactivate_account' AND a.grantee=0 AND a.privilege_type='EXECUTE'", Long.class));
        Fixture patient = directoryAccount("PATIENT", true), target = directoryAccount("STAFF", true);
        var runtime = new JdbcTemplate(new DriverManagerDataSource(db.getJdbcUrl(), "medqueue_app", runtimeSecret));
        assertEquals("FORBIDDEN", runtime.queryForObject("SELECT medqueue.deactivate_account(?,?)", String.class, patient.id(), target.id()));
        assertEquals(0L, deactivationAudits(target.id()));
    }
    @Test void solePlatformAdministratorCannotBeDisabled() throws Exception {
        Fixture actor = directoryAccount("SUPER_ADMIN", true);
        var otherIds = owner.queryForList("SELECT id FROM medqueue.account WHERE kind='SUPER_ADMIN' AND active AND id<>?", UUID.class, actor.id());
        // Disposable fixture only; restore the other test accounts even if the assertion fails.
        try {
            for (UUID id : otherIds) owner.update("UPDATE medqueue.account SET active=false WHERE id=?", id);
            Session platform = csrf(authenticated(actor));
            problem(provision(platform, "PATCH", accountPath(actor.id()), "{\"active\":false}"), 409, "LAST_ADMIN");
            assertEquals(1L, owner.queryForObject("SELECT count(*) FROM medqueue.account WHERE kind='SUPER_ADMIN' AND active", Long.class));
            assertEquals(0L, deactivationAudits(actor.id()));
        } finally {
            for (UUID id : otherIds) owner.update("UPDATE medqueue.account SET active=true WHERE id=?", id);
        }
    }

    @Test void competingDeactivationsOfSameTargetProduceOneAudit() throws Exception {
        Fixture target = directoryAccount("STAFF", true), actor = directoryAccount("SUPER_ADMIN", true);
        Session a = csrf(authenticated(actor)), b = csrf(authenticated(actor));
        long before = version(target.id());
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var x = pool.submit(() -> { gate.await(); return provision(a, "PATCH", accountPath(target.id()), "{\"active\":false}"); });
            var y = pool.submit(() -> { gate.await(); return provision(b, "PATCH", accountPath(target.id()), "{\"active\":false}"); });
            gate.countDown();
            assertEquals(200, x.get(30, java.util.concurrent.TimeUnit.SECONDS).statusCode());
            assertEquals(200, y.get(30, java.util.concurrent.TimeUnit.SECONDS).statusCode());
        }
        assertEquals(before+1, version(target.id()));
        assertEquals(1L, deactivationAudits(target.id()));
    }

    // Phase 3/4: real HTTP, role boundaries, DB capacity and audit/receipt coupling.
    private String scheduleDay() { return TIME.get().plus(Duration.ofDays(3)).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().toString(); }
    private String scheduleBody(UUID doctor,String day,String start,String end) {
        return json.writeValueAsString(Map.of("doctorId",doctor.toString(),"startsAt",day+"T"+start+":00+05:30","endsAt",day+"T"+end+":00+05:30","slotMinutes",15));
    }
    private UUID scheduleDepartment(Session local,UUID hospital,String name) throws Exception {
        var r=provision(local,"POST","/hospitals/"+hospital+"/departments",json.writeValueAsString(Map.of("name",name)));
        assertEquals(201,r.statusCode());return UUID.fromString(body(r).path("id").asText());
    }
    private void scheduleAssignment(Session local,UUID hospital,UUID doctor,UUID department) throws Exception {
        assertEquals(201,provision(local,"PUT","/hospitals/"+hospital+"/doctors/"+doctor,json.writeValueAsString(Map.of("departmentId",department.toString(),"specialty","General medicine","defaultMinutes",15))).statusCode());
    }
    private HttpResponse<String> book(Session patient,UUID target,int slot,UUID key) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base+API+"/appointments")).timeout(Duration.ofSeconds(20))
            .header("Cookie",patient.cookie()).header("Origin",ORIGIN).header(patient.header(),patient.token()).header("Idempotency-Key",key.toString()).header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("sessionId",target.toString(),"slotNo",slot)))).build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void scheduleGridRejectsOverlapAcrossHospitalsAndEnforcesScopedRoles() throws Exception {
        UUID h=directoryHospital(true), other=directoryHospital(true);
        Fixture local=directoryAccount("STAFF",true), doctor=directoryAccount("STAFF",true), patient=directoryAccount("PATIENT",true);
        directoryGrant(h,local,"HOSPITAL_ADMIN",true);directoryGrant(other,local,"HOSPITAL_ADMIN",true);
        directoryGrant(h,doctor,"DOCTOR",true);directoryGrant(other,doctor,"DOCTOR",true);
        Session admin=csrf(authenticated(local)), clinician=csrf(authenticated(doctor)), member=csrf(authenticated(patient));
        UUID dep=scheduleDepartment(admin,h,"Medicine"), dep2=scheduleDepartment(admin,other,"Medicine");
        scheduleAssignment(admin,h,doctor.id(),dep);scheduleAssignment(admin,other,doctor.id(),dep2);
        var matching = body(request("GET","/hospitals?q="+h,null,null,null,null,null,false));
        assertEquals(1,matching.path("total").asInt());
        assertEquals(h.toString(),matching.path("items").get(0).path("id").asText());
        var found = request("GET","/doctors?q=mEDiCine",null,null,null,null,null,false);
        assertEquals(200,found.statusCode());
        assertTrue(body(found).path("total").asInt() >= 2);
        assertEquals(0,body(request("GET","/doctors?q=%25",null,null,null,null,null,false)).path("total").asInt());
        String day=scheduleDay(), path="/hospitals/"+h+"/sessions";
        problem(provision(member,"POST",path,scheduleBody(doctor.id(),day,"09:00","10:00")),403,"FORBIDDEN");
        var r=provision(clinician,"POST",path,scheduleBody(doctor.id(),day,"09:00","10:00"));assertEquals(201,r.statusCode());
        UUID sid=UUID.fromString(body(r).path("id").asText());
        assertEquals(4,owner.queryForObject("SELECT count(*) FROM medqueue.slot WHERE session_id=?",Integer.class,sid));
        problem(provision(admin,"POST","/hospitals/"+other+"/sessions",scheduleBody(doctor.id(),day,"09:30","10:30")),409,"SESSION_OVERLAP");
        assertEquals(201,provision(admin,"POST",path,scheduleBody(doctor.id(),day,"10:00","11:00")).statusCode());
        String slots="/hospitals/"+h+"/doctors/"+doctor.id()+"/slots?from="+day+"&to="+day;
        assertEquals(8,body(request("GET",slots,null,null,null,null,null,false)).path("total").asInt());
        assertEquals(200,provision(clinician,"PUT","/sessions/"+sid+"/slots/1/block","{\"blocked\":true}").statusCode());
        assertEquals(7,body(request("GET",slots,null,null,null,null,null,false)).path("total").asInt());
        problem(provision(admin,"DELETE",staffRole(h,doctor.id(),"DOCTOR"),null),409,"UNRESOLVED_VISITS");
        assertEquals(204,provision(clinician,"POST","/sessions/"+sid+"/retire",null).statusCode());
        assertEquals(4,body(request("GET",slots,null,null,null,null,null,false)).path("total").asInt());
        assertEquals(2L,provisioningAuditCount(h,"PUBLISH_SESSION"));
        assertEquals(1L,provisioningAuditCount(h,"SET_SLOT_BLOCKED"));
        assertEquals(1L,provisioningAuditCount(h,"RETIRE_SESSION"));
    }
    @Test void patientBookingRaceReplayCancellationAndLifecycleGuards() throws Exception {
        UUID h=directoryHospital(true);Fixture local=directoryAccount("STAFF",true), doctor=directoryAccount("STAFF",true), one=directoryAccount("PATIENT",true), two=directoryAccount("PATIENT",true);
        directoryGrant(h,local,"HOSPITAL_ADMIN",true);directoryGrant(h,doctor,"DOCTOR",true);
        Session admin=csrf(authenticated(local)), a=csrf(authenticated(one)), b=csrf(authenticated(two));
        UUID dep=scheduleDepartment(admin,h,"Medicine");scheduleAssignment(admin,h,doctor.id(),dep);
        String day=scheduleDay(); var published=provision(admin,"POST","/hospitals/"+h+"/sessions",scheduleBody(doctor.id(),day,"09:00","10:00"));assertEquals(201,published.statusCode());
        UUID sid=UUID.fromString(body(published).path("id").asText()), ka=UUID.randomUUID(), kb=UUID.randomUUID();
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        HttpResponse<String> ra,rb;
        try { var latch=new java.util.concurrent.CountDownLatch(1);var fa=pool.submit(()->{latch.await();return book(a,sid,1,ka);});var fb=pool.submit(()->{latch.await();return book(b,sid,1,kb);});latch.countDown();ra=fa.get(30,java.util.concurrent.TimeUnit.SECONDS);rb=fb.get(30,java.util.concurrent.TimeUnit.SECONDS); }
        finally { pool.shutdownNow(); }
        boolean aWon=ra.statusCode()==201;var winner=aWon?ra:rb;var loser=aWon?rb:ra;Session winning=aWon?a:b, losing=aWon?b:a;UUID key=aWon?ka:kb;
        assertEquals(201,winner.statusCode());problem(loser,409,"SLOT_TAKEN");String appointment=body(winner).path("id").asText();
        assertEquals(body(winner),body(book(winning,sid,1,key)));problem(book(winning,sid,2,key),409,"KEY_REUSED");
        problem(request("GET","/appointments/"+appointment,losing.cookie(),null,null,null,null,false),404,"NOT_FOUND");
        problem(provision(losing,"POST","/appointments/"+appointment+"/cancel",null),404,"NOT_FOUND");
        problem(provision(admin,"PUT","/sessions/"+sid+"/slots/1/block","{\"blocked\":true}"),409,"SLOT_IN_USE");
        problem(provision(admin,"POST","/sessions/"+sid+"/retire",null),409,"UNRESOLVED_VISITS");
        assertEquals(1,owner.queryForObject("SELECT count(*) FROM medqueue.appointment WHERE session_id=? AND status='CONFIRMED'",Integer.class,sid));
        String availability="/hospitals/"+h+"/doctors/"+doctor.id()+"/slots?from="+day+"&to="+day;
        assertEquals(3,body(request("GET",availability,null,null,null,null,null,false)).path("total").asInt());
        assertEquals(1,body(request("GET","/appointments/me",winning.cookie(),null,null,null,null,false)).path("total").asInt());
        assertEquals(0,body(request("GET","/appointments/me",losing.cookie(),null,null,null,null,false)).path("total").asInt());
        var cancelled=provision(winning,"POST","/appointments/"+appointment+"/cancel",null);assertEquals(200,cancelled.statusCode());assertEquals("CANCELLED",body(cancelled).path("status").asText());
        assertEquals(200,provision(winning,"POST","/appointments/"+appointment+"/cancel",null).statusCode());
        assertEquals(4,body(request("GET",availability,null,null,null,null,null,false)).path("total").asInt());
        assertEquals(body(winner),body(book(winning,sid,1,key))); // Replay returns original receipt, not a new visit.
        assertEquals(1L,provisioningAuditCount(h,"BOOK_APPOINTMENT"));assertEquals(1L,provisioningAuditCount(h,"CANCEL_APPOINTMENT"));
        assertEquals(2,owner.queryForObject("SELECT count(*) FROM medqueue.inbox_item WHERE appointment_id=?",Integer.class,UUID.fromString(appointment)));
        assertEquals(201,book(losing,sid,1,UUID.randomUUID()).statusCode());
    }
    @Test void queueLifecycleAndCrossPatientIsolation() throws Exception {
        UUID h=directoryHospital(true);Fixture local=directoryAccount("STAFF",true), doctor=directoryAccount("STAFF",true), otherDoctor=directoryAccount("STAFF",true), one=directoryAccount("PATIENT",true), two=directoryAccount("PATIENT",true);
        directoryGrant(h,local,"HOSPITAL_ADMIN",true);directoryGrant(h,doctor,"DOCTOR",true);directoryGrant(h,otherDoctor,"DOCTOR",true);
        Session admin=csrf(authenticated(local)), clinician=csrf(authenticated(doctor)), outsider=csrf(authenticated(otherDoctor)), a=csrf(authenticated(one)), b=csrf(authenticated(two));
        UUID dep=scheduleDepartment(admin,h,"Medicine");scheduleAssignment(admin,h,doctor.id(),dep);
        var published=provision(admin,"POST","/hospitals/"+h+"/sessions",scheduleBody(doctor.id(),scheduleDay(),"09:00","10:00"));assertEquals(201,published.statusCode());
        UUID sid=UUID.fromString(body(published).path("id").asText());var booked=book(a,sid,1,UUID.randomUUID());assertEquals(201,booked.statusCode());String id=body(booked).path("id").asText();
        problem(provision(a,"POST","/appointments/"+id+"/check-in",null),409,"INVALID_STATE");
        problem(request("GET","/appointments/"+id+"/queue",b.cookie(),null,null,null,null,false),404,"NOT_FOUND");
        problem(request("GET","/sessions/"+sid+"/queue",outsider.cookie(),null,null,null,null,false),404,"NOT_FOUND");
        // Synthetic owner-only fixture moves the session into the current window; runtime cannot modify these columns.
        Instant saved=TIME.get();try {
            TIME.set(Instant.now());a=csrf(authenticated(one));clinician=csrf(authenticated(doctor));owner.update("UPDATE medqueue.consultation_session SET starts_at=now()-interval '1 minute',ends_at=now()+interval '59 minutes' WHERE id=?",sid);
            var checked=provision(a,"POST","/appointments/"+id+"/check-in",null);assertEquals(200,checked.statusCode());assertEquals(1,body(checked).path("token").asInt());
            assertEquals(body(checked),body(provision(a,"POST","/appointments/"+id+"/check-in",null)));
            problem(provision(a,"POST","/appointments/"+id+"/cancel",null),409,"INVALID_STATE");
            String path="/sessions/"+sid+"/queue/"+id;
            problem(provision(clinician,"POST",path,"{\"action\":\"complete\"}"),409,"INVALID_STATE");
            for(String action:java.util.List.of("call","start","complete")) assertEquals(200,provision(clinician,"POST",path,json.writeValueAsString(Map.of("action",action))).statusCode());
            assertEquals("COMPLETED",body(request("GET","/appointments/"+id,a.cookie(),null,null,null,null,false)).path("status").asText());
            assertEquals(4,owner.queryForObject("SELECT count(*) FROM medqueue.queue_event WHERE appointment_id=?",Integer.class,UUID.fromString(id)));
        } finally {TIME.set(saved);}
    }
    @Test void endedSessionRequiresExplicitResolutionWithoutArtificialToken() throws Exception {
        UUID h=directoryHospital(true);Fixture local=directoryAccount("STAFF",true), doctor=directoryAccount("STAFF",true), other=directoryAccount("STAFF",true), patient=directoryAccount("PATIENT",true);
        directoryGrant(h,local,"HOSPITAL_ADMIN",true);directoryGrant(h,doctor,"DOCTOR",true);directoryGrant(h,other,"DOCTOR",true);
        Session admin=csrf(authenticated(local)), clinician=csrf(authenticated(doctor)), outsider=csrf(authenticated(other)), a=csrf(authenticated(patient));
        UUID dep=scheduleDepartment(admin,h,"Medicine");scheduleAssignment(admin,h,doctor.id(),dep);
        var published=provision(admin,"POST","/hospitals/"+h+"/sessions",scheduleBody(doctor.id(),scheduleDay(),"09:00","10:00"));assertEquals(201,published.statusCode());
        UUID sid=UUID.fromString(body(published).path("id").asText());var booked=book(a,sid,1,UUID.randomUUID());assertEquals(201,booked.statusCode());String id=body(booked).path("id").asText();
        String path="/sessions/"+sid+"/queue/"+id, absent="{\"action\":\"absent\"}";
        problem(provision(clinician,"POST",path,absent),409,"INVALID_STATE");
        problem(provision(outsider,"POST",path,absent),404,"NOT_FOUND");
        Instant saved=TIME.get();try {
            TIME.set(Instant.now());clinician=csrf(authenticated(doctor));a=csrf(authenticated(patient));
            owner.update("UPDATE medqueue.consultation_session SET starts_at=now()-interval '61 minutes',ends_at=now()-interval '1 minute' WHERE id=?",sid);
            problem(provision(clinician,"POST","/sessions/"+sid+"/retire",null),409,"UNRESOLVED_VISITS");
            var view=request("GET","/sessions/"+sid+"/queue",clinician.cookie(),null,null,null,null,false);
            assertEquals(200,view.statusCode());assertEquals(id,body(view).path("uncheckedIn").get(0).asText());
            assertEquals(204,provision(clinician,"POST",path,absent).statusCode());
            assertEquals(204,provision(clinician,"POST",path,absent).statusCode());
            var own=request("GET","/appointments/"+id+"/queue",a.cookie(),null,null,null,null,false);
            assertEquals(200,own.statusCode());assertEquals("NO_SHOW",body(own).path("appointmentStatus").asText());assertEquals(0,body(own).path("entries").size());assertEquals(0,body(own).path("uncheckedIn").size());
            assertEquals(0,owner.queryForObject("SELECT count(*) FROM medqueue.queue_entry WHERE appointment_id=?",Integer.class,UUID.fromString(id)));
            assertEquals(1,owner.queryForObject("SELECT count(*) FROM medqueue.queue_event WHERE appointment_id=? AND state='NO_SHOW'",Integer.class,UUID.fromString(id)));
            assertEquals(204,provision(clinician,"POST","/sessions/"+sid+"/retire",null).statusCode());
        } finally {TIME.set(saved);}
    }
    private HttpResponse<String> keyed(Session actor,String path,Map<String,Object> payload,UUID key) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base+API+path)).timeout(Duration.ofSeconds(20)).header("Cookie",actor.cookie()).header("Origin",ORIGIN).header(actor.header(),actor.token()).header("Idempotency-Key",key.toString()).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void receptionistBookingAndAtomicReplacement() throws Exception {
        UUID h=directoryHospital(true),other=directoryHospital(true);Fixture local=directoryAccount("STAFF",true),doctor=directoryAccount("STAFF",true),desk=directoryAccount("STAFF",true),one=directoryAccount("PATIENT",true),two=directoryAccount("PATIENT",true);
        directoryGrant(h,local,"HOSPITAL_ADMIN",true);directoryGrant(h,doctor,"DOCTOR",true);directoryGrant(h,desk,"RECEPTIONIST",true);
        Session admin=csrf(authenticated(local)),r=csrf(authenticated(desk)),a=csrf(authenticated(one)),b=csrf(authenticated(two));
        UUID dep=scheduleDepartment(admin,h,"Medicine");scheduleAssignment(admin,h,doctor.id(),dep);
        var published=provision(admin,"POST","/hospitals/"+h+"/sessions",scheduleBody(doctor.id(),scheduleDay(),"09:00","10:00"));assertEquals(201,published.statusCode());
        UUID sid=UUID.fromString(body(published).path("id").asText());
        Map<String,Object> payload=Map.of("patientId",one.id().toString(),"sessionId",sid.toString(),"slotNo",1);UUID key=UUID.randomUUID();
        problem(keyed(r,"/hospitals/"+other+"/appointments",payload,key),404,"NOT_FOUND");
        var booked=keyed(r,"/hospitals/"+h+"/appointments",payload,key);assertEquals(201,booked.statusCode());assertEquals(body(booked),body(keyed(r,"/hospitals/"+h+"/appointments",payload,key)));
        String id=body(booked).path("id").asText();assertEquals(201,book(b,sid,2,UUID.randomUUID()).statusCode());
        String path="/appointments/"+id+"/reschedule";UUID replacementKey=UUID.randomUUID();
        problem(keyed(a,path,Map.of("sessionId",sid.toString(),"slotNo",2),replacementKey),409,"SLOT_TAKEN");
        assertEquals("CONFIRMED",body(request("GET","/appointments/"+id,a.cookie(),null,null,null,null,false)).path("status").asText());
        Map<String,Object> replacement=Map.of("sessionId",sid.toString(),"slotNo",3);
        problem(keyed(b,path,replacement,replacementKey),404,"NOT_FOUND");
        var moved=keyed(a,path,replacement,replacementKey);assertEquals(201,moved.statusCode());assertEquals(id,body(moved).path("previousId").asText());assertEquals(body(moved),body(keyed(a,path,replacement,replacementKey)));
        assertEquals("CANCELLED",body(request("GET","/appointments/"+id,a.cookie(),null,null,null,null,false)).path("status").asText());
    }
}
