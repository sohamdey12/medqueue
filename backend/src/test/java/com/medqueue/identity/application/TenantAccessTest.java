package com.medqueue.identity.application;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.medqueue.identity.application.TenantAccess.Decision.*;
import static com.medqueue.identity.application.TenantAccess.Role.*;

class TenantAccessTest {
    private static final UUID A = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID B = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Test void anonymousCannotUseEvenASuppliedRole() {
        assertEquals(AUTH_REQUIRED, TenantAccess.hospitalRole(false, "STAFF", Set.of(new TenantAccess.Grant(A, HOSPITAL_ADMIN)), HOSPITAL_ADMIN, A));
    }
    @Test void platformAndPatientDoNotInheritLocalAdministration() {
        assertEquals(FORBIDDEN, TenantAccess.hospitalRole(true, "SUPER_ADMIN", Set.of(new TenantAccess.Grant(A, HOSPITAL_ADMIN)), HOSPITAL_ADMIN, A));
        assertEquals(FORBIDDEN, TenantAccess.hospitalRole(true, "PATIENT", Set.of(new TenantAccess.Grant(A, HOSPITAL_ADMIN)), HOSPITAL_ADMIN, A));
    }
    @Test void roleCheckPrecedesHospitalExistence() {
        assertEquals(FORBIDDEN, TenantAccess.hospitalRole(true, "STAFF", Set.of(new TenantAccess.Grant(A, DOCTOR)), HOSPITAL_ADMIN, A));
        assertEquals(FORBIDDEN, TenantAccess.hospitalRole(true, "STAFF", Set.of(), HOSPITAL_ADMIN, B));
    }
    @Test void exactRoleScopeRequired() {
        assertEquals(ALLOW, TenantAccess.hospitalRole(true, "STAFF", Set.of(new TenantAccess.Grant(A, HOSPITAL_ADMIN)), HOSPITAL_ADMIN, A));
        assertEquals(NOT_FOUND, TenantAccess.hospitalRole(true, "STAFF", Set.of(new TenantAccess.Grant(A, HOSPITAL_ADMIN), new TenantAccess.Grant(B, DOCTOR)), HOSPITAL_ADMIN, B));
        assertEquals(ALLOW, TenantAccess.hospitalRole(true, "STAFF", Set.of(new TenantAccess.Grant(A, HOSPITAL_ADMIN), new TenantAccess.Grant(B, HOSPITAL_ADMIN)), HOSPITAL_ADMIN, B));
        assertEquals(FORBIDDEN, TenantAccess.hospitalRole(true, "STAFF", Set.of(new TenantAccess.Grant(A, HOSPITAL_ADMIN)), DOCTOR, A));
    }
    @Test void pageBoundsAndOffsetAreSafe() {
        assertEquals(0L, new DirectoryPage.Request(0, 20).offset());
        assertEquals(214748364700L, new DirectoryPage.Request(Integer.MAX_VALUE, 100).offset());
        assertThrows(IllegalArgumentException.class, () -> new DirectoryPage.Request(-1, 20));
        assertThrows(IllegalArgumentException.class, () -> new DirectoryPage.Request(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new DirectoryPage.Request(0, 101));
    }
}
