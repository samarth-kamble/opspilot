package com.opspilot.identity.internal.controller;

import java.util.Set;
import java.util.UUID;

import com.opspilot.identity.membership.repository.MembershipRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class IncidentAssigneeController {
    private final MembershipRepository memberships;

    IncidentAssigneeController(MembershipRepository memberships) {
        this.memberships = memberships;
    }

    @PostMapping("/internal/v1/identity/incident-assignees/validate")
    ResponseEntity<Void> validate(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID userId) {
        String org = jwt.getClaimAsString("org_id");
        if (org == null || !Set.of("OWNER", "ADMIN", "ENGINEER").contains(jwt.getClaimAsString("role"))) {
            return ResponseEntity.status(403).build();
        }
        boolean eligible = memberships.eligibleAssignee(UUID.fromString(org), userId);
        return ResponseEntity.status(eligible ? 204 : 422).header("Cache-Control", "no-store").build();
    }
}
