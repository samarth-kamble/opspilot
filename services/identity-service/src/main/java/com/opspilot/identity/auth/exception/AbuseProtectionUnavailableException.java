package com.opspilot.identity.auth.exception;

public class AbuseProtectionUnavailableException extends RuntimeException {
    public AbuseProtectionUnavailableException() { super("Authentication is temporarily unavailable."); }
}
