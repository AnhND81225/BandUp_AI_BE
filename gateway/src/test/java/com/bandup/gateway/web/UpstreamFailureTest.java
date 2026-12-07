package com.bandup.gateway.web;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.netty.http.client.PrematureCloseException;
import tools.jackson.databind.ObjectMapper;

class UpstreamFailureTest {
  @Test
  void earlyUpstreamDisconnectIsRecoverableOnlyForReadsWithoutMutationReplay() {
    var json = new ObjectMapper();
    var handler = new ProblemHandler(json);
    for (String method : new String[] {"GET", "POST"}) {
      var exchange =
          MockServerWebExchange.from(
              MockServerHttpRequest.method(
                      org.springframework.http.HttpMethod.valueOf(method), "/api/v1/profile/me")
                  .build());
      handler.handle(exchange, PrematureCloseException.TEST_EXCEPTION).block();
      assertEquals(503, exchange.getResponse().getStatusCode().value());
      var problem = json.readTree(exchange.getResponse().getBodyAsString().block());
      assertEquals("SERVICE_TEMPORARILY_UNAVAILABLE", problem.path("code").asString());
      assertEquals(method.equals("GET"), problem.path("retryable").asBoolean());
      assertEquals(
          method.equals("GET") ? "RETRY_REQUEST" : "CHECK_CURRENT_STATE",
          problem.path("action").asString());
    }
  }
}
