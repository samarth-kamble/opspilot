package com.opspilot.monitoring.security;

import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

/** Created only after local JWT and live Identity validation. */
public record MonitoringPrincipal(UUID organizationId, UUID userId) {
    public static MonitoringPrincipal from(Jwt jwt) {
        return new MonitoringPrincipal(UUID.fromString(jwt.getClaimAsString("org_id")), UUID.fromString(jwt.getSubject()));
    }
}
