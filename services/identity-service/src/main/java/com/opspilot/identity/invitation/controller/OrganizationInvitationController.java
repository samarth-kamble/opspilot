package com.opspilot.identity.invitation.controller;

import java.net.URI;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import com.opspilot.identity.invitation.dto.*;
import com.opspilot.identity.invitation.service.InvitationService;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{id}/invitations")
public class OrganizationInvitationController {
    private final InvitationService invitations;
    public OrganizationInvitationController(InvitationService invitations) { this.invitations = invitations; }
    @PostMapping
    public ResponseEntity<InvitationResponse> create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @Valid @RequestBody CreateInvitationRequest request) {
        var response = invitations.create(UUID.fromString(jwt.getSubject()), id, request);
        return ResponseEntity.created(URI.create("/api/v1/organizations/" + id + "/invitations/" + response.id())).body(response);
    }
    @GetMapping
    public InvitationPage list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return invitations.list(UUID.fromString(jwt.getSubject()), id, page, size);
    }
    @PostMapping("/{invitationId}/resend")
    public InvitationResponse resend(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID invitationId) {
        return invitations.resend(UUID.fromString(jwt.getSubject()), id, invitationId);
    }
    @DeleteMapping("/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID invitationId) {
        invitations.revoke(UUID.fromString(jwt.getSubject()), id, invitationId);
    }
}
