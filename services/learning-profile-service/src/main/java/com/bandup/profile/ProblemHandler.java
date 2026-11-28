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
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest request) {
        org.slf4j.LoggerFactory.getLogger(ProblemHandler.class).warn("Request failed: type={}, requestId={}",ex.getClass().getSimpleName(),request.getAttribute("requestId"));
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Request could not be completed", request);
    }
    private ResponseEntity<ProblemDetail> problem(HttpStatusCode status, String message, HttpServletRequest request) {
        var body = ProblemDetail.forStatusAndDetail(status, message == null ? "Request failed" : message);
        body.setProperty("traceId", request.getAttribute("requestId"));
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
