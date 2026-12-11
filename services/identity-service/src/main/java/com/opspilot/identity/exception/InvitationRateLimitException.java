package com.opspilot.identity.exception;

public class InvitationRateLimitException extends RuntimeException {
    private final long retryAfter;
    public InvitationRateLimitException(long retryAfter) { this.retryAfter = retryAfter; }
    public long retryAfter() { return retryAfter; }
}
