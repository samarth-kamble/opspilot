package com.opspilot.identity.membership.dto;

import java.util.UUID;
import com.opspilot.identity.membership.enums.MembershipRole;

public record MemberResponse(UUID id, UUID userId, String name, String email, MembershipRole role, boolean active) {}
