package com.bandup.gateway.web;

import java.net.ConnectException;
import java.util.*;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

@Component
@Order(-2)
public class ProblemHandler implements ErrorWebExceptionHandler {
  private final ObjectMapper mapper;

  public ProblemHandler(ObjectMapper mapper) {
    this.mapper = mapper;
  }

  @Override
  public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
    if (exchange.getResponse().isCommitted()) return Mono.error(error);
    int status = error instanceof ResponseStatusException ex ? ex.getStatusCode().value() : 500;
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof ConnectException
          || cause instanceof reactor.netty.http.client.PrematureCloseException) status = 503;
      if (cause instanceof java.util.concurrent.TimeoutException
          || cause instanceof io.netty.handler.timeout.ReadTimeoutException) status = 504;
    }
    if (status >= 500)
      org.slf4j.LoggerFactory.getLogger(ProblemHandler.class)
          .warn(
              "Gateway operation failed: status={}, type={}",
              status,
              error.getClass().getSimpleName());
    return respond(exchange, status);
  }

  public Mono<Void> respond(ServerWebExchange exchange, int status) {
    var response = exchange.getResponse();
    response.setStatusCode(HttpStatusCode.valueOf(status));
    response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
    boolean read =
        Set.of("GET", "HEAD", "OPTIONS").contains(exchange.getRequest().getMethod().name());
    String code =
        switch (status) {
          case 400 -> "REQUEST_MALFORMED";
          case 401 -> "AUTH_REQUIRED";
          case 403 -> "ACCESS_DENIED";
          case 404 -> "RESOURCE_NOT_FOUND";
          case 429 -> "REQUEST_RATE_LIMITED";
          case 503 -> "SERVICE_TEMPORARILY_UNAVAILABLE";
          case 504 -> "SERVICE_TIMEOUT";
          default -> "UNEXPECTED_OPERATION_FAILURE";
        };
    String detail =
        switch (status) {
          case 401 -> "Sign in again before accessing your learning data.";
          case 403 ->
              "The security check did not allow this action. Refresh the page or return to an authorized page.";
          case 404 -> "This item is unavailable. Return to your library or settings.";
          case 400 -> "The request could not be read. Check its format before trying again.";
          case 429 ->
              "Too many requests. Wait for Retry-After before trying again; this request was not forwarded.";
          case 503 ->
              "The requested service is temporarily unavailable. Check the current state before retrying a change.";
          case 504 ->
              "The service did not respond in time. Check the current state before retrying a change.";
          default ->
              "We could not complete this request. Check the current state or retry a read; share the reference ID if this continues.";
        };
    String action =
        status == 429
            ? "WAIT_AND_RETRY"
            : status == 401
                ? "SIGN_IN"
                : status == 403 || status == 404
                    ? "RETURN_TO_AUTHORIZED_PAGE"
                    : status == 400
                        ? "CHECK_REQUEST"
                        : read ? "RETRY_REQUEST" : "CHECK_CURRENT_STATE";
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", "urn:bandup:error:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    body.put(
        "title",
        switch (status) {
          case 401 -> "Sign-in required";
          case 403 -> "Action not permitted";
          case 404 -> "Item unavailable";
          case 503, 504 -> "Service temporarily unavailable";
          default -> "Request could not be completed";
        });
    body.put("status", status);
    body.put("detail", detail);
    body.put("instance", exchange.getRequest().getPath().value());
    body.put("code", code);
    body.put("action", action);
    body.put("retryable", (status == 429 || status == 503 || status == 504) && read);
    body.put(
        "traceId",
        Objects.toString(
            response.getHeaders().getFirst("X-Request-Id"), UUID.randomUUID().toString()));
    return response.writeWith(
        Mono.just(response.bufferFactory().wrap(mapper.writeValueAsBytes(body))));
  }
}
