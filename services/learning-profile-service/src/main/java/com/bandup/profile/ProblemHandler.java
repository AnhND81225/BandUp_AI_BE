package com.bandup.profile;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
class ProblemHandler {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ProblemDetail> domain(ResponseStatusException ex, HttpServletRequest request) {
        return problem(ex.getStatusCode(), ex.getReason(), request);
    }
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ProblemDetail> invalid(Exception ex, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request body", request);
    }
    @ExceptionHandler({org.springframework.transaction.CannotCreateTransactionException.class,
        org.springframework.dao.DataAccessResourceFailureException.class})
    ResponseEntity<ProblemDetail> unavailable(Exception ex, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Persistence temporarily unavailable", request);
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest request) {
        // A disconnected transaction may fail during rollback and wrap the original JDBC failure.
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null
                && (sql.getSQLState().startsWith("08") || java.util.Set.of("57P01", "57P02", "57P03").contains(sql.getSQLState()))) {
                return problem(HttpStatus.SERVICE_UNAVAILABLE, "Persistence temporarily unavailable", request);
            }
        }
        if (ex instanceof org.springframework.web.ErrorResponse error) {
            var status = error.getStatusCode();
            var known = HttpStatus.resolve(status.value());
            return problem(status, known == null ? "Request failed" : known.getReasonPhrase(), request);
        }
        org.slf4j.LoggerFactory.getLogger(ProblemHandler.class).warn("Request failed: type={}, requestId={}",ex.getClass().getSimpleName(),request.getAttribute("requestId"));
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Request could not be completed", request);
    }
    private ResponseEntity<ProblemDetail> problem(HttpStatusCode status, String message, HttpServletRequest request) {
        var body = ProblemDetail.forStatusAndDetail(status, message == null ? "Request failed" : message);
        body.setProperty("traceId", request.getAttribute("requestId"));
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
