package com.bandup.gateway;

import java.net.ConnectException;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@Order(-2)
class ProblemHandler implements ErrorWebExceptionHandler {
    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
        if (exchange.getResponse().isCommitted()) return Mono.error(error);
        int status = error instanceof ResponseStatusException ex ? ex.getStatusCode().value() : 500;
        for (Throwable cause=error; cause!=null; cause=cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof java.util.concurrent.TimeoutException
                || cause instanceof io.netty.handler.timeout.ReadTimeoutException) status=503;
        }
        return SecurityConfig.problem(exchange,status,status==503 ? "Service temporarily unavailable" : "Request could not be completed");
    }
}
