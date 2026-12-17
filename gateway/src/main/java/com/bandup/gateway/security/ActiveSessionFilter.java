package com.bandup.gateway.security;

import com.bandup.gateway.web.ProblemHandler;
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
import reactor.netty.resources.ConnectionProvider;

/** Live identity check at the BFF boundary: disabled/deleted/revoked accounts cannot reuse a cached JWT. */
@Component
public class ActiveSessionFilter implements GlobalFilter, Ordered {
  // Isolate live introspection from authorization-code exchanges and token refresh.
  private final ConnectionProvider introspectionPool =
      ConnectionProvider.builder("identity-introspection")
          .maxConnections(48)
          .pendingAcquireMaxCount(256)
          // Leave the outer three-second introspection deadline in force across queue and I/O.
          .pendingAcquireTimeout(Duration.ofSeconds(2))
          .maxIdleTime(Duration.ofSeconds(10))
          .build();
  private final WebClient identity;
  private final ReactiveOAuth2AuthorizedClientManager clients;
  private final ProblemHandler problems;

  ActiveSessionFilter(
      ReactiveOAuth2AuthorizedClientManager clients,
      ProblemHandler problems,
      @Value("${OIDC_INTERNAL_BASE}") String base,
      @Value("${BFF_CLIENT_SECRET}") String secret) {
    this.clients = clients;
    this.problems = problems;
    identity =
        WebClient.builder()
            .baseUrl(base)
            .clientConnector(
                new ReactorClientHttpConnector(
                    HttpClient.create(introspectionPool).responseTimeout(Duration.ofSeconds(2))))
            .defaultHeaders(headers -> headers.setBasicAuth("bandup-bff", secret))
            .build();
  }

  @jakarta.annotation.PreDestroy
  void closePool() {
    introspectionPool.dispose();
  }

  static class IdentityUnavailable extends RuntimeException {
    IdentityUnavailable(Throwable cause) {
      super(cause);
      // Never log token values, request URIs or provider error bodies.
      org.slf4j.LoggerFactory.getLogger(ActiveSessionFilter.class)
          .warn("Identity request unavailable: type={}", cause.getClass().getSimpleName());
    }
  }

  @Override
  public int getOrder() {
    return -100;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    String path = exchange.getRequest().getPath().value();
    if (!path.startsWith("/api/v1/ai/")
        && !path.startsWith("/api/v1/assessments")
        && !path.startsWith("/api/v1/admin/ai/")
        && !path.startsWith("/api/v1/admin/assessment/")
        && !path.equals("/api/v1/admin/audit-events")
        && !path.startsWith("/api/v1/admin/incidents")
        && !path.startsWith("/api/v1/admin/privacy/")
        && !path.startsWith("/api/v1/profile/")
        && !path.startsWith("/api/v1/practice/")
        && !path.startsWith("/api/v1/content/")
        && !path.startsWith("/api/v1/admin/content/")) return chain.filter(exchange);
    return claims(exchange)
        .flatMap(ignored -> chain.filter(exchange))
        .onErrorResume(
            org.springframework.web.server.ResponseStatusException.class,
            error -> problems.respond(exchange, error.getStatusCode().value()));
  }

  public Mono<Map<String, Object>> claims(ServerWebExchange exchange) {
    return exchange
        .getPrincipal()
        .cast(Authentication.class)
        .flatMap(auth -> {
          Mono<String> token;
          if (auth instanceof JwtAuthenticationToken jwt)
            token = Mono.just(jwt.getToken().getTokenValue());
          else if (auth instanceof OAuth2AuthenticationToken oauth)
            token =
                clients
                    .authorize(
                        OAuth2AuthorizeRequest.withClientRegistrationId(
                                oauth.getAuthorizedClientRegistrationId())
                            .principal(auth)
                            .attribute(ServerWebExchange.class.getName(), exchange)
                            .build())
                    .map(client -> client.getAccessToken().getTokenValue())
                    .timeout(Duration.ofSeconds(3))
                    .onErrorMap(
                        java.util.concurrent.TimeoutException.class, IdentityUnavailable::new);
          else token = Mono.empty();
          return token
              .flatMap(value ->
                  identity
                      .post()
                      .uri("/protocol/openid-connect/token/introspect")
                      .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                      .body(BodyInserters.fromFormData("token", value))
                      .retrieve()
                      .bodyToMono(
                          new org.springframework.core.ParameterizedTypeReference<
                              Map<String, Object>>() {})
                      .timeout(Duration.ofSeconds(3))
                      .switchIfEmpty(
                          Mono.error(new IllegalStateException("Empty introspection response")))
                      .onErrorMap(IdentityUnavailable::new))
              .filter(body -> {
                if (!(body.get("active") instanceof Boolean active))
                  throw new IdentityUnavailable(new IllegalStateException("Missing active flag"));
                if (!active)
                  org.slf4j.LoggerFactory.getLogger(ActiveSessionFilter.class)
                      .warn("BFF identity session is inactive");
                return active;
              });
        })
        .onErrorResume(
            org.springframework.security.oauth2.core.OAuth2AuthorizationException.class,
            error -> {
              org.slf4j.LoggerFactory.getLogger(ActiveSessionFilter.class)
                  .warn("BFF renewal rejected: code={}", error.getError().getErrorCode());
              // An unavailable token endpoint cannot establish that the user was revoked.
              return switch (error.getError().getErrorCode()) {
                case "invalid_grant", "invalid_token", "access_denied" -> Mono.empty();
                default -> Mono.error(new IdentityUnavailable(error));
              };
            })
        .switchIfEmpty(
            exchange
                .getSession()
                .flatMap(session -> session.invalidate())
                .then(
                    Mono.error(
                        new org.springframework.web.server.ResponseStatusException(
                            org.springframework.http.HttpStatus.UNAUTHORIZED))))
        .onErrorMap(
            IdentityUnavailable.class,
            error ->
                new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
  }

  /** Server-side delegated token; never returned to the browser. */
  public Mono<String> delegatedToken(ServerWebExchange exchange) {
    return exchange
        .getPrincipal()
        .cast(Authentication.class)
        .flatMap(auth -> {
          if (!(auth instanceof OAuth2AuthenticationToken oauth))
            return Mono.error(
                new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN));
          return clients
              .authorize(
                  OAuth2AuthorizeRequest.withClientRegistrationId(
                          oauth.getAuthorizedClientRegistrationId())
                      .principal(auth)
                      .attribute(ServerWebExchange.class.getName(), exchange)
                      .build())
              .map(client -> client.getAccessToken().getTokenValue())
              .timeout(Duration.ofSeconds(3));
        })
        .switchIfEmpty(
            Mono.error(
                new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.UNAUTHORIZED)));
  }
}
