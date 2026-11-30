package com.bandup.gateway;

import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/** Live identity check at the BFF boundary: disabled/deleted/revoked accounts cannot reuse a cached JWT. */
@Component
class ActiveSessionFilter implements GlobalFilter, Ordered {
    private final WebClient identity;
    private final ReactiveOAuth2AuthorizedClientManager clients;
    private final ProblemHandler problems;
    ActiveSessionFilter(ReactiveOAuth2AuthorizedClientManager clients, ProblemHandler problems,
        @Value("${OIDC_INTERNAL_BASE}") String base, @Value("${BFF_CLIENT_SECRET}") String secret) {
        this.clients = clients; this.problems = problems;
        identity = WebClient.builder().baseUrl(base)
            .clientConnector(new ReactorClientHttpConnector(HttpClient.create().responseTimeout(Duration.ofSeconds(2))))
            .defaultHeaders(headers -> headers.setBasicAuth("bandup-bff", secret)).build();
    }
    static class IdentityUnavailable extends RuntimeException { IdentityUnavailable(Throwable cause) { super(cause); } }
    @Override public int getOrder() { return -100; }
    @Override public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!exchange.getRequest().getPath().value().startsWith("/api/v1/profile/")) return chain.filter(exchange);
        return exchange.getPrincipal().cast(Authentication.class).flatMap(auth -> {
            Mono<String> token;
            if (auth instanceof JwtAuthenticationToken jwt) token = Mono.just(jwt.getToken().getTokenValue());
            else if (auth instanceof OAuth2AuthenticationToken oauth) token = clients.authorize(OAuth2AuthorizeRequest
                .withClientRegistrationId(oauth.getAuthorizedClientRegistrationId()).principal(auth)
                .attribute(ServerWebExchange.class.getName(), exchange).build())
                .map(client -> client.getAccessToken().getTokenValue())
                .timeout(Duration.ofSeconds(3)).onErrorMap(java.util.concurrent.TimeoutException.class, IdentityUnavailable::new);
            else token = Mono.empty();
            return token.flatMap(value -> identity.post().uri("/protocol/openid-connect/token/introspect")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("token", value)).retrieve().bodyToMono(Map.class).timeout(Duration.ofSeconds(3))
                .onErrorMap(error -> new IdentityUnavailable(error))
                .map(body -> {
                    boolean active = Boolean.TRUE.equals(body.get("active"));
                    if (!active) org.slf4j.LoggerFactory.getLogger(ActiveSessionFilter.class).warn("BFF identity session is inactive");
                    return active;
                }))
                .defaultIfEmpty(false)
                .onErrorResume(org.springframework.security.oauth2.core.OAuth2AuthorizationException.class, error -> {
                    org.slf4j.LoggerFactory.getLogger(ActiveSessionFilter.class).warn("BFF renewal rejected: code={}", error.getError().getErrorCode());
                    return Mono.just(false);
                })
                .flatMap(active -> active ? chain.filter(exchange) : exchange.getSession().flatMap(session -> session.invalidate())
                    .then(problems.respond(exchange, 401)));
        }).onErrorResume(IdentityUnavailable.class, error -> problems.respond(exchange, 503));
    }
}
