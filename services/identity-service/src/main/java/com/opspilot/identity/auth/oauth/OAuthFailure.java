package com.opspilot.identity.auth.oauth;

import org.springframework.http.HttpStatus;

public class OAuthFailure extends RuntimeException {
    private final HttpStatus status;
    public OAuthFailure(HttpStatus status, String detail) { super(detail); this.status = status; }
    public HttpStatus status() { return status; }
    public static OAuthFailure invalid() { return new OAuthFailure(HttpStatus.BAD_REQUEST, "Invalid or expired OAuth transaction."); }
    public static OAuthFailure forbidden() { return new OAuthFailure(HttpStatus.FORBIDDEN, "Recent reauthentication is required."); }
    public static OAuthFailure conflict() { return new OAuthFailure(HttpStatus.CONFLICT, "Account cannot be connected automatically. Sign in and explicitly link it."); }
}
