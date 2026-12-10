package com.opspilot.identity.organization.controller;

import java.net.URI;
import java.util.*;
import jakarta.validation.Valid;
import com.opspilot.identity.organization.dto.*;
import com.opspilot.identity.organization.service.OrganizationService;
import com.opspilot.identity.auth.dto.LoginResponse;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations")
public class OrganizationController {
    private final OrganizationService organizations;
    public OrganizationController(OrganizationService organizations) { this.organizations = organizations; }
    @PostMapping
    public ResponseEntity<OrganizationResponse> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateOrganizationRequest request) {
        var result = organizations.create(user(jwt), request);
        return ResponseEntity.created(URI.create("/api/v1/organizations/" + result.id())).body(result);
    }
    @GetMapping
    public List<OrganizationResponse> list(@AuthenticationPrincipal Jwt jwt) { return organizations.list(user(jwt)); }
    @GetMapping("/{id}")
    public OrganizationResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) { return organizations.get(user(jwt), id); }
    @PatchMapping("/{id}")
    public OrganizationResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody UpdateOrganizationRequest request) {
        return organizations.update(user(jwt), id, request);
    }
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) { organizations.deactivate(user(jwt), id); }
    @PostMapping("/{id}/activate")
    public ResponseEntity<LoginResponse> activate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                organizations.activate(user(jwt), UUID.fromString(jwt.getClaimAsString("sid")), id));
    }
    private UUID user(Jwt jwt) { return UUID.fromString(jwt.getSubject()); }
}
