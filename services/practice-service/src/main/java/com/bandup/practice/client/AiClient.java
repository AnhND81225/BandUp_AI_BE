package com.bandup.practice.client;

import com.bandup.practice.exception.PracticeProblem;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class AiClient {
  private final ObjectMapper json;
  private final String ai;
  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(2))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  public AiClient(
      ObjectMapper json, @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai) {
    this.json = json;
    this.ai = ai;
  }

  public Map<String, Object> call(Jwt jwt, String method, String path, Object body, UUID key) {
    try {
      var builder =
          HttpRequest.newBuilder(URI.create(ai + path))
              .timeout(Duration.ofSeconds(7))
              .header("Authorization", "Bearer " + jwt.getTokenValue())
              .header("Content-Type", "application/json");
      if (key != null) builder.header("Idempotency-Key", key.toString());
      builder.method(
          method,
          body == null
              ? HttpRequest.BodyPublishers.noBody()
              : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
      var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        String code = "SERVICE_TEMPORARILY_UNAVAILABLE";
        try {
          code = Objects.toString(parse(response.body()).get("code"), code);
        } catch (Exception ignored) {
        }
        throw error(
            response.statusCode(),
            code,
            "The saved AI operation could not be confirmed. Check its status before retrying.");
      }
      return response.body().isBlank() ? Map.of() : parse(response.body());
    } catch (java.io.IOException ex) {
      throw error(
          503,
          "SERVICE_TEMPORARILY_UNAVAILABLE",
          "AI connection unavailable. Your practice remains saved; check its state before retrying.");
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw error(
          503,
          "SERVICE_TEMPORARILY_UNAVAILABLE",
          "AI request interrupted. Check its saved state before retrying.");
    }
  }

  private Map<String, Object> parse(String text) {
    return json.readValue(
        text, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  private static PracticeProblem error(int status, String code, String detail) {
    return new PracticeProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
