package com.bandup.gateway.security;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.gateway.web.ProblemHandler;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Mono;

class ActiveSessionFilterTest {
  @Test
  void oneAuthorizationPerExchangeEvenAcrossRelayAndIntrospection() {
    var calls = new AtomicInteger();
    var manager =
        OidcConfig.oncePerExchange(r ->
            Mono.defer(() -> {
              calls.incrementAndGet();
              return Mono.empty();
            }));
    var principal =
        new org.springframework.security.authentication.TestingAuthenticationToken("learner", null);
    for (int n = 1; n <= 2; n++) {
      var exchange =
          MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/profile/mistakes"));
      var request =
          org.springframework.security.oauth2.client.OAuth2AuthorizeRequest
              .withClientRegistrationId("bandup")
              .principal(principal)
              .attribute(org.springframework.web.server.ServerWebExchange.class.getName(), exchange)
              .build();
      Mono.when(manager.authorize(request), manager.authorize(request)).block();
      assertEquals(n, calls.get());
    }
  }

  @Test
  void temporaryRenewalFailurePreservesSessionButRevocationEndsIt() {
    var user =
        new org.springframework.security.oauth2.core.user.DefaultOAuth2User(
            java.util.List.of(
                new org.springframework.security.core.authority.SimpleGrantedAuthority(
                    "ROLE_LEARNER")),
            java.util.Map.of("sub", "fixture"),
            "sub");
    var auth =
        new org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken(
            user, user.getAuthorities(), "bandup");
    for (String code : java.util.List.of("temporarily_unavailable", "invalid_grant")) {
      var filter =
          new ActiveSessionFilter(
              request ->
                  Mono.error(
                      new org.springframework.security.oauth2.core.OAuth2AuthorizationException(
                          new org.springframework.security.oauth2.core.OAuth2Error(code))),
              new ProblemHandler(new tools.jackson.databind.ObjectMapper()),
              "http://127.0.0.1",
              "test-only");
      var exchange =
          MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/profile/mistakes"))
              .mutate()
              .principal(Mono.just(auth))
              .build();
      var session = exchange.getSession().block();
      session.start();
      filter.filter(exchange, ignored -> Mono.error(new AssertionError("Do not forward"))).block();
      boolean revoked = code.equals("invalid_grant");
      assertEquals(
          revoked ? HttpStatus.UNAUTHORIZED : HttpStatus.SERVICE_UNAVAILABLE,
          exchange.getResponse().getStatusCode());
      assertEquals(revoked, session.isExpired());
    }
  }

  @Test
  void inactiveAndUnavailableIdentityFailClosedBeforeAnyDomainAction() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var mode = new AtomicInteger(1);
    server.createContext(
        "/protocol/openid-connect/token/introspect",
        exchange -> {
          assertEquals("POST", exchange.getRequestMethod());
          byte[] body =
              ("{\"active\":" + (mode.get() == 1) + "}")
                  .getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(mode.get() == 2 ? 503 : 200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    try {
      var filter =
          new ActiveSessionFilter(
              null,
              new ProblemHandler(new tools.jackson.databind.ObjectMapper()),
              "http://127.0.0.1:" + server.getAddress().getPort(),
              "test-only-secret");
      var actions = new AtomicInteger();
      var jwt =
          Jwt.withTokenValue("test-token")
              .header("alg", "RS256")
              .subject("learner")
              .issuedAt(Instant.now())
              .expiresAt(Instant.now().plusSeconds(300))
              .build();
      for (int state : new int[] {1, 0, 2}) {
        mode.set(state);
        var exchange =
            MockServerWebExchange.from(MockServerHttpRequest.patch("/api/v1/profile/preferences"))
                .mutate()
                .principal(Mono.just(new JwtAuthenticationToken(jwt)))
                .build();
        filter
            .filter(
                exchange,
                ignored -> {
                  actions.incrementAndGet();
                  return Mono.empty();
                })
            .block();
        assertEquals(
            state == 1
                ? null
                : state == 0 ? HttpStatus.UNAUTHORIZED : HttpStatus.SERVICE_UNAVAILABLE,
            exchange.getResponse().getStatusCode());
        assertEquals(1, actions.get());
      }
    } finally {
      server.stop(0);
    }
  }
}
