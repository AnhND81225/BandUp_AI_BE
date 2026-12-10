package com.bandup.gateway.auth;

import com.bandup.gateway.security.ActiveSessionFilter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
class IdentityController {
  private final ActiveSessionFilter identity;
  private final IdentityAccess access;

  IdentityController(ActiveSessionFilter identity, IdentityAccess access) {
    this.identity = identity;
    this.access = access;
  }

  @GetMapping("/api/v1/admin/identity/users")
  Mono<Map<String, Object>> find(ServerWebExchange exchange, @RequestParam String email) {
    exchange.getResponse().getHeaders().setCacheControl("no-store");
    return identity
        .claims(exchange)
        .flatMap(claims -> {
          IdentityAccess.authorize(claims);
          return identity
              .delegatedToken(exchange)
              .flatMap(token -> access.find(token, claims, email));
        });
  }

  @PostMapping("/api/v1/admin/identity/users/{id}/roles")
  Mono<Map<String, Object>> change(
      ServerWebExchange exchange,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody IdentityAccess.Change input) {
    exchange.getResponse().getHeaders().setCacheControl("no-store");
    return identity
        .claims(exchange)
        .flatMap(claims -> {
          IdentityAccess.authorize(claims);
          return identity
              .delegatedToken(exchange)
              .flatMap(token -> access.change(token, claims, id, key, input));
        });
  }
}
