package com.kushalk.ledger.web;

import com.kushalk.ledger.domain.DomainException;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Renders every error as application/problem+json (RFC 7807). */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ProblemDetail> domain(DomainException e) {
        HttpStatus status;
        String type;
        if (e instanceof DomainException.AccountNotFound) {
            status = HttpStatus.NOT_FOUND;
            type = "account-not-found";
        } else if (e instanceof DomainException.InsufficientFunds) {
            status = HttpStatus.UNPROCESSABLE_ENTITY;
            type = "insufficient-funds";
        } else if (e instanceof DomainException.IdempotencyConflict) {
            status = HttpStatus.CONFLICT;
            type = "idempotency-key-reuse";
        } else if (e instanceof DomainException.ConcurrentUpdate) {
            status = HttpStatus.CONFLICT;
            type = "concurrent-update";
        } else if (e instanceof DomainException.RateLimited) {
            status = HttpStatus.TOO_MANY_REQUESTS;
            type = "rate-limited";
        } else if (e instanceof DomainException.CurrencyMismatch) {
            status = HttpStatus.UNPROCESSABLE_ENTITY;
            type = "currency-mismatch";
        } else {
            status = HttpStatus.UNPROCESSABLE_ENTITY;
            type = "invalid-transfer";
        }
        ProblemDetail pd = problem(status, type, e.getMessage());
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (e instanceof DomainException.RateLimited rl) {
            builder.header(HttpHeaders.RETRY_AFTER, Long.toString(rl.retryAfterSeconds()));
        }
        return builder.body(pd);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> badArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(problem(HttpStatus.BAD_REQUEST, "invalid-request", e.getMessage()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> integrity(DataIntegrityViolationException e) {
        log.warn("data integrity violation: {}", e.getMostSpecificCause().getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(problem(HttpStatus.CONFLICT, "constraint-violation", "request violates a ledger constraint"));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers, HttpStatusCode status,
                                                                  WebRequest request) {
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "validation-failed", "request body failed validation");
        List<String> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .toList();
        pd.setProperty("errors", errors);
        return handleExceptionInternal(ex, pd, headers, HttpStatus.BAD_REQUEST, request);
    }

    /** Spring 6.1+ raises this (not MethodArgumentNotValid) once a handler also validates headers/params. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
                                                                            HttpHeaders headers, HttpStatusCode status,
                                                                            WebRequest request) {
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "validation-failed", "request failed validation");
        List<String> errors = ex.getParameterValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream().map(e -> {
                    String field = e instanceof FieldError fe ? fe.getField()
                            : r.getMethodParameter().getParameterName();
                    return field + ": " + e.getDefaultMessage();
                }))
                .toList();
        pd.setProperty("errors", errors);
        return handleExceptionInternal(ex, pd, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static ProblemDetail problem(HttpStatus status, String type, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create("urn:problem:ledger:" + type));
        pd.setTitle(status.getReasonPhrase());
        return pd;
    }
}
