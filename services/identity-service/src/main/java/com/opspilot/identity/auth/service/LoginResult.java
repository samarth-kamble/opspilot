package com.opspilot.identity.auth.service;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.opspilot.identity.auth.dto.LoginResponse;

// Internal result only: the raw refresh token must never be serialized as JSON.
public record LoginResult(LoginResponse response, @JsonIgnore String refreshToken) {
    @Override public String toString() { return "LoginResult[redacted]"; }
}
