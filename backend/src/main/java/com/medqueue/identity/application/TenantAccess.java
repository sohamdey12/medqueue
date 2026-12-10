package com.medqueue.identity.application;

import java.util.Collection;
import java.util.UUID;

/** Pure policy: role eligibility precedes scope; no administrative role inherits clinical rights. */
public final class TenantAccess {
    public enum Decision { ALLOW, AUTH_REQUIRED, FORBIDDEN, NOT_FOUND }
    public enum Role { HOSPITAL_ADMIN, DOCTOR, RECEPTIONIST, CLINICAL_STAFF }
    public record Grant(UUID hospitalId, Role role) {}
    private TenantAccess() {}

    /** Only active grants in active hospitals from the authoritative account read belong here. */
    public static Decision hospitalRole(boolean authenticated, String kind, Collection<Grant> activeGrants,
                                        Role requiredRole, UUID requestedHospital) {
        if (!authenticated) return Decision.AUTH_REQUIRED;
        if (!"STAFF".equals(kind)) return Decision.FORBIDDEN;
        boolean eligible = false;
        for (Grant grant : activeGrants) {
            if (grant.role() != requiredRole) continue;
            eligible = true;
            if (grant.hospitalId().equals(requestedHospital)) return Decision.ALLOW;
        }
        return eligible ? Decision.NOT_FOUND : Decision.FORBIDDEN;
    }
}
