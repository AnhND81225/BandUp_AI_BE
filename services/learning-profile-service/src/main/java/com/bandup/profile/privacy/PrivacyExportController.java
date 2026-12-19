package com.bandup.profile.privacy;

import com.bandup.profile.exception.ProfileProblem;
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
              "study-time",
              "SELECT study_date::text key,to_jsonb(t)::text data FROM study_time_day t WHERE owner_id=:owner"),
          Map.entry(
              "vocabulary-reviews",
              "SELECT r.card_id::text||':'||r.revision::text key,to_jsonb(r)::text data FROM srs_review_log r JOIN vocabulary_card c ON c.id=r.card_id WHERE c.owner_id=:owner"),
          Map.entry(
              "vocabulary",
              "SELECT id::text key,to_jsonb(t)::text data FROM vocabulary_card t WHERE owner_id=:owner"),
          Map.entry(
              "preferences",
              "SELECT owner_id key,to_jsonb(t)::text data FROM learner_preference t WHERE owner_id=:owner"),
          Map.entry(
              "skills",
              "SELECT skill_id||':'||comparison_key key,to_jsonb(t)::text data FROM skill_state t WHERE owner_id=:owner"),
          Map.entry(
              "achievements",
              "SELECT skill_id||':'||comparison_key key,to_jsonb(t)::text data FROM skill_achievement t WHERE owner_id=:owner"),
          Map.entry(
              "mistakes",
              "SELECT id::text key,to_jsonb(t)::text data FROM mistake t WHERE owner_id=:owner"),
          Map.entry(
              "plans",
              "SELECT id::text key,to_jsonb(t)::text data FROM learning_plan t WHERE owner_id=:owner"),
          Map.entry(
              "plan-tasks",
              "SELECT t.id::text key,to_jsonb(t)::text data FROM plan_task t JOIN learning_plan p ON p.id=t.plan_id WHERE p.owner_id=:owner"),
          Map.entry(
              "assessment-evidence",
              "SELECT evaluation_id::text key,to_jsonb(t)::text data FROM assessment_evidence t WHERE owner_id=:owner"),
          Map.entry(
              "corrections",
              "SELECT check_id::text key,to_jsonb(t)::text data FROM correction_evidence t WHERE owner_id=:owner"),
          Map.entry(
              "transfers",
              "SELECT id::text key,to_jsonb(t)::text data FROM transfer_request t WHERE owner_id=:owner"),
          Map.entry(
              "privacy-requests",
              "SELECT id::text key,jsonb_build_object('id',id,'kind',kind,'state',state,'createdAt',created_at,'updatedAt',updated_at)::text data FROM privacy_request WHERE owner_id=:owner"));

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

  @PostMapping("/internal/profile/privacy/export")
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
    return new ProfileProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
