package com.opspilot.identity.invitation.dto;

import java.util.List;

public record InvitationPage(List<InvitationResponse> items, int page, int size, boolean hasNext) {}
