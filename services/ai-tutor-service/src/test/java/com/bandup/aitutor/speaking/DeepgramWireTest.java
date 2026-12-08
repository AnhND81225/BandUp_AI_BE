package com.bandup.aitutor.speaking;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.ObjectMapper;

class DeepgramWireTest {
  final ObjectMapper json = new ObjectMapper();

  String response(String transcript, String words) {
    return "{\"metadata\":{\"duration\":2,\"request_id\":\"00000000-0000-0000-0000-000000000001\"},\"results\":{\"channels\":[{\"alternatives\":[{\"transcript\":\""
        + transcript
        + "\",\"confidence\":0.7,\"words\":"
        + words
        + "}]}]}}";
  }

  @Test
  void postsActualBytesAndPreservesTranscriptConfidenceAndTimingWithoutRetry() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var calls = new AtomicInteger();
    byte[] audio = {1, 2, 3};
    server.createContext(
        "/listen",
        exchange -> {
          calls.incrementAndGet();
          assertEquals("POST", exchange.getRequestMethod());
          assertEquals(
              "Token wire-test-only", exchange.getRequestHeaders().getFirst("Authorization"));
          assertEquals("audio/wav", exchange.getRequestHeaders().getFirst("Content-Type"));
          assertArrayEquals(audio, exchange.getRequestBody().readAllBytes());
          byte[] body =
              response(
                      "Many students goes.",
                      "[{\"word\":\"Many\",\"start\":0.1,\"end\":0.4,\"confidence\":0.4}]")
                  .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    try {
      var adapter =
          new DeepgramSpeech(
              HttpClient.newHttpClient(),
              json,
              URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/listen"),
              "wire-test-only",
              "nova-3");
      var result = adapter.transcribe(audio, 2);
      assertEquals("Many students goes.", result.transcript());
      assertEquals(0.4, result.words().getFirst().confidence());
      assertEquals(0.1, result.words().getFirst().start());
      assertFalse(result.simulated());
      assertNull(
          result.resolvedModel(),
          "Missing provider model metadata must remain unknown, not the requested alias");
      assertEquals(1, calls.get());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void silenceRemainsEmptyAndMalformedSuccessfulResponsesHaveUnknownBilling() {
    var adapter =
        new DeepgramSpeech(
            HttpClient.newHttpClient(),
            json,
            URI.create("http://localhost"),
            "wire-test-only",
            "nova-3");
    assertEquals("", adapter.parse(response("", "[]"), 2).transcript());
    for (String invalid :
        new String[] {
          "{}",
          response("hello", "[]"),
          response("hello", "[{\"word\":\"hello\",\"start\":3,\"end\":4,\"confidence\":0.7}]")
        }) {
      var failure = assertThrows(SpeechToText.Failure.class, () -> adapter.parse(invalid, 2));
      assertTrue(failure.unknownOutcome);
      assertEquals("SPEECH_OUTPUT_INVALID", failure.code);
    }
  }

  @Test
  void rateLimitIsKnownRejectedAndTimeoutNeverAutomaticallyRepeats() throws Exception {
    HttpClient http = mock(HttpClient.class);
    HttpResponse<java.io.InputStream> response = mock();
    when(response.statusCode()).thenReturn(429);
    when(response.body()).thenReturn(new java.io.ByteArrayInputStream(new byte[0]));
    when(http.send(
            any(HttpRequest.class),
            org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<java.io.InputStream>>any()))
        .thenReturn(response);
    var adapter =
        new DeepgramSpeech(http, json, URI.create("http://localhost"), "wire-test-only", "nova-3");
    var failure =
        assertThrows(SpeechToText.Failure.class, () -> adapter.transcribe(new byte[] {1}, 2));
    assertTrue(failure.rejected);
    assertFalse(failure.unknownOutcome);
    verify(http, times(1)).send(any(), any());
    when(response.statusCode()).thenReturn(302);
    when(response.body()).thenReturn(new java.io.ByteArrayInputStream(new byte[0]));
    assertTrue(
        assertThrows(SpeechToText.Failure.class, () -> adapter.transcribe(new byte[] {1}, 2))
            .unknownOutcome);
    reset(http);
    when(http.send(
            any(HttpRequest.class),
            org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<java.io.InputStream>>any()))
        .thenThrow(new HttpTimeoutException("synthetic"));
    assertTrue(
        assertThrows(SpeechToText.Failure.class, () -> adapter.transcribe(new byte[] {1}, 2))
            .unknownOutcome);
    verify(http, times(1)).send(any(), any());
  }

  @Test
  void personalLocalAutoSelectionCannotBypassProductionReleaseOrPaidConsent() {
    MockEnvironment env =
        new MockEnvironment()
            .withProperty("SPEECH_PROVIDER", "auto")
            .withProperty("PUBLIC_ORIGIN", "http://localhost:3000")
            .withProperty("BANDUP_LOCAL_DEVELOPMENT", "true");
    env.setActiveProfiles("local");
    assertFalse(new DeepgramSpeech(env, json).configured());
    env.setProperty("DEEPGRAM_API_KEY", "test-only-never-real");
    assertThrows(IllegalStateException.class, () -> new DeepgramSpeech(env, json));
    env.setProperty("AI_PAID_CALLS_ENABLED", "true");
    assertTrue(new DeepgramSpeech(env, json).configured());
    env.setActiveProfiles("local", "staging");
    assertThrows(IllegalStateException.class, () -> new DeepgramSpeech(env, json));
    env.setActiveProfiles("local");
    env.setProperty("PUBLIC_ORIGIN", "https://public.example");
    assertThrows(IllegalStateException.class, () -> new DeepgramSpeech(env, json));
    env.setProperty("SPEECH_PROVIDER", "deepgram");
    assertThrows(IllegalStateException.class, () -> new DeepgramSpeech(env, json));
    env.setProperty("SPEECH_RELEASE_REVIEW_REF", "test-release-review");
    assertTrue(new DeepgramSpeech(env, json).configured());
  }
}
