package com.medqueue.identity.application;

import com.medqueue.audit.application.AuditWriter;
import com.medqueue.identity.infrastructure.BootstrapAccounts;
import com.medqueue.identity.infrastructure.PasswordConfiguration;
import java.nio.CharBuffer;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BootstrapAdministratorIT {
    @Configuration
    @EnableTransactionManagement
    static class Transactions {}

    private final PostgreSQLContainer db = new PostgreSQLContainer("postgres:18.7");
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private JdbcTemplate owner;
    private JdbcTemplate runtime;
    private BootstrapAdministrator bootstrap;

    @BeforeAll
    void start() {
        db.start();
        var admin = new JdbcTemplate(source(db.getUsername(), db.getPassword()));
        String appSecret = UUID.randomUUID().toString();
        String migrationSecret = UUID.randomUUID().toString();
        // Generated UUIDs are test-only role credentials on this disposable server.
        admin.execute("CREATE ROLE medqueue_app LOGIN PASSWORD '" + appSecret + "'");
        admin.execute("CREATE ROLE medqueue_migrator LOGIN PASSWORD '" + migrationSecret + "'");
        admin.execute("CREATE SCHEMA medqueue AUTHORIZATION medqueue_migrator");
        admin.execute("ALTER ROLE medqueue_app SET search_path TO medqueue");
        var migrator = source("medqueue_migrator", migrationSecret);
        Flyway.configure().dataSource(migrator).defaultSchema("medqueue").target("1").load().migrate();
        Flyway.configure().dataSource(migrator).defaultSchema("medqueue").target("4").load().migrate();
        owner = new JdbcTemplate(migrator);
        verifyPopulatedV4Upgrade(migrator);
        var app = source("medqueue_app", appSecret);
        runtime = new JdbcTemplate(app);
        context.registerBean(JdbcTemplate.class, () -> runtime);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(app));
        context.register(Transactions.class, PasswordConfiguration.class, BootstrapAccounts.class,
                AuditWriter.class, BootstrapAdministrator.class);
        context.refresh();
        bootstrap = context.getBean(BootstrapAdministrator.class);
    }

    private void verifyPopulatedV4Upgrade(DataSource migrator) {
        // Synthetic, disposable pre-V5 rows including the original bootstrap audit shape.
        var encoder = new PasswordConfiguration().passwordEncoder();
        UUID admin = UUID.randomUUID(), staff = UUID.randomUUID(), hospital = UUID.randomUUID();
        owner.update("INSERT INTO medqueue.account(id,email,display_name,kind,password_hash) VALUES (?,?,'Before V5 admin','SUPER_ADMIN',?)",
                admin, "upgrade-admin@example.test", encoder.encode(UUID.randomUUID().toString()));
        owner.update("INSERT INTO medqueue.account(id,email,display_name,kind,password_hash) VALUES (?,?,'Before V5 staff','STAFF',?)",
                staff, "upgrade-staff@example.test", encoder.encode(UUID.randomUUID().toString()));
        owner.update("INSERT INTO medqueue.account(email,display_name,kind) VALUES ('upgrade-walkin@example.test','Before V5 walk-in','PATIENT')");
        owner.update("INSERT INTO medqueue.hospital(id,name,zone_id) VALUES (?,'Upgrade hospital','Asia/Kolkata')", hospital);
        owner.update("INSERT INTO medqueue.membership(hospital_id,user_id,role) VALUES (?,?,'DOCTOR')", hospital, staff);
        owner.update("""
                INSERT INTO medqueue.audit_event(actor_id,actor_role,action,resource_type,resource_id,after_code,correlation_id)
                VALUES (?,'SUPER_ADMIN','BOOTSTRAP_ADMIN','ACCOUNT',?,'SUPER_ADMIN',?)
                """, admin, admin.toString(), UUID.randomUUID());
        var tables = java.util.Map.of("account", "id", "hospital", "id", "membership", "hospital_id,user_id,role", "audit_event", "id");
        var before = new java.util.HashMap<String, java.util.List<java.util.Map<String, Object>>>();
        tables.forEach((table, order) -> before.put(table, owner.queryForList("SELECT * FROM medqueue." + table + " ORDER BY " + order)));
        Flyway.configure().dataSource(migrator).defaultSchema("medqueue").target("5").load().migrate();
        assertEquals(1, owner.queryForObject("SELECT count(*) FROM medqueue.flyway_schema_history WHERE version='5' AND success", Integer.class));
        // Do not include row contents or test hashes in assertion failures.
        tables.forEach((table, order) -> assertTrue(before.get(table).equals(owner.queryForList("SELECT * FROM medqueue." + table + " ORDER BY " + order)),
                "V5 must preserve existing " + table + " rows."));
        UUID patient = owner.queryForObject("INSERT INTO medqueue.account(email,display_name,kind,password_hash) VALUES ('upgrade-patient@example.test','Before V6 patient','PATIENT',?) RETURNING id",
                UUID.class, encoder.encode(UUID.randomUUID().toString()));
        owner.update("""
                INSERT INTO medqueue.audit_event(actor_id,actor_role,action,resource_type,resource_id,after_code,correlation_id)
                VALUES (?,'PATIENT','REGISTER_PATIENT','ACCOUNT',?,'PATIENT',?),
                       (?,'PATIENT','UPDATE_OWN_PROFILE','ACCOUNT',?,'DISPLAY_NAME_CHANGED',?)
                """, patient, patient.toString(), UUID.randomUUID(), patient, patient.toString(), UUID.randomUUID());
        tables.forEach((table, order) -> before.put(table, owner.queryForList("SELECT * FROM medqueue." + table + " ORDER BY " + order)));
        Flyway.configure().dataSource(migrator).defaultSchema("medqueue").target("6").load().migrate();
        assertEquals(1, owner.queryForObject("SELECT count(*) FROM medqueue.flyway_schema_history WHERE version='6' AND success", Integer.class));
        // Only the new epoch column may differ in shape; pre-existing values and audit events must survive.
        tables.forEach((table, order) -> {
            String fields = table.equals("account") ? "id,email,display_name,password_hash,kind,active,created_at" : "*";
            assertTrue(before.get(table).equals(owner.queryForList("SELECT " + fields + " FROM medqueue." + table + " ORDER BY " + order)),
                    "V6 must preserve existing " + table + " values.");
        });
        assertEquals(0, owner.queryForObject("SELECT count(*) FROM medqueue.account WHERE authorization_version<>0", Integer.class));
        tables.forEach((table, order) -> before.put(table, owner.queryForList("SELECT * FROM medqueue." + table + " ORDER BY " + order)));
        Flyway.configure().dataSource(migrator).defaultSchema("medqueue").target("7").load().migrate();
        assertEquals(1, owner.queryForObject("SELECT count(*) FROM medqueue.flyway_schema_history WHERE version='7' AND success", Integer.class));
        tables.forEach((table, order) -> assertTrue(before.get(table).equals(owner.queryForList("SELECT * FROM medqueue." + table + " ORDER BY " + order)),
                "V7 must preserve existing " + table + " values."));
        Flyway.configure().dataSource(migrator).defaultSchema("medqueue").load().migrate();
        assertEquals(2, owner.queryForObject("SELECT count(*) FROM medqueue.flyway_schema_history WHERE version IN ('8','9') AND success", Integer.class));
        assertEquals(1, owner.queryForObject("SELECT count(*) FROM medqueue.flyway_schema_history WHERE version='10' AND success", Integer.class));
        assertEquals(1, owner.queryForObject("SELECT count(*) FROM medqueue.flyway_schema_history WHERE version='11' AND success", Integer.class));
        assertEquals(1, owner.queryForObject("SELECT count(*) FROM medqueue.flyway_schema_history WHERE version='12' AND success", Integer.class));
        assertEquals(0,owner.queryForObject("SELECT count(*) FROM medqueue.hospital WHERE location IS NOT NULL",Integer.class));
        tables.forEach((table, order) -> {
            String fields=table.equals("hospital") ? "id,name,zone_id,active" : "*";
            assertTrue(before.get(table).equals(owner.queryForList("SELECT "+fields+" FROM medqueue."+table+" ORDER BY "+order)),
                "V8–V12 must preserve existing "+table+" values.");
        });
    }

    private DataSource source(String name, String password) {
        return new DriverManagerDataSource(db.getJdbcUrl(), name, password);
    }

    @BeforeEach
    void resetDisposableFixture() {
        owner.execute("TRUNCATE medqueue.patient_contact, medqueue.queue_event, medqueue.queue_entry, medqueue.inbox_item, medqueue.command_receipt, medqueue.appointment, medqueue.slot, medqueue.consultation_session, medqueue.doctor_assignment, medqueue.department, medqueue.audit_event, medqueue.membership, medqueue.hospital, medqueue.account");
    }

    @AfterAll
    void stop() {
        context.close();
        db.stop();
    }

    @Test
    void reportedEmailAndConsoleBufferCreateAMatchingCredential() {
        String fixture = " " + UUID.randomUUID() + " ";
        char[] input = fixture.toCharArray();
        try {
            assertTrue(bootstrap.createFirst("admin@medqueue.example", CharBuffer.wrap(input)));
        } finally {
            Arrays.fill(input, '\0');
        }
        String hash = runtime.queryForObject(
                "SELECT password_hash FROM account WHERE email='admin@medqueue.example'", String.class);
        var encoder = context.getBean(PasswordEncoder.class);
        assertTrue(encoder.matches(fixture, hash));
        assertFalse(encoder.matches(fixture.strip(), hash));
    }

    @Test
    void competingOperatorsCreateOneAuditedAccountAndRetryPreservesItsHash() throws Exception {
        String secret = UUID.randomUUID().toString();
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = java.util.stream.Stream.of("ONE@example.test", "TWO@example.test")
                    .map(email -> pool.submit(() -> {
                        gate.await();
                        return bootstrap.createFirst(email, secret);
                    })).toList();
            gate.countDown();
            assertNotEquals(attempts.get(0).get(20, TimeUnit.SECONDS), attempts.get(1).get(20, TimeUnit.SECONDS));
        }
        String hash = runtime.queryForObject("SELECT password_hash FROM account WHERE email = lower(email)", String.class);
        assertTrue(context.getBean(PasswordEncoder.class).matches(secret, hash));
        assertFalse(bootstrap.createFirst("another@example.test", UUID.randomUUID().toString()));
        assertTrue(hash.equals(runtime.queryForObject("SELECT password_hash FROM account", String.class)));
        assertEquals(1, owner.queryForObject("SELECT count(*) FROM medqueue.audit_event", Integer.class));
        assertThrows(DataAccessException.class, () -> runtime.execute("DELETE FROM audit_event"));
    }

    @Test
    void invalidOrOccupiedIdentityCannotBePromotedAndAuditFailureRollsBack() {
        String secret = UUID.randomUUID().toString();
        assertThrows(IllegalArgumentException.class, () -> bootstrap.createFirst("invalid", secret));
        assertThrows(IllegalArgumentException.class, () -> bootstrap.createFirst("ok@example.test", "short"));
        runtime.update("INSERT INTO account(email,display_name,kind) VALUES ('patient@example.test','Patient','PATIENT')");
        assertThrows(IllegalStateException.class, () -> bootstrap.createFirst("PATIENT@example.test", secret));
        owner.execute("REVOKE INSERT ON medqueue.audit_event FROM medqueue_app");
        try {
            assertThrows(DataAccessException.class, () -> bootstrap.createFirst("operator@example.test", secret));
            assertEquals(0, runtime.queryForObject("SELECT count(*) FROM account WHERE kind='SUPER_ADMIN'", Integer.class));
        } finally {
            owner.execute("GRANT INSERT ON medqueue.audit_event TO medqueue_app");
        }
    }

    @Test
    void hospitalRolesStayScopedAndOnlyStaffCanHoldThem() {
        UUID first = hospital("North");
        UUID second = hospital("South");
        UUID staff = owner.queryForObject("""
                INSERT INTO medqueue.account(email, display_name, kind, password_hash)
                VALUES ('staff@example.test','Staff','STAFF',?) RETURNING id
                """, UUID.class, context.getBean(PasswordEncoder.class).encode(UUID.randomUUID().toString()));
        UUID patient = owner.queryForObject("""
                INSERT INTO medqueue.account(email, display_name, kind)
                VALUES ('patient@example.test','Patient','PATIENT') RETURNING id
                """, UUID.class);
        String grant = "INSERT INTO medqueue.membership(hospital_id,user_id,role) VALUES (?,?,?)";
        owner.update(grant, first, staff, "DOCTOR");
        owner.update(grant, second, staff, "RECEPTIONIST");
        assertEquals(0, owner.queryForObject("""
                SELECT count(*) FROM medqueue.membership WHERE hospital_id=? AND user_id=? AND role='DOCTOR'
                """, Integer.class, second, staff));
        assertThrows(DataAccessException.class, () -> owner.update(grant, first, staff, "DOCTOR"));
        assertThrows(DataAccessException.class, () -> owner.update(grant, first, patient, "DOCTOR"));
        assertThrows(DataAccessException.class, () -> owner.update(grant, first, staff, "SUPER_ADMIN"));
        assertThrows(DataAccessException.class, () -> owner.update("UPDATE medqueue.account SET kind='PATIENT' WHERE id=?", staff));
        assertThrows(DataAccessException.class, () -> owner.execute(
                "INSERT INTO medqueue.account(email,display_name,kind) VALUES ('invalid@example.test','Staff','STAFF')"));
        assertThrows(DataAccessException.class, () -> runtime.update(grant, first, staff, "CLINICAL_STAFF"));
    }

    private UUID hospital(String name) {
        return owner.queryForObject("INSERT INTO medqueue.hospital(name,zone_id) VALUES (?,'Asia/Kolkata') RETURNING id",
                UUID.class, name);
    }
}
