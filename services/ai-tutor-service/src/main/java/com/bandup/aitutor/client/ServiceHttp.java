package com.bandup.aitutor.client;

import com.bandup.aitutor.exception.DomainProblem;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ServiceHttp {
  private final HttpClient client =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(2))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
  private final ObjectMapper json;
  private final String tokenUrl, clientId, secret;
  private String token;
  private Instant expires = Instant.EPOCH;

  ServiceHttp(
      ObjectMapper json,
      @Value("${OIDC_TOKEN_URL:http://localhost:8081/realms/bandup/protocol/openid-connect/token}")
          String tokenUrl,
      @Value("${SERVICE_CLIENT_ID:ai-tutor-worker}") String clientId,
      @Value("${SERVICE_CLIENT_SECRET:}") String secret) {
    this.json = json;
    this.tokenUrl = tokenUrl;
    this.clientId = clientId;
    this.secret = secret;
  }

  private synchronized String token() {
    if (token != null && expires.isAfter(Instant.now().plusSeconds(15))) return token;
    if (secret.isBlank()) throw failure();
    String form =
        "grant_type=client_credentials&client_id="
            + encode(clientId)
            + "&client_secret="
            + encode(secret);
    var response =
        send(
            HttpRequest.newBuilder(URI.create(tokenUrl))
                .timeout(Duration.ofSeconds(4))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build());
    var body = parse(response.body());
    token = Objects.toString(body.get("access_token"), "");
    if (token.isBlank()) throw failure();
    expires = Instant.now().plusSeconds(((Number) body.getOrDefault("expires_in", 60)).longValue());
    return token;
  }

  public Map<String, Object> get(String uri) {
    return call("GET", uri, null);
  }

  public Map<String, Object> call(String method, String uri, Object body) {
    var builder =
        HttpRequest.newBuilder(URI.create(uri))
            .timeout(Duration.ofSeconds(uri.endsWith("/internal/ai/embeddings") ? 35 : 5))
            .header("Authorization", "Bearer " + token())
            .header("Content-Type", "application/json");
    builder.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
    var response = send(builder.build());
    if (response.body().length() > 1000000) throw failure();
    return parse(response.body());
  }

  private HttpResponse<String> send(HttpRequest request) {
    try {
      var response = client.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        String code = "SERVICE_TEMPORARILY_UNAVAILABLE";
        try {
          code = Objects.toString(parse(response.body()).get("code"), code);
        } catch (Exception ignored) {
        }
        throw new DomainProblem(
            HttpStatus.valueOf(response.statusCode()),
            code,
            "The authorized dependency operation could not be completed. Check its saved state before retrying.",
            null);
      }
      return response;
    } catch (java.io.IOException ex) {
      throw failure();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw failure();
    }
  }

  private Map<String, Object> parse(String text) {
    return json.readValue(
        text, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  public byte[] audio(String uri) {
    try {
      var request =
          HttpRequest.newBuilder(URI.create(uri))
              .timeout(Duration.ofSeconds(15))
              .header("Authorization", "Bearer " + token())
              .GET()
              .build();
      var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
      try (var input = response.body()) {
        if (response.statusCode() != 200)
          throw new DomainProblem(
              HttpStatus.valueOf(response.statusCode()),
              "MEDIA_UNAVAILABLE",
              "The authorized recording could not be read.",
              null);
        byte[] bytes = input.readNBytes(15 * 1024 * 1024 + 1);
        if (bytes.length > 15 * 1024 * 1024) throw failure();
        return bytes;
      }
    } catch (java.io.IOException ex) {
      throw failure();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw failure();
    }
  }

  public static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private DomainProblem failure() {
    return new DomainProblem(
        HttpStatus.SERVICE_UNAVAILABLE,
        "SERVICE_TEMPORARILY_UNAVAILABLE",
        "A service connection is unavailable. The saved job is retained; retry after configuration or service recovery.",
        null);
  }
}
