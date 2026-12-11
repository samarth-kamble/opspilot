package com.opspilot.identity.exception;

import org.springframework.http.HttpStatus;

public class InvitationExpiredException extends InvitationException {
    public InvitationExpiredException() { super(HttpStatus.BAD_REQUEST, "Invitation has expired."); }
}
