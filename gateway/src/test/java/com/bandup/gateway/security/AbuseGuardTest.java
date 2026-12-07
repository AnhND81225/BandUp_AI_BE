package com.bandup.gateway.security;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.gateway.web.ProblemHandler;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Testcontainers
class AbuseGuardTest {
  @Container
  static GenericContainer<?> redis =
      new GenericContainer<>("redis:7.4.12-alpine").withExposedPorts(6379);

  @Test
  void atomicCapsSeparateOwnersAndMutationsAndFailClosedOnRedisFailure() {
    var connection = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(6379));
    connection.afterPropertiesSet();
    connection.start();
    try {
      var template = new ReactiveStringRedisTemplate(connection);
      var guard =
          new AbuseGuard(
              template, new ProblemHandler(new tools.jackson.databind.ObjectMapper()), 3, 1);
      var actions = new AtomicInteger();
      var results =
          Flux.range(0, 12)
              .flatMap(i -> {
                var exchange = exchange("alice", false);
                return guard
                    .filter(
                        exchange,
                        ignored -> {
                          actions.incrementAndGet();
                          return Mono.empty();
                        })
                    .then(Mono.just(exchange));
              })
              .collectList()
              .block();
      assertEquals(3, actions.get());
      assertEquals(
          9,
          results.stream()
              .filter(e -> e.getResponse().getStatusCode() == HttpStatus.TOO_MANY_REQUESTS)
              .count());
      var denied =
          results.stream()
              .filter(e -> e.getResponse().getStatusCode() == HttpStatus.TOO_MANY_REQUESTS)
              .findFirst()
              .orElseThrow();
      assertTrue(Integer.parseInt(denied.getResponse().getHeaders().getFirst("Retry-After")) > 0);
      assertTrue(
          ((org.springframework.mock.http.server.reactive.MockServerHttpResponse)
                  denied.getResponse())
              .getBodyAsString()
              .block()
              .contains("REQUEST_RATE_LIMITED"));
      for (var exchange : java.util.List.of(exchange("bob", false), exchange("alice", true)))
        guard
            .filter(
                exchange,
                ignored -> {
                  actions.incrementAndGet();
                  return Mono.empty();
                })
            .block();
      assertEquals(5, actions.get());
      var write = exchange("alice", true);
      guard
          .filter(
              write,
              ignored -> {
                actions.incrementAndGet();
                return Mono.empty();
              })
          .block();
      assertEquals(HttpStatus.TOO_MANY_REQUESTS, write.getResponse().getStatusCode());
      assertTrue(
          ((org.springframework.mock.http.server.reactive.MockServerHttpResponse)
                  write.getResponse())
              .getBodyAsString()
              .block()
              .contains("\"retryable\":false"));
      assertTrue(template.getExpire(AbuseGuard.key("alice", true)).block().toSeconds() > 0);
      template.expire(AbuseGuard.key("alice", true), java.time.Duration.ofMillis(1)).block();
      // Wait for actual Redis expiry without sleeping or changing the window policy.
      reactor.test.StepVerifier.create(
              Mono.defer(() -> template.hasKey(AbuseGuard.key("alice", true)))
                  .repeat()
                  .filter(exists -> !exists)
                  .next()
                  .timeout(java.time.Duration.ofSeconds(2)))
          .expectNext(false)
          .verifyComplete();
      guard
          .filter(
              exchange("alice", false),
              ignored -> {
                actions.incrementAndGet();
                return Mono.empty();
              })
          .block();
      assertEquals(6, actions.get());
      assertFalse(AbuseGuard.key("alice", true).contains("alice"));
    } finally {
      connection.destroy();
    }
    var failed = org.mockito.Mockito.mock(ReactiveStringRedisTemplate.class);
    org.mockito.Mockito.when(
            failed.execute(
                org.mockito.ArgumentMatchers.eq(AbuseGuard.SCRIPT),
                org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyList()))
        .thenReturn(Flux.error(new IllegalStateException("redis unavailable")));
    var guard =
        new AbuseGuard(failed, new ProblemHandler(new tools.jackson.databind.ObjectMapper()), 3, 1);
    var exchange = exchange("alice", true);
    guard
        .filter(
            exchange,
            ignored -> {
              fail("Mutation reached domain during limiter outage");
              return Mono.empty();
            })
        .block();
    assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exchange.getResponse().getStatusCode());
  }

  private static org.springframework.web.server.ServerWebExchange exchange(
      String subject, boolean write) {
    return MockServerWebExchange.from(
            write
                ? MockServerHttpRequest.patch("/api/v1/profile/preferences")
                : MockServerHttpRequest.get("/api/v1/admin/me/permissions"))
        .mutate()
        .principal(Mono.just((java.security.Principal) () -> subject))
        .build();
  }
}
