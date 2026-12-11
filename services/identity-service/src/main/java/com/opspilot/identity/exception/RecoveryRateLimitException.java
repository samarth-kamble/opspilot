package com.opspilot.identity.exception;

public class RecoveryRateLimitException extends RuntimeException {
    private final long retryAfter;
    public RecoveryRateLimitException(long retryAfter) { this.retryAfter = retryAfter; }
    public long retryAfter() { return retryAfter; }
}
