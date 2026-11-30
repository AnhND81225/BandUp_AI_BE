package com.bandup.gateway;

import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
class AuthController {
    @GetMapping("/api/v1/auth/session")
    Map<String, Object> session(Authentication auth) {
        return auth == null ? Map.of("authenticated", false) : Map.of("authenticated", true, "subject", auth.getName());
    }

    @GetMapping("/api/v1/auth/csrf")
    Mono<Map<String, String>> csrf(ServerWebExchange exchange) {
        Mono<CsrfToken> token = exchange.getAttribute(CsrfToken.class.getName());
        return token.map(t -> Map.of("token", t.getToken(), "headerName", t.getHeaderName()));
    }
}
