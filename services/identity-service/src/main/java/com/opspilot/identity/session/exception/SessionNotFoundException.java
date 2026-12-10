package com.opspilot.identity.session.exception;

public class SessionNotFoundException extends RuntimeException {
    public SessionNotFoundException() { super("Session not found."); }
}
