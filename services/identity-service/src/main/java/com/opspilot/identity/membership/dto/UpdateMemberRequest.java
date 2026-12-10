package com.opspilot.identity.membership.dto;

import jakarta.validation.constraints.NotNull;
import com.opspilot.identity.membership.enums.MembershipRole;

public record UpdateMemberRequest(@NotNull MembershipRole role) {}
