package com.bandup.content.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.bandup.content.exception.ContentProblem;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

class ServiceHttpTest {
  @Test
  void embeddingDeadlineIsSeparateFromLogin() throws Exception {
    var service =
        new ServiceHttp(new ObjectMapper(), "http://localhost/token", "client", "fixture");
    var client = mock(HttpClient.class);
    ReflectionTestUtils.setField(service, "client", client);
    when(client.send(any(), any())).thenThrow(new HttpTimeoutException("private"));
    for (String endpoint : new String[] {"/token", "/internal/ai/embeddings"}) {
      var request =
          HttpRequest.newBuilder(java.net.URI.create("http://localhost" + endpoint)).build();
      var problem =
          assertThrows(
              ContentProblem.class,
              () -> ReflectionTestUtils.invokeMethod(service, "send", request));
      assertEquals(
          endpoint.equals("/token")
              ? "SERVICE_TEMPORARILY_UNAVAILABLE"
              : "RAG_EMBEDDING_SERVICE_TIMEOUT",
          problem.code);
      assertFalse(problem.getMessage().contains("private"));
    }
  }
}
