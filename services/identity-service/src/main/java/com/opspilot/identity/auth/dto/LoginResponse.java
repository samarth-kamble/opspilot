package com.opspilot.identity.auth.dto;

public record LoginResponse(String accessToken, String tokenType, long expiresIn, RegisterResponse user) {
    @Override public String toString() { return "LoginResponse[redacted]"; }
}
