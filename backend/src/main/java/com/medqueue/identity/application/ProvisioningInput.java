package com.medqueue.identity.application;

import java.time.ZoneId;
import java.util.UUID;

/** Only the documented provisioning fields are accepted; no caller-selected account kind. */
public final class ProvisioningInput {
    private ProvisioningInput() {}

    public static UUID uuid(String value) {
        if (value == null) throw invalid();
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) throw invalid();
        return id;
    }

    public static String hospitalName(String value) {
        if (value == null || value.length() > 120 || value.codePoints().anyMatch(cp ->
                Character.isISOControl(cp) || (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE))) throw invalid();
        String name = value.strip();
        if (name.isEmpty() || name.codePoints().allMatch(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp))) throw invalid();
        return name;
    }

    public static String zone(String value) {
        if (value == null || !ZoneId.getAvailableZoneIds().contains(value)) throw invalid();
        return value;
    }

    public static TenantAccess.Role subordinate(String value) {
        if (value == null) throw invalid();
        var role = TenantAccess.Role.valueOf(value);
        if (role == TenantAccess.Role.HOSPITAL_ADMIN) throw invalid();
        return role;
    }

    public record StaffInput(UUID existingId, String email, String displayName, String initialPassword) {
        public StaffInput {
            if (existingId == null) {
                email = ProfileInput.email(email);
                displayName = ProfileInput.displayName(displayName);
                ProfileInput.password(initialPassword);
            } else if (email != null || displayName != null || initialPassword != null) throw invalid();
        }
        @Override public String toString() { return "StaffInput[redacted]"; }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid provisioning input.");
    }
}
