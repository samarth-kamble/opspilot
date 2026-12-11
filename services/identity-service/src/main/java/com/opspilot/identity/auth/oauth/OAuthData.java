package com.opspilot.identity.auth.oauth;

import java.time.Instant;
import java.util.UUID;

public final class OAuthData {
    private OAuthData() {}
    public record State(String provider, String mode, String verifier, String nonce, UUID user, UUID family, Instant recentUntil) {
        @Override public String toString() { return "OAuthState[redacted]"; }
    }
    public record Identity(String provider, String subject, String email, String name, boolean verified) {}
    public record Exchange(State state, Identity identity) {}
    public record Grant(UUID user, UUID family, Instant until) {}
}
