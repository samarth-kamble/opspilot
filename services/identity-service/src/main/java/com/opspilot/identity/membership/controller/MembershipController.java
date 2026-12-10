package com.opspilot.identity.membership.controller;

import java.util.*;
import jakarta.validation.Valid;
import com.opspilot.identity.membership.dto.*;
import com.opspilot.identity.membership.service.MembershipService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{id}")
public class MembershipController {
    private final MembershipService memberships;
    public MembershipController(MembershipService memberships) { this.memberships = memberships; }
    @GetMapping("/members")
    public List<MemberResponse> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) { return memberships.list(user(jwt), id); }
    @PatchMapping("/members/{memberId}")
    public MemberResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID memberId,
            @Valid @RequestBody UpdateMemberRequest request) { return memberships.update(user(jwt), id, memberId, request.role()); }
    @DeleteMapping("/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID memberId) { memberships.remove(user(jwt), id, memberId); }
    @PostMapping("/transfer-ownership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void transfer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody TransferOwnershipRequest request) {
        memberships.transfer(user(jwt), id, request.memberId());
    }
    private UUID user(Jwt jwt) { return UUID.fromString(jwt.getSubject()); }
}
