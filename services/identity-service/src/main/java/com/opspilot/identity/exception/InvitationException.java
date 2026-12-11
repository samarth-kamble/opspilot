package com.opspilot.identity.exception;

import org.springframework.http.HttpStatus;

public class InvitationException extends RuntimeException {
    private final HttpStatus status;
    public InvitationException(HttpStatus status, String message) { super(message); this.status = status; }
    public HttpStatus status() { return status; }
    public static InvitationException invalid() { return new InvitationException(HttpStatus.BAD_REQUEST, "Invalid invitation."); }
    public static InvitationException conflict() { return new InvitationException(HttpStatus.CONFLICT, "Invitation is no longer pending or membership already exists."); }
    public static InvitationException forbidden() { return new InvitationException(HttpStatus.FORBIDDEN, "Invitation permission denied."); }
    public static InvitationException notFound() { return new InvitationException(HttpStatus.NOT_FOUND, "Invitation not found."); }
}
