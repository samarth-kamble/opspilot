package com.opspilot.identity.auth.exception;

public class LoginRateLimitException extends RuntimeException {
    private final long retryAfter;
    public LoginRateLimitException(long retryAfter) {
        super("Too many login attempts. Try again later.");
        this.retryAfter = retryAfter;
    }
    public long retryAfter() { return retryAfter; }
}
