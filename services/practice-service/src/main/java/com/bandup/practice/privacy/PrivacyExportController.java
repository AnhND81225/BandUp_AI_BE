package com.bandup.practice.privacy;

import com.bandup.practice.exception.PracticeProblem;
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
              "exams",
              "SELECT e.id::text key,(to_jsonb(e)-'start_key'||jsonb_build_object('sections',(SELECT jsonb_agg(jsonb_build_object('position',position,'answers',answers,'lockedAt',locked_at,'versionId',snapshot->>'versionId') ORDER BY position) FROM exam_section_attempt WHERE exam_id=e.id)))::text data FROM exam_simulation e WHERE owner_id=:owner"),
          Map.entry(
              "sessions",
              "SELECT id::text key,to_jsonb(t)::text data FROM practice_session t WHERE owner_id=:owner"),
          Map.entry(
              "attempts",
              "SELECT a.id::text key,(to_jsonb(a)||jsonb_build_object('response',r.text))::text data FROM attempt a JOIN response r ON r.attempt_id=a.id WHERE a.owner_id=:owner"),
          Map.entry(
              "corrections",
              "SELECT id::text key,to_jsonb(t)::text data FROM session_step_attempt t WHERE owner_id=:owner"),
          Map.entry(
              "voice-sessions",
              "SELECT id::text key,to_jsonb(t)::text data FROM voice_session t WHERE owner_id=:owner"),
          Map.entry(
              "voice-turns",
              "SELECT id::text key,to_jsonb(t)::text data FROM voice_turn t WHERE owner_id=:owner"),
          Map.entry(
              "voice-snapshots",
              "SELECT id::text key,to_jsonb(t)::text data FROM voice_snapshot t WHERE owner_id=:owner"),
          Map.entry(
              "voice-media",
              "SELECT id::text key,(to_jsonb(t)-'object_key')::text data FROM media_upload t WHERE owner_id=:owner AND state<>'DELETED'"),
          Map.entry(
              "text-speaking-sessions",
              "SELECT id::text key,to_jsonb(t)::text data FROM speaking_text_session t WHERE owner_id=:owner"));

  private final com.bandup.practice.media.MediaExport mediaExport;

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
      com.bandup.practice.media.MediaExport mediaExport,
      @Value("${PROFILE_URL:http://learning-profile-service:8085}") String profile) {
    this.mediaExport = mediaExport;
    this.db = db;
    this.json = json;
    this.profile = profile;
  }

  @PostMapping("/internal/practice/privacy/export")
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
      if (input.resource() == null) {
        var names = new TreeSet<>(QUERIES.keySet());
        names.add("voice-audio");
        return Map.of("resources", names);
      }
      if (input.resource().equals("voice-audio"))
        return mediaExport.page(binding.path("ownerId").asString(), input.cursor());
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
    return new PracticeProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
