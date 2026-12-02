package com.bandup.gateway;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
class AdminController {
    private final ActiveSessionFilter identity;
    AdminController(ActiveSessionFilter identity) { this.identity = identity; }

    static final Map<String, Set<String>> GRANTS = Map.of(
        "AI_VIEWER", Set.of("admin:access", "ai:usage:read", "ai:jobs:read", "audit:own:read"),
        "AI_OPERATOR", Set.of("admin:access", "ai:usage:read", "ai:jobs:read", "ai:jobs:operate", "incidents:operate", "audit:own:read"),
        "AI_BUDGET_MANAGER", Set.of("admin:access", "ai:usage:read", "ai:jobs:read", "ai:budget:manage", "audit:own:read"),
        "SECURITY_ADMIN", Set.of("admin:access", "audit:security:read", "identity:roles:manage"));

    static List<String> roles(Map<String, Object> claims) {
        if (!(claims.get("resource_access") instanceof Map<?, ?> resources)
            || !(resources.get("bandup-admin") instanceof Map<?, ?> client)
            || !(client.get("roles") instanceof Collection<?> roles)) return List.of();
        return roles.stream().filter(String.class::isInstance).map(String.class::cast)
            .filter(GRANTS::containsKey).distinct().sorted().toList();
    }

    @GetMapping("/api/v1/admin/me/permissions")
    Mono<Map<String, Object>> permissions(ServerWebExchange exchange) {
        exchange.getResponse().getHeaders().setCacheControl("no-store");
        // Read the current access token via the IdP, never cached ID-token/UI roles.
        return identity.claims(exchange).map(claims -> {
            var roles = roles(claims);
            if (roles.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            var permissions = roles.stream().flatMap(role -> GRANTS.get(role).stream()).distinct().sorted().toList();
            return Map.<String, Object>of("roles", roles, "permissions", permissions);
        });
    }
}
