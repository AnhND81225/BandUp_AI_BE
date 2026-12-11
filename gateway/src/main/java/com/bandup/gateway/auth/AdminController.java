package com.bandup.gateway.auth;

import com.bandup.gateway.security.ActiveSessionFilter;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
public class AdminController {
  private final ActiveSessionFilter identity;

  AdminController(ActiveSessionFilter identity) {
    this.identity = identity;
  }

  static final Map<String, Set<String>> GRANTS =
      Map.of(
          "ADMIN", Set.of("admin:access", "content:owner-publish"),
          "AI_VIEWER",
              Set.of(
                  "admin:access",
                  "ai:usage:read",
                  "ai:jobs:read",
                  "incidents:read",
                  "audit:own:read"),
          "AI_OPERATOR",
              Set.of(
                  "admin:access",
                  "ai:usage:read",
                  "ai:jobs:read",
                  "ai:jobs:operate",
                  "incidents:operate",
                  "incidents:read",
                  "audit:own:read"),
          "AI_BUDGET_MANAGER",
              Set.of(
                  "admin:access",
                  "ai:usage:read",
                  "ai:jobs:read",
                  "ai:budget:manage",
                  "audit:own:read"),
          "SECURITY_ADMIN",
              Set.of(
                  "admin:access",
                  "audit:security:read",
                  "identity:roles:manage",
                  "privacy:manage"));

  static final Map<String, Set<String>> CONTENT_GRANTS =
      Map.of(
          "KNOWLEDGE_AUTHOR", Set.of("admin:access", "content:author"),
          "KNOWLEDGE_REVIEWER", Set.of("admin:access", "content:review"),
          "KNOWLEDGE_PUBLISHER", Set.of("admin:access", "content:publish"));

  static List<String> roles(Map<String, Object> claims) {
    var effective = new TreeSet<String>();
    if (!(claims.get("resource_access") instanceof Map<?, ?> resources)) return List.of();
    if (resources.get("bandup-admin") instanceof Map<?, ?> client
        && client.get("roles") instanceof Collection<?> roles)
      roles.stream()
          .filter(String.class::isInstance)
          .map(String.class::cast)
          .filter(GRANTS::containsKey)
          .forEach(effective::add);
    Collection<?> realmRoles =
        claims.get("realm_access") instanceof Map<?, ?> realm
                && realm.get("roles") instanceof Collection<?> values
            ? values
            : List.of();
    if (resources.get("bandup-content") instanceof Map<?, ?> client
        && client.get("roles") instanceof Collection<?> roles)
      roles.stream()
          .filter(String.class::isInstance)
          .map(String.class::cast)
          .filter(CONTENT_GRANTS::containsKey)
          .filter(role ->
              role.equals("KNOWLEDGE_PUBLISHER")
                  || realmRoles.contains(
                      role.equals("KNOWLEDGE_AUTHOR") ? "CONTENT_AUTHOR" : "CONTENT_REVIEWER"))
          .forEach(effective::add);
    return List.copyOf(effective);
  }

  @GetMapping("/api/v1/admin/me/permissions")
  Mono<Map<String, Object>> permissions(ServerWebExchange exchange) {
    exchange.getResponse().getHeaders().setCacheControl("no-store");
    // Read the current access token via the IdP, never cached ID-token/UI roles.
    return identity
        .claims(exchange)
        .map(claims -> {
          var roles = roles(claims);
          if (roles.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
          var permissions =
              roles.stream()
                  .flatMap(role ->
                      GRANTS
                          .getOrDefault(role, CONTENT_GRANTS.getOrDefault(role, Set.of()))
                          .stream())
                  .distinct()
                  .sorted()
                  .toList();
          return Map.<String, Object>of("roles", roles, "permissions", permissions);
        });
  }
}
