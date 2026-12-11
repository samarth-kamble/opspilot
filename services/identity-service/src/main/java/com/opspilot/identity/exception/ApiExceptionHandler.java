package com.opspilot.identity.exception;

import com.opspilot.identity.auth.exception.*;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private final com.opspilot.identity.auth.token.RefreshCookies cookies;

    public ApiExceptionHandler(com.opspilot.identity.auth.token.RefreshCookies cookies) { this.cookies = cookies; }

    @ExceptionHandler(com.opspilot.identity.organization.exception.OrganizationException.class)
    ProblemDetail organizationFailure(com.opspilot.identity.organization.exception.OrganizationException failure) {
        return ProblemDetail.forStatusAndDetail(failure.status(), failure.getMessage());
    }

    @ExceptionHandler(com.opspilot.identity.auth.oauth.OAuthFailure.class)
    ResponseEntity<ProblemDetail> oauthFailure(com.opspilot.identity.auth.oauth.OAuthFailure failure) {
        var response=ResponseEntity.status(failure.status()).cacheControl(CacheControl.noStore());
        if(failure.status()==HttpStatus.SERVICE_UNAVAILABLE)response.header(HttpHeaders.RETRY_AFTER,"5");
        return response.body(ProblemDetail.forStatusAndDetail(failure.status(),failure.getMessage()));
    }

    @ExceptionHandler(RecoveryTokenException.class)
    ProblemDetail invalidRecoveryToken() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid or expired token.");
    }
    @ExceptionHandler(RecoveryRateLimitException.class)
    ResponseEntity<ProblemDetail> recoveryLimited(RecoveryRateLimitException failure) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(failure.retryAfter()))
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later."));
    }

    @ExceptionHandler(InvitationException.class)
    ResponseEntity<ProblemDetail> invitationFailure(InvitationException failure) {
        var response = ResponseEntity.status(failure.status()).cacheControl(CacheControl.noStore());
        if (failure.status() == HttpStatus.SERVICE_UNAVAILABLE) response.header(HttpHeaders.RETRY_AFTER, "5");
        return response.body(ProblemDetail.forStatusAndDetail(failure.status(), failure.getMessage()));
    }

    @ExceptionHandler(InvitationRateLimitException.class)
    ResponseEntity<ProblemDetail> invitationRateLimited(InvitationRateLimitException failure) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(failure.retryAfter()))
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Too many invitation attempts."));
    }

    @ExceptionHandler(InvalidRefreshTokenException.class)
    ResponseEntity<ProblemDetail> invalidRefresh() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookies.clear().toString())
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid refresh token."));
    }

    @ExceptionHandler(RefreshRateLimitException.class)
    ResponseEntity<ProblemDetail> refreshRateLimited(RefreshRateLimitException failure) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(failure.retryAfter()))
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Too many refresh attempts."));
    }

    @ExceptionHandler(com.opspilot.identity.session.exception.SessionNotFoundException.class)
    ProblemDetail sessionNotFound() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Session not found.");
    }
    @ExceptionHandler(InvalidCredentialsException.class)
    ResponseEntity<ProblemDetail> invalidCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid email or password."));
    }

    @ExceptionHandler(LoginRateLimitException.class)
    ResponseEntity<ProblemDetail> loginRateLimited(LoginRateLimitException failure) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(failure.retryAfter()))
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many login attempts. Try again later."));
    }

    @ExceptionHandler(AbuseProtectionUnavailableException.class)
    ResponseEntity<ProblemDetail> abuseProtectionUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, "5")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                        "Authentication is temporarily unavailable."));
    }

    @ExceptionHandler(DuplicateEmailException.class)
    ProblemDetail duplicateEmail() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "An account with this email already exists.");
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed.");
        // Never include rejected values or exception messages: passwords may be present.
        problem.setProperty("errors", ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), error.getDefaultMessage())).toList());
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(ex,
                ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Malformed JSON request."),
                headers, status, request);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail methodValidation() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed.");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpectedFailure() {
        // Do not serialize or log persistence exceptions containing row/credential data.
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "The request could not be completed.");
    }

    private record FieldError(String field, String message) {}
}
