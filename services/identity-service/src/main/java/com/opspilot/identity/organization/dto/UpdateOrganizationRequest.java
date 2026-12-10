package com.opspilot.identity.organization.dto;

import java.util.*;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.opspilot.identity.organization.validation.OrganizationMetadata;

public record UpdateOrganizationRequest(
        @Size(min = 1, max = 150) @Pattern(regexp = ".*\\S.*") String name,
        @Size(max = 100) @Pattern(regexp = "[a-z0-9]+(?:-[a-z0-9]+)*") String slug,
        @Size(max = 2048) @Pattern(regexp = "(?:https?://[^\\s]+)?") String logo,
        @OrganizationMetadata Map<String, Object> metadata) {
    public UpdateOrganizationRequest {
        name = name == null ? null : name.strip();
        slug = slug == null ? null : slug.strip().toLowerCase(Locale.ROOT);
    }
    @AssertTrue(message = "At least one organization field is required")
    @JsonIgnore
    public boolean isAnyFieldSet() { return name != null || slug != null || logo != null || metadata != null; }
}
