package com.opspilot.identity.session.dto;

import java.net.InetAddress;
import java.time.Instant;
import java.util.UUID;

public record SessionResponse(UUID id, String userAgent, String ipAddress, Instant createdAt, Instant expiresAt) {
    public SessionResponse(UUID id, String userAgent, InetAddress ip, Instant createdAt, Instant expiresAt) {
        this(id, userAgent, ip == null ? null : ip.getHostAddress(), createdAt, expiresAt);
    }
}
