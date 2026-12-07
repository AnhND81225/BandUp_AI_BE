package com.bandup.assessment.web;

import com.bandup.assessment.exception.DomainProblem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestControllerAdvice
public class ProblemHandler {
  private final ObjectMapper mapper;

  ProblemHandler(ObjectMapper mapper) {
    this.mapper = mapper;
  }

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<Map<String, Object>> domain(
      ResponseStatusException ex, HttpServletRequest request) {
    if (ex instanceof DomainProblem p) {
      var fields =
          p.field == null
              ? List.<Map<String, String>>of()
              : List.of(Map.of("field", p.field, "code", p.code, "message", p.getReason()));
      return response(
          p.getStatusCode().value(),
          p.code,
          p.getReason(),
          p.getStatusCode().value() == 409
              ? "CHECK_CURRENT_STATE"
              : p.getStatusCode().value() == 422 ? "CHECK_REQUEST" : "CHECK_JOB_STATUS",
          p.getStatusCode().value() == 429
              || p.getStatusCode().value() == 503
              || p.getStatusCode().value() == 504,
          fields,
          request);
    }
    return standard(ex.getStatusCode().value(), request);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<Map<String, Object>> invalidFields(
      MethodArgumentNotValidException ex, HttpServletRequest request) {
    var fields =
        ex.getBindingResult().getFieldErrors().stream()
            .map(e -> {
              String code =
                  switch (e.getCode() == null ? "" : e.getCode()) {
                    case "NotNull", "NotBlank" -> "REQUIRED";
                    case "DecimalMin", "Min" -> "MIN_VALUE";
                    case "DecimalMax", "Max" -> "MAX_VALUE";
                    case "Size" -> "INVALID_LENGTH";
                    default -> "INVALID_VALUE";
                  };
              return Map.of(
                  "field",
                  e.getField(),
                  "code",
                  code,
                  "message",
                  e.getDefaultMessage() == null
                      ? "Check this value before saving."
                      : e.getDefaultMessage());
            })
            .toList();
    return response(
        422,
        "VALIDATION_FAILED",
        "Check the listed AI operation fields before saving again.",
        "EDIT_AI",
        false,
        fields,
        request);
  }

  @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
  public ResponseEntity<Map<String, Object>> denied(Exception ex, HttpServletRequest request) {
    return standard(403, request);
  }

  @ExceptionHandler(
      org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  ResponseEntity<Map<String, Object>> invalidParameter(Exception ex, HttpServletRequest request) {
    return standard(400, request);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<Map<String, Object>> unreadable(
      HttpMessageNotReadableException ex, HttpServletRequest request) {
    for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
      if (cause instanceof tools.jackson.databind.exc.UnrecognizedPropertyException
          || cause instanceof tools.jackson.databind.exc.InvalidFormatException) {
        return response(
            422,
            "VALIDATION_FAILED",
            "Check the request fields and their formats before saving again.",
            "EDIT_AI",
            false,
            List.of(
                Map.of(
                    "field",
                    "request",
                    "code",
                    "INVALID_FIELD",
                    "message",
                    "Use only supported fields and value formats.")),
            request);
      }
    }
    return standard(400, request);
  }

  @ExceptionHandler({
    org.springframework.transaction.CannotCreateTransactionException.class,
    org.springframework.dao.DataAccessResourceFailureException.class
  })
  ResponseEntity<Map<String, Object>> unavailable(Exception ex, HttpServletRequest request) {
    return standard(503, request);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, Object>> unexpected(Exception ex, HttpServletRequest request) {
    // Rollback can replace the cause; Spring retains the original failure separately.
    List<Throwable> roots = new ArrayList<>();
    roots.add(ex);
    if (ex instanceof org.springframework.transaction.TransactionSystemException tx
        && tx.getApplicationException() != null) roots.add(tx.getApplicationException());
    for (Throwable root : roots)
      for (Throwable cause = root; cause != null; cause = cause.getCause()) {
        if (cause instanceof org.springframework.dao.DataAccessResourceFailureException
            || cause instanceof org.springframework.transaction.CannotCreateTransactionException)
          return standard(503, request);
        if (cause instanceof java.sql.SQLException sql
            && sql.getSQLState() != null
            && (sql.getSQLState().startsWith("08")
                || Set.of("57P01", "57P02", "57P03").contains(sql.getSQLState())))
          return standard(503, request);
      }
    if (ex instanceof org.springframework.web.ErrorResponse error)
      return standard(error.getStatusCode().value(), request);
    org.slf4j.LoggerFactory.getLogger(ProblemHandler.class)
        .warn(
            "Operation failed: code=UNEXPECTED_OPERATION_FAILURE, type={}, requestId={}",
            ex.getClass().getSimpleName(),
            request.getAttribute("requestId"));
    return standard(500, request);
  }

  public void security(HttpServletRequest request, HttpServletResponse response, int status)
      throws IOException {
    var result = standard(status, request);
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.getOutputStream().write(mapper.writeValueAsBytes(result.getBody()));
  }

  private ResponseEntity<Map<String, Object>> standard(int status, HttpServletRequest request) {
    boolean read = Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
    String code =
        switch (status) {
          case 400 -> "REQUEST_MALFORMED";
          case 401 -> "AUTH_REQUIRED";
          case 403 -> "ACCESS_DENIED";
          case 404 -> "RESOURCE_NOT_FOUND";
          case 405 -> "REQUEST_METHOD_NOT_ALLOWED";
          case 503 -> "SERVICE_TEMPORARILY_UNAVAILABLE";
          default -> "UNEXPECTED_OPERATION_FAILURE";
        };
    String detail =
        switch (status) {
          case 400 -> "The request body could not be read. Check the JSON format and retry once.";
          case 401 -> "Sign in again before accessing your learning data.";
          case 403 ->
              "You do not have permission to perform this action. Return to an authorized page.";
          case 404 -> "This item is unavailable. Return to your library or settings.";
          case 405 ->
              "This request method is not supported. Return to the app and use the available action.";
          case 503 ->
              "Practice storage is temporarily unavailable. Check current AI operation before retrying a change.";
          default ->
              request.getMethod().equals("GET")
                  ? "We could not load the requested AI operation information. Retry the read; share the reference ID if this continues."
                  : "We could not complete this AI operation change. Check its current state before retrying; share the reference ID if this continues.";
        };
    String action =
        switch (status) {
          case 401 -> "SIGN_IN";
          case 403, 404 -> "RETURN_TO_AUTHORIZED_PAGE";
          case 400, 405 -> "CHECK_REQUEST";
          default -> read ? "RETRY_REQUEST" : "CHECK_CURRENT_STATE";
        };
    return response(status, code, detail, action, status == 503 && read, List.of(), request);
  }

  private ResponseEntity<Map<String, Object>> response(
      int status,
      String code,
      String detail,
      String action,
      boolean retryable,
      List<Map<String, String>> fields,
      HttpServletRequest request) {
    String trace = org.slf4j.MDC.get("traceId");
    if (trace == null)
      trace = Objects.toString(request.getAttribute("requestId"), UUID.randomUUID().toString());
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", "urn:bandup:error:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    body.put(
        "title",
        switch (status) {
          case 401 -> "Sign-in required";
          case 403 -> "Action not permitted";
          case 404 -> "Item unavailable";
          case 409 -> "Practice changed";
          case 422 -> "Practice needs correction";
          case 503 -> "Practice temporarily unavailable";
          default -> "Practice request could not be completed";
        });
    body.put("status", status);
    body.put("detail", detail);
    body.put("instance", request.getRequestURI());
    body.put("code", code);
    body.put("traceId", trace);
    body.put("action", action);
    body.put("retryable", retryable);
    if (!fields.isEmpty()) body.put("fieldErrors", fields);
    var builder = ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
    if (status == 429) builder.header("Retry-After", "60");
    return builder.body(body);
  }
}
