package com.bandup.practice.attempt;

import com.bandup.practice.exception.PracticeProblem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/practice")
class PracticeAiController {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final String ai;
  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(2))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  PracticeAiController(
      JdbcClient db,
      ObjectMapper json,
      org.springframework.transaction.PlatformTransactionManager manager,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai) {
    this.db = db;
    this.json = json;
    this.tx = new TransactionTemplate(manager);
    this.ai = ai;
  }

  record Check(
      @NotNull UUID attemptId,
      @NotNull UUID assessmentId,
      @NotNull UUID findingId,
      @NotBlank @Size(max = 10000) String revision) {}

  @PostMapping("/sessions/{sessionId}/steps/{step}/check")
  ResponseEntity<Map<String, Object>> check(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID sessionId,
      @PathVariable String step,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Check input) {
    if (!step.equals(input.findingId().toString()))
      throw error(422, "VALIDATION_FAILED", "The correction step must identify its exact finding.");
    ownedSession(jwt, sessionId, input.attemptId(), true);
    return ResponseEntity.accepted()
        .body(
            command(
                jwt,
                key,
                "check:" + sessionId + ":" + step,
                input,
                () -> {
                  var accepted =
                      call(
                          jwt,
                          "POST",
                          "/api/v1/ai/revision-checks",
                          Map.of(
                              "attemptId",
                              input.attemptId(),
                              "assessmentId",
                              input.assessmentId(),
                              "findingId",
                              input.findingId(),
                              "revision",
                              input.revision()),
                          key);
                  UUID id = UUID.randomUUID();
                  db.sql(
                          "INSERT INTO session_step_attempt(id,session_id,owner_id,attempt_id,assessment_id,finding_id,step,revision_text,ai_job_id) VALUES(:id,:session,:owner,:attempt,:assessment,:finding,:step,:revision,:job)")
                      .param("id", id)
                      .param("session", sessionId)
                      .param("owner", jwt.getSubject())
                      .param("attempt", input.attemptId())
                      .param("assessment", input.assessmentId())
                      .param("finding", input.findingId())
                      .param("step", step)
                      .param("revision", input.revision())
                      .param("job", UUID.fromString(accepted.get("id").toString()))
                      .update();
                  return Map.of(
                      "id", id, "aiJobId", accepted.get("id"), "state", "QUEUED", "assisted", true);
                }));
  }

  @GetMapping("/sessions/{sessionId}/steps")
  List<Map<String, Object>> checks(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID sessionId) {
    if (db.sql("SELECT count(*) FROM practice_session WHERE id=:id AND owner_id=:owner")
            .param("id", sessionId)
            .param("owner", jwt.getSubject())
            .query(Long.class)
            .single()
        != 1) throw error(404, "RESOURCE_NOT_FOUND", "This owned practice session is unavailable.");
    return rows(
        "SELECT jsonb_build_object('id',id,'attemptId',attempt_id,'assessmentId',assessment_id,'findingId',finding_id,'revision',revision_text,'aiJobId',ai_job_id,'state',state,'result',result,'assisted',true)::text FROM session_step_attempt WHERE session_id=:id AND owner_id=:owner ORDER BY created_at DESC LIMIT 50",
        Map.of("id", sessionId, "owner", jwt.getSubject()));
  }

  @GetMapping("/step-checks/{id}")
  Map<String, Object> checked(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    var step =
        one(
            "SELECT to_jsonb(s)::text FROM session_step_attempt s WHERE id=:id AND owner_id=:owner",
            Map.of("id", id, "owner", jwt.getSubject()));
    var job = call(jwt, "GET", "/api/v1/ai/jobs/" + step.get("ai_job_id"), null, null);
    String state = job.get("state").toString();
    if (Set.of("COMPLETED", "FAILED", "REVIEW_NEEDED", "CANCELLED").contains(state))
      tx.executeWithoutResult(status -> {
        int updated =
            db.sql(
                    "UPDATE session_step_attempt SET state=:state,result=CAST(:result AS jsonb),version=version+1 WHERE id=:id AND state='QUEUED'")
                .param("state", state)
                .param("result", json.writeValueAsString(job))
                .param("id", id)
                .update();
        if (updated == 1
            && state.equals("COMPLETED")
            && json.valueToTree(job).path("result").path("passed").asBoolean()) {
          UUID event = UUID.randomUUID();
          var envelope =
              Map.of(
                  "eventId",
                  event,
                  "type",
                  "correction.completed",
                  "schemaVersion",
                  1,
                  "occurredAt",
                  java.time.Instant.now().toString(),
                  "ownerId",
                  jwt.getSubject(),
                  "aggregateId",
                  step.get("attempt_id"),
                  "aggregateRevision",
                  1,
                  "correlationId",
                  id,
                  "payload",
                  Map.of(
                      "checkId",
                      id,
                      "assessmentId",
                      step.get("assessment_id"),
                      "findingId",
                      step.get("finding_id")));
          db.sql(
                  "INSERT INTO outbox_event(id,aggregate_id,event_type,envelope) VALUES(:id,:attempt,:type,CAST(:body AS jsonb)) ON CONFLICT(aggregate_id,event_type) DO NOTHING")
              .param("id", event)
              .param("attempt", UUID.fromString(step.get("attempt_id").toString()))
              .param("type", "correction.completed:" + id)
              .param("body", json.writeValueAsString(envelope))
              .update();
        }
      });
    return Map.of(
        "id", id, "aiJobId", step.get("ai_job_id"), "state", state, "job", job, "assisted", true);
  }

  record Speaking(@NotNull UUID contextAttemptId) {}

  @PostMapping("/speaking/sessions")
  Map<String, Object> speaking(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Speaking input) {
    return command(
        jwt,
        key,
        "speaking-text",
        input,
        () -> {
          var accepted =
              call(
                  jwt,
                  "POST",
                  "/api/v1/ai/coach/threads",
                  Map.of("attemptId", input.contextAttemptId(), "kind", "SPEAKING_TEXT"),
                  key);
          UUID id = UUID.randomUUID();
          db.sql("INSERT INTO speaking_text_session VALUES(:id,:owner,:attempt,:thread,now())")
              .param("id", id)
              .param("owner", jwt.getSubject())
              .param("attempt", input.contextAttemptId())
              .param("thread", UUID.fromString(accepted.get("id").toString()))
              .update();
          return Map.of(
              "id",
              id,
              "threadId",
              accepted.get("id"),
              "mode",
              "TEXT_ONLY",
              "contextAttemptId",
              input.contextAttemptId());
        });
  }

  @GetMapping("/speaking/sessions")
  List<Map<String, Object>> speakingHistory(@AuthenticationPrincipal Jwt jwt) {
    return rows(
        "SELECT jsonb_build_object('id',id,'threadId',ai_thread_id,'contextAttemptId',context_attempt_id,'mode','TEXT_ONLY','createdAt',created_at)::text FROM speaking_text_session WHERE owner_id=:owner ORDER BY created_at DESC LIMIT 50",
        Map.of("owner", jwt.getSubject()));
  }

  @GetMapping("/speaking/sessions/{id}")
  Map<String, Object> speakingGet(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    var session =
        one(
            "SELECT to_jsonb(s)::text FROM speaking_text_session s WHERE id=:id AND owner_id=:owner",
            Map.of("id", id, "owner", jwt.getSubject()));
    return Map.of(
        "id",
        id,
        "mode",
        "TEXT_ONLY",
        "thread",
        call(jwt, "GET", "/api/v1/ai/coach/threads/" + session.get("ai_thread_id"), null, null));
  }

  record Turn(@NotBlank @Size(min = 2, max = 2500) String text) {}

  @PostMapping("/speaking/sessions/{id}/turns")
  ResponseEntity<Map<String, Object>> turn(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Turn input) {
    var session =
        one(
            "SELECT to_jsonb(s)::text FROM speaking_text_session s WHERE id=:id AND owner_id=:owner",
            Map.of("id", id, "owner", jwt.getSubject()));
    return ResponseEntity.accepted()
        .body(
            call(
                jwt,
                "POST",
                "/api/v1/ai/coach/threads/" + session.get("ai_thread_id") + "/messages",
                Map.of("text", input.text()),
                key));
  }

  private void ownedSession(Jwt jwt, UUID session, UUID attempt, boolean submitted) {
    long count =
        db.sql(
                "SELECT count(*) FROM attempt a JOIN practice_session s ON s.id=a.session_id WHERE s.id=:session AND a.id=:attempt AND a.owner_id=:owner AND s.mode='GUIDED' AND (:submitted=false OR a.state='SUBMITTED')")
            .param("session", session)
            .param("attempt", attempt)
            .param("owner", jwt.getSubject())
            .param("submitted", submitted)
            .query(Long.class)
            .single();
    if (count != 1)
      throw error(
          404,
          "RESOURCE_NOT_FOUND",
          "A matching owned guided attempt is required for this correction.");
  }

  private Map<String, Object> command(
      Jwt jwt,
      UUID key,
      String operation,
      Object body,
      java.util.function.Supplier<Map<String, Object>> work) {
    return tx.execute(status -> {
      db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
          .param("key", jwt.getSubject() + ":" + key)
          .query(Object.class)
          .single();
      String hash = PracticeController.hash(operation + ":" + json.writeValueAsString(body));
      var old =
          rows(
              "SELECT to_jsonb(c)::text FROM practice_ai_command c WHERE owner_id=:owner AND key=:key",
              Map.of("owner", jwt.getSubject(), "key", key));
      if (!old.isEmpty()) {
        if (!hash.equals(old.getFirst().get("fingerprint")))
          throw error(
              409,
              "PRACTICE_IDEMPOTENCY_CONFLICT",
              "This command key was used for different practice data. Check its saved result.");
        return parse(json.writeValueAsString(old.getFirst().get("result")));
      }
      var result = work.get();
      db.sql("INSERT INTO practice_ai_command VALUES(:owner,:key,:hash,CAST(:result AS jsonb))")
          .param("owner", jwt.getSubject())
          .param("key", key)
          .param("hash", hash)
          .param("result", json.writeValueAsString(result))
          .update();
      return result;
    });
  }

  private Map<String, Object> call(Jwt jwt, String method, String path, Object body, UUID key) {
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
      return parse(response.body());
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

  private List<Map<String, Object>> rows(String sql, Map<String, ?> args) {
    return db.sql(sql).params(args).query(String.class).list().stream().map(this::parse).toList();
  }

  private Map<String, Object> one(String sql, Map<String, ?> args) {
    var rows = rows(sql, args);
    if (rows.isEmpty())
      throw error(404, "RESOURCE_NOT_FOUND", "This owned practice resource is unavailable.");
    return rows.getFirst();
  }

  private Map<String, Object> parse(String text) {
    return json.readValue(
        text, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  private static PracticeProblem error(int status, String code, String detail) {
    return new PracticeProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
