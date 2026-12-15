package com.bandup.practice.client;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.practice.exception.PracticeProblem;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class ContentClientTest {
  @Test
  void exactVersionAndDelegatedTokenAreRequiredAndDependencyFailsClosed() throws Exception {
    UUID id = UUID.randomUUID(), version = UUID.randomUUID();
    var mode = new AtomicInteger(200);
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/api/v1/content/items/" + id,
        exchange -> {
          assertEquals(
              "Bearer test-delegated-token",
              exchange.getRequestHeaders().getFirst("Authorization"));
          assertEquals("versionId=" + version, exchange.getRequestURI().getQuery());
          String body =
              "{\"id\":\""
                  + id
                  + "\",\"versionId\":\""
                  + version
                  + "\",\"revision\":1,\"prompt\":\"Synthetic\",\"audioHash\":\"digest\",\"durationMs\":2000,\"answer_key\":\"PRIVATE_KEY\"}";
          exchange.sendResponseHeaders(mode.get(), body.length());
          exchange.getResponseBody().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
          exchange.close();
        });
    server.start();
    try {
      var client =
          new ContentClient(
              "http://127.0.0.1:" + server.getAddress().getPort(),
              new tools.jackson.databind.ObjectMapper(),
              "http://127.0.0.1:" + server.getAddress().getPort());
      var jwt =
          Jwt.withTokenValue("test-delegated-token")
              .header("alg", "RS256")
              .subject("learner")
              .build();
      assertEquals(id.toString(), client.current(jwt, id, version).get("id"));
      assertEquals("digest", client.current(jwt, id, version).get("audioHash"));
      assertEquals(2000, client.current(jwt, id, version).get("durationMs"));
      assertFalse(client.current(jwt, id, version).containsKey("answer_key"));
      mode.set(404);
      var absent = assertThrows(PracticeProblem.class, () -> client.current(jwt, id, version));
      assertEquals(404, absent.getStatusCode().value());
      mode.set(503);
      assertEquals(
          503,
          assertThrows(PracticeProblem.class, () -> client.current(jwt, id, version))
              .getStatusCode()
              .value());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void directAttemptAdmissionCannotBypassReviewedPrerequisites() throws Exception {
    var state = new java.util.concurrent.atomic.AtomicReference<String>("UNASSESSED");
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/api/v1/profile/skills",
        exchange -> {
          assertEquals(
              "Bearer delegated-learner", exchange.getRequestHeaders().getFirst("Authorization"));
          byte[] body =
              ("{\"items\":[{\"id\":\"grammar.agreement\",\"measurements\":[{\"state\":\""
                      + state.get()
                      + "\",\"comparisonKey\":\"Academic|A2|exact-choice-v1\",\"freshUntil\":\"2099-01-01T00:00:00Z\"}]}]}")
                  .getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    try {
      String base = "http://127.0.0.1:" + server.getAddress().getPort();
      var client = new ContentClient(base, new tools.jackson.databind.ObjectMapper(), base);
      var jwt =
          Jwt.withTokenValue("delegated-learner").header("alg", "RS256").subject("learner").build();
      var task =
          Map.<String, Object>of(
              "track", "Academic", "prerequisites", List.of("grammar.agreement"));
      assertEquals(
          409,
          assertThrows(PracticeProblem.class, () -> client.readiness(jwt, task))
              .getStatusCode()
              .value());
      state.set("MASTERED");
      assertDoesNotThrow(() -> client.readiness(jwt, task));
      assertEquals(
          409,
          assertThrows(
                  PracticeProblem.class,
                  () ->
                      client.readiness(
                          jwt,
                          Map.of(
                              "track",
                              "General Training",
                              "prerequisites",
                              List.of("grammar.agreement"))))
              .getStatusCode()
              .value());
    } finally {
      server.stop(0);
    }
  }
}
