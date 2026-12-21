package com.opspilot.incident.security;

import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

/** Created only after local JWT and live Identity validation. */
public record IncidentPrincipal(UUID organizationId, UUID userId) {
    public static IncidentPrincipal from(Jwt jwt) {
        return new IncidentPrincipal(UUID.fromString(jwt.getClaimAsString("org_id")), UUID.fromString(jwt.getSubject()));
    }
}
