package com.bandup.aitutor.privacy;

import com.bandup.aitutor.exception.DomainProblem;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
class PrivacyExportController {
  private static final Map<String, String> QUERIES =
      Map.ofEntries(
          Map.entry(
              "speech-transcripts",
              "SELECT id::text key,(to_jsonb(t)-'call_id'-'lease_id')::text data FROM speech_job t WHERE owner_id=:owner AND state<>'DELETED'"),
          Map.entry(
              "jobs",
              "SELECT id::text key,to_jsonb(t)::text data FROM ai_job t WHERE owner_id=:owner"),
          Map.entry(
              "threads",
              "SELECT id::text key,to_jsonb(t)::text data FROM coach_thread t WHERE owner_id=:owner"),
          Map.entry(
              "messages",
              "SELECT m.id::text key,to_jsonb(m)::text data FROM coach_message m JOIN coach_thread t ON t.id=m.thread_id WHERE t.owner_id=:owner"),
          Map.entry(
              "usage",
              "SELECT call_id::text key,to_jsonb(t)::text data FROM ai_call_usage t WHERE owner_id=:owner"),
          Map.entry(
              "reservations",
              "SELECT id::text key,to_jsonb(t)::text data FROM ai_quota_reservation t WHERE owner_id=:owner"),
          Map.entry(
              "query-embeddings",
              "SELECT e.id::text key,to_jsonb(e)::text data FROM embedding_call e JOIN ai_quota_reservation r ON r.id=e.call_id WHERE r.owner_id=:owner"));

  record PageRequest(UUID requestId, UUID leaseId, String resource, String cursor) {}

  private final JdbcClient db;
  private final ObjectMapper json;
  private final String profile;
  private final Semaphore slots = new Semaphore(1);
  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(2))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  PrivacyExportController(
      JdbcClient db,
      ObjectMapper json,
      @Value("${PROFILE_URL:http://learning-profile-service:8085}") String profile) {
    this.db = db;
    this.json = json;
    this.profile = profile;
  }

  @PostMapping("/internal/ai/privacy/export")
  Map<String, Object> page(@AuthenticationPrincipal Jwt jwt, @RequestBody PageRequest input) {
    if (input.requestId() == null
        || input.leaseId() == null
        || input.cursor() != null && input.cursor().length() > 600)
      throw problem(422, "VALIDATION_FAILED", "Check the export resource and cursor.");
    if (!slots.tryAcquire())
      throw problem(
          429, "PRIVACY_EXPORT_BUSY", "Another bounded export is being read. Retry later.");
    try {
      var response =
          http.send(
              HttpRequest.newBuilder(
                      URI.create(
                          profile
                              + "/internal/profile/privacy/requests/"
                              + input.requestId()
                              + "?leaseId="
                              + input.leaseId()))
                  .timeout(Duration.ofSeconds(4))
                  .header("Authorization", "Bearer " + jwt.getTokenValue())
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200 || response.body().length() > 4096)
        throw problem(
            response.statusCode() == 404 ? 404 : 503,
            "PRIVACY_REQUEST_UNAVAILABLE",
            "The confirmed export request could not be verified.");
      var binding = json.readTree(response.body());
      if (!"EXPORT".equals(binding.path("kind").asString())
          || !input.requestId().toString().equals(binding.path("id").asString())
          || !input.leaseId().toString().equals(binding.path("leaseId").asString())
          || binding.path("ownerId").asString().isBlank())
        throw problem(403, "ACCESS_DENIED", "This request does not authorize an export.");
      if (input.resource() == null) return Map.of("resources", new TreeSet<>(QUERIES.keySet()));
      String sql = QUERIES.get(input.resource());
      if (sql == null)
        throw problem(422, "VALIDATION_FAILED", "Choose an available export resource.");
      record Row(String key, String data) {}
      var rows =
          db.sql(
                  "SELECT key,data FROM ("
                      + sql
                      + ") export_rows WHERE key>:cursor ORDER BY key LIMIT 2")
              .param("owner", binding.path("ownerId").asString())
              .param("cursor", Objects.toString(input.cursor(), ""))
              .query((r, n) -> new Row(r.getString("key"), r.getString("data")))
              .list();
      var result = new LinkedHashMap<String, Object>();
      result.put(
          "items", rows.isEmpty() ? List.of() : List.of(json.readTree(rows.getFirst().data())));
      result.put("nextCursor", rows.size() > 1 ? rows.getFirst().key() : null);
      if (json.writeValueAsString(result).getBytes(StandardCharsets.UTF_8).length > 900000)
        throw problem(
            413,
            "PRIVACY_EXPORT_REQUIRES_OPERATOR",
            "This record needs a controlled large export; no truncated export was returned.");
      return result;
    } catch (java.io.IOException error) {
      throw problem(
          503,
          "SERVICE_TEMPORARILY_UNAVAILABLE",
          "The bounded export read failed. Retry the read after recovery.");
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      throw problem(
          503,
          "SERVICE_TEMPORARILY_UNAVAILABLE",
          "Export interrupted; no completion receipt was issued.");
    } finally {
      slots.release();
    }
  }

  private static ResponseStatusException problem(int status, String code, String detail) {
    return new DomainProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
