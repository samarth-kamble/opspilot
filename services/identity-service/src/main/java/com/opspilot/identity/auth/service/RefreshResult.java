package com.opspilot.identity.auth.service;

import java.time.Instant;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.opspilot.identity.auth.dto.LoginResponse;

public record RefreshResult(LoginResponse response, @JsonIgnore String refreshToken, @JsonIgnore Instant expiresAt) {
    @Override public String toString() { return "RefreshResult[redacted]"; }
}
