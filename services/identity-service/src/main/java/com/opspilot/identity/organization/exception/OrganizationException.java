package com.opspilot.identity.organization.exception;

import org.springframework.http.HttpStatus;

public class OrganizationException extends RuntimeException {
    private final HttpStatus status;
    public OrganizationException(HttpStatus status, String message) { super(message); this.status = status; }
    public HttpStatus status() { return status; }
    public static OrganizationException notFound() { return new OrganizationException(HttpStatus.NOT_FOUND, "Organization or membership not found."); }
    public static OrganizationException forbidden() { return new OrganizationException(HttpStatus.FORBIDDEN, "Insufficient organization permissions."); }
    public static OrganizationException conflict(String message) { return new OrganizationException(HttpStatus.CONFLICT, message); }
}
