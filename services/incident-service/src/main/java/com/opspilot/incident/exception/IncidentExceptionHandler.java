package com.opspilot.incident.exception;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
class IncidentExceptionHandler {
    @ExceptionHandler(IncidentProblems.Rejected.class)
    ProblemDetail rejected(IncidentProblems.Rejected failure, jakarta.servlet.http.HttpServletResponse response) {
        if (failure.status() == HttpStatus.SERVICE_UNAVAILABLE) response.setHeader("Retry-After", "5");
        if (failure.status() == HttpStatus.UNAUTHORIZED) response.setHeader("WWW-Authenticate", "Bearer");
        return ProblemDetail.forStatusAndDetail(failure.status(), failure.getMessage());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            HandlerMethodValidationException.class, MethodArgumentTypeMismatchException.class, ConstraintViolationException.class})
    ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "One or more request values are invalid.");
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail changed() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Incident state changed. Try again.");
    }

    @ExceptionHandler({DataAccessException.class, jakarta.persistence.PersistenceException.class,
            org.springframework.transaction.TransactionException.class})
    ProblemDetail dataAccessFailure() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "The service operation could not be completed.");
    }
}
