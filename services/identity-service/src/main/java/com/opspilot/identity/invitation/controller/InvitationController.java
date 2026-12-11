package com.opspilot.identity.invitation.controller;

import java.util.UUID;
import jakarta.validation.Valid;
import com.opspilot.identity.invitation.dto.*;
import com.opspilot.identity.invitation.service.InvitationService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/invitations")
public class InvitationController {
    private final InvitationService invitations;
    public InvitationController(InvitationService invitations) { this.invitations = invitations; }
    @PostMapping("/accept")
    public AcceptedInvitationResponse accept(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody InvitationTokenRequest request) {
        return invitations.accept(UUID.fromString(jwt.getSubject()), request.token());
    }
    @PostMapping("/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reject(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody InvitationTokenRequest request) {
        invitations.reject(UUID.fromString(jwt.getSubject()), request.token());
    }
}
