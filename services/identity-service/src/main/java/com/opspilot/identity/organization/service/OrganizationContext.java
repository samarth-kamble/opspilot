package com.opspilot.identity.organization.service;

import java.util.UUID;
import com.opspilot.identity.membership.enums.MembershipRole;

public record OrganizationContext(UUID organizationId, MembershipRole role) {}
