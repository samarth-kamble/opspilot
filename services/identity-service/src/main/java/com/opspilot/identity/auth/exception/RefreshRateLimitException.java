package com.opspilot.identity.auth.exception;

public class RefreshRateLimitException extends RuntimeException {
    private final long retryAfter;
    public RefreshRateLimitException(long retryAfter) {
        super("Too many refresh attempts.");
        this.retryAfter = retryAfter;
    }
    public long retryAfter() { return retryAfter; }
}
