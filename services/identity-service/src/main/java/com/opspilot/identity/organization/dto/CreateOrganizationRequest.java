package com.opspilot.identity.organization.dto;

import java.util.*;
import jakarta.validation.constraints.*;
import com.opspilot.identity.organization.validation.OrganizationMetadata;

public record CreateOrganizationRequest(
        @NotBlank @Size(max = 150) String name,
        @NotBlank @Size(max = 100) @Pattern(regexp = "[a-z0-9]+(?:-[a-z0-9]+)*") String slug,
        @Size(max = 2048) @Pattern(regexp = "(?:https?://[^\\s]+)?") String logo,
        @OrganizationMetadata Map<String, Object> metadata) {
    public CreateOrganizationRequest {
        name = name == null ? null : name.strip();
        slug = slug == null ? null : slug.strip().toLowerCase(Locale.ROOT);
    }
}
