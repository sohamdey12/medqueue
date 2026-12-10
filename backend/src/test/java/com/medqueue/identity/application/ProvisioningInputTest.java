package com.medqueue.identity.application;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProvisioningInputTest {
    @Test void hospitalNamesAreBoundedNormalizedAndWellFormed() {
        assertEquals("Synthetic Hospital", ProvisioningInput.hospitalName("  Synthetic Hospital  "));
        assertEquals(120, ProvisioningInput.hospitalName("x".repeat(120)).length());
        for (String invalid : new String[]{null,"", "  ", "\u00a0", "x\nname", "x".repeat(121), "\ud800"}) {
            assertThrows(IllegalArgumentException.class, () -> ProvisioningInput.hospitalName(invalid));
        }
    }

    @Test void namedTimeZonesNotOffsetsAreAccepted() {
        assertEquals("Asia/Kolkata", ProvisioningInput.zone("Asia/Kolkata"));
        assertEquals("America/New_York", ProvisioningInput.zone("America/New_York"));
        for (String invalid : new String[]{null, "", "+05:30", " Asia/Kolkata ", "asia/kolkata", "Mars/Olympus"}) {
            assertThrows(IllegalArgumentException.class, () -> ProvisioningInput.zone(invalid));
        }
    }

    @Test void canonicalUuidRequired() {
        UUID id = UUID.randomUUID();
        assertEquals(id, ProvisioningInput.uuid(id.toString().toUpperCase(java.util.Locale.ROOT)));
        for (String invalid : new String[]{null, "1-1-1-1-1", "not-an-id", " " + id}) {
            assertThrows(IllegalArgumentException.class, () -> ProvisioningInput.uuid(invalid));
        }
    }

    @Test void subordinateRolesNeverIncludeHospitalOrPlatformAdministrator() {
        assertEquals(TenantAccess.Role.DOCTOR, ProvisioningInput.subordinate("DOCTOR"));
        assertEquals(TenantAccess.Role.RECEPTIONIST, ProvisioningInput.subordinate("RECEPTIONIST"));
        assertEquals(TenantAccess.Role.CLINICAL_STAFF, ProvisioningInput.subordinate("CLINICAL_STAFF"));
        for (String invalid : new String[]{null,"HOSPITAL_ADMIN","SUPER_ADMIN","PATIENT","doctor"}) {
            assertThrows(IllegalArgumentException.class, () -> ProvisioningInput.subordinate(invalid));
        }
    }

    @Test void staffInputsAreExclusiveNormalizedAndCredentialRedacted() {
        String password = " a-long-test-password ";
        var staff = new ProvisioningInput.StaffInput(null, " STAFF@example.test ", " Test Staff ", password);
        assertEquals("staff@example.test", staff.email());
        assertEquals("Test Staff", staff.displayName());
        assertEquals(password, staff.initialPassword());
        assertFalse(staff.toString().contains(password));
        UUID existing = UUID.randomUUID();
        assertEquals(existing, new ProvisioningInput.StaffInput(existing, null, null, null).existingId());
        assertThrows(IllegalArgumentException.class, () -> new ProvisioningInput.StaffInput(existing, "staff@example.test", "Test", password));
        assertThrows(IllegalArgumentException.class, () -> new ProvisioningInput.StaffInput(null, "staff@example.test", "Test", "short"));
    }
}
