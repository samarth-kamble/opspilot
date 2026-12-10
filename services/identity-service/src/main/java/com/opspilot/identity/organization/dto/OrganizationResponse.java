package com.opspilot.identity.organization.dto;

import java.time.Instant;
import java.util.*;
import com.opspilot.identity.membership.enums.MembershipRole;
import com.opspilot.identity.organization.entity.Organization;

public record OrganizationResponse(UUID id, String name, String slug, String logo, Map<String, Object> metadata,
        MembershipRole role, Instant createdAt, Instant updatedAt) {
    public static OrganizationResponse of(Organization organization, MembershipRole role) {
        return new OrganizationResponse(organization.getId(), organization.getName(), organization.getSlug(),
                organization.getLogo(), organization.getMetadata(), role, organization.getCreatedAt(), organization.getUpdatedAt());
    }
}
