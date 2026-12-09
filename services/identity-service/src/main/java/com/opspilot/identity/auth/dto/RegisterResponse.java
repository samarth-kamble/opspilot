package com.opspilot.identity.auth.dto;

import java.util.UUID;

public record RegisterResponse(UUID id, String name, String email, boolean emailVerified) {}
