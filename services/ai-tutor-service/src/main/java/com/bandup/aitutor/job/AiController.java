package com.bandup.aitutor.job;

import com.bandup.aitutor.exception.DomainProblem;
import com.bandup.aitutor.persistence.AiStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class AiController {
  private final AiStore s;
  private final AiEngine engine;
  private final String embeddingModel;

  AiController(
      AiStore s,
      AiEngine engine,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String embeddingModel) {
    this.s = s;
    this.engine = engine;
    this.embeddingModel = embeddingModel;
  }

  record Evaluation(
      @NotNull UUID id,
      @NotBlank @Size(max = 255) String ownerId,
      @NotNull UUID attemptId,
      @NotNull @Positive Long submittedRevision,
      @NotNull @Pattern(regexp = "writing-task[12]-v1") String rubricVersion) {}

  @PostMapping("/internal/ai/evaluations")
  ResponseEntity<Map<String, Object>> evaluation(@Valid @RequestBody Evaluation input) {
    engine.snapshot(input.ownerId(), input.attemptId(), "ASSESSMENT", input.submittedRevision());
    return ResponseEntity.accepted()
        .body(
            s.command(
                "service:assessment",
                input.id(),
                "evaluate",
                input,
                () ->
                    enqueue(
                        input.id(),
                        input.ownerId(),
                        input.attemptId(),
                        null,
                        "ASSESSMENT",
                        input)));
  }

  record Embedding(
      @NotNull UUID id,
      @NotBlank @Size(min = 64, max = 64) String fingerprint,
      @NotBlank @Size(max = 8000) String text,
      @NotBlank @Size(max = 120) String model,
      @Pattern(regexp = "curated-v1|semantic-v1|query-preview-v1|query-eval-v1")
          String chunkerVersion) {
    Embedding(UUID id, String fingerprint, String text, String model) {
      this(id, fingerprint, text, model, null);
    }
  }

  @PostMapping("/internal/ai/embeddings")
  Map<String, Object> embed(@Valid @RequestBody Embedding input) {
    String chunker = input.chunkerVersion() == null ? "curated-v1" : input.chunkerVersion();
    String feature =
        switch (chunker) {
          case "query-preview-v1" -> "RAG_PREVIEW_EMBEDDING";
          case "query-eval-v1" -> "RAG_EVAL_EMBEDDING";
          default -> "INGEST_EMBEDDING";
        };
    String fingerprint =
        AiStore.hash(AiStore.hash(input.text()) + ":" + chunker + ":" + embeddingModel + ":1536");
    if (!embeddingModel.equals(input.model()) || !fingerprint.equals(input.fingerprint()))
      throw AiStore.error(
          422, "RAG_MODEL_MISMATCH", "Use the approved chunk fingerprint/model configuration.");
    Map<String, Object> old =
        s.tx.execute(status -> {
          s.db
              .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
              .param("key", "embedding:" + fingerprint)
              .query(Object.class)
              .single();
          var rows =
              s.rows(
                  "SELECT to_jsonb(e)::text FROM embedding_call e WHERE fingerprint=:fingerprint OR id=:id",
                  Map.of("fingerprint", fingerprint, "id", input.id()));
          if (!rows.isEmpty()) return rows.getFirst();
          s.db
              .sql(
                  "INSERT INTO embedding_call(id,fingerprint,state) VALUES(:id,:fingerprint,'RUNNING')")
              .param("id", input.id())
              .param("fingerprint", fingerprint)
              .update();
          return null;
        });
    UUID effective = input.id();
    if (old != null) {
      if (!fingerprint.equals(old.get("fingerprint")))
        throw AiStore.error(
            409, "IDEMPOTENCY_CONFLICT", "This embedding command key refers to different content.");
      if (old.get("state").equals("COMPLETED")) return s.parse(s.json(old.get("result")));
      UUID previous = UUID.fromString(old.get("id").toString());
      boolean retry =
          Boolean.TRUE.equals(
              s.tx.execute(status -> {
                var row =
                    s.one(
                        "SELECT to_jsonb(e)::text FROM embedding_call e WHERE id=:id FOR UPDATE",
                        Map.of("id", previous));
                long calls =
                    s.db
                        .sql("SELECT count(*) FROM ai_call_usage WHERE logical_job_id=:id")
                        .param("id", previous)
                        .query(Long.class)
                        .single();
                if (!row.get("state").equals("FAILED") || calls != 0) return false;
                s.db
                    .sql("UPDATE embedding_call SET state='RUNNING' WHERE id=:id")
                    .param("id", previous)
                    .update();
                return true;
              }));
      if (!retry)
        throw AiStore.error(
            409,
            "AI_CALL_OUTCOME_UNKNOWN",
            "An earlier embedding attempt is retained. Operator reconciliation is required before any new paid call.");
      effective = previous;
    }
    UUID callJob = effective;
    try {
      var vector = engine.embedMetered(callJob, "system:content", feature, input.text());
      var result =
          Map.<String, Object>of(
              "vector",
              vector.values(),
              "model",
              embeddingModel,
              "dimension",
              1536,
              "callId",
              s.db
                  .sql(
                      "SELECT call_id FROM ai_call_usage WHERE logical_job_id=:id ORDER BY started_at DESC LIMIT 1")
                  .param("id", callJob)
                  .query(UUID.class)
                  .single());
      result = new LinkedHashMap<>(result);
      result.put("providerMode", vector.usage().simulated() ? "SIMULATED" : "OPENAI");
      var accounting =
          s.one(
              "SELECT jsonb_build_object('estimatedCostUsd',estimated_cost,'usageQuality',usage_quality)::text FROM ai_call_usage WHERE logical_job_id=:id ORDER BY started_at DESC LIMIT 1",
              Map.of("id", callJob));
      result.put("accounting", accounting);
      s.db
          .sql(
              "UPDATE embedding_call SET state='COMPLETED',result=CAST(:result AS jsonb),call_id=:call WHERE id=:id")
          .param("result", s.json(result))
          .param("call", result.get("callId"))
          .param("id", callJob)
          .update();
      return result;
    } catch (Exception ex) {
      s.db
          .sql("UPDATE embedding_call SET state='FAILED' WHERE id=:id")
          .param("id", callJob)
          .update();
      throw ex;
    }
  }

  @GetMapping("/internal/ai/jobs/{id}")
  Map<String, Object> internalJob(@PathVariable UUID id) {
    var job =
        s.one(
            "SELECT jsonb_build_object('id',id,'ownerId',owner_id,'attemptId',attempt_id,'state',state,'result',result,'errorCode',error_code,'version',revision)::text FROM ai_job WHERE id=:id AND feature='ASSESSMENT'",
            Map.of("id", id));
    verifyResult(job);
    return job;
  }

  record Cancel(@NotBlank @Size(max = 2000) String reason) {}

  @PostMapping("/internal/ai/jobs/{id}/cancel")
  Map<String, Object> internalCancel(@PathVariable UUID id, @Valid @RequestBody Cancel input) {
    return s.tx.execute(status -> {
      var j =
          s.one(
              "SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id AND feature='ASSESSMENT' FOR UPDATE",
              Map.of("id", id));
      String state = j.get("state").toString();
      if (state.equals("QUEUED")) state = "CANCELLED";
      else if (state.equals("RUNNING")) state = "CANCEL_REQUESTED";
      s.db
          .sql("UPDATE ai_job SET state=:state,revision=revision+1 WHERE id=:id")
          .param("state", state)
          .param("id", id)
          .update();
      s.audit("service:assessment", "CANCEL", id, input.reason(), Map.of("state", state));
      return Map.of("id", id, "state", state);
    });
  }

  record ThreadInput(
      @NotNull UUID attemptId, @NotNull @Pattern(regexp = "COACH|SPEAKING_TEXT") String kind) {}

  @PostMapping("/api/v1/ai/coach/threads")
  Map<String, Object> createThread(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ThreadInput input) {
    engine.snapshot(jwt.getSubject(), input.attemptId(), input.kind(), null);
    return s.command(
        jwt.getSubject(),
        key,
        "thread",
        input,
        () -> {
          UUID id = UUID.randomUUID();
          s.db
              .sql(
                  "INSERT INTO coach_thread(id,owner_id,attempt_id,kind) VALUES(:id,:owner,:attempt,:kind)")
              .param("id", id)
              .param("owner", jwt.getSubject())
              .param("attempt", input.attemptId())
              .param("kind", input.kind())
              .update();
          return Map.of("id", id, "attemptId", input.attemptId(), "kind", input.kind());
        });
  }

  @GetMapping("/api/v1/ai/coach/threads")
  List<Map<String, Object>> threads(
      @AuthenticationPrincipal Jwt jwt, @RequestParam UUID attemptId) {
    return s.rows(
        "SELECT jsonb_build_object('id',id,'attemptId',attempt_id,'kind',kind,'createdAt',created_at)::text FROM coach_thread WHERE owner_id=:owner AND attempt_id=:attempt ORDER BY created_at DESC LIMIT 50",
        Map.of("owner", jwt.getSubject(), "attempt", attemptId));
  }

  @GetMapping("/api/v1/ai/coach/threads/{id}")
  Map<String, Object> thread(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    var value = ownedThread(jwt, id);
    var messages =
        s.rows(
            "SELECT jsonb_build_object('id',m.id,'role',m.role,'text',m.text,'jobId',m.job_id,'createdAt',m.created_at,'evidence',CASE WHEN m.role='ASSISTANT' THEN j.result ELSE NULL END)::text FROM (SELECT * FROM coach_message WHERE thread_id=:id ORDER BY created_at DESC,id DESC LIMIT 40) m LEFT JOIN ai_job j ON j.id=m.job_id ORDER BY m.created_at,m.id",
            Map.of("id", id));
    var evidence = new ArrayList<Map<String, Object>>();
    for (var message : messages)
      if (message.get("evidence") != null) evidence.add(s.parse(s.json(message.get("evidence"))));
    Map<String, Boolean> allowed;
    try {
      allowed = engine.verifyBatch(evidence);
    } catch (DomainProblem ex) {
      allowed = Map.of();
    }
    for (var message : messages) {
      Object proof = message.remove("evidence");
      if (proof != null) {
        var ref = s.json.valueToTree(proof).path("retrievalId").asString();
        if (!Boolean.TRUE.equals(allowed.get(ref))) {
          message.put(
              "text",
              "This saved tutor response is unavailable because its sources require review or could not be verified. Your own message remains saved.");
          message.put("groundingStatus", "UNAVAILABLE");
        }
      }
    }
    value.put("messages", messages);
    value.put(
        "jobs",
        s.rows(
            "SELECT jsonb_build_object('id',id,'state',state,'errorCode',error_code,'version',revision)::text FROM ai_job WHERE thread_id=:id ORDER BY created_at DESC LIMIT 20",
            Map.of("id", id)));
    return value;
  }

  record Message(@NotBlank @Size(min = 2, max = 2500) String text) {}

  @PostMapping("/api/v1/ai/coach/threads/{id}/messages")
  ResponseEntity<Map<String, Object>> message(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Message input) {
    var thread = ownedThread(jwt, id);
    UUID attempt = UUID.fromString(thread.get("attempt_id").toString());
    engine.snapshot(jwt.getSubject(), attempt, thread.get("kind").toString(), null);
    return ResponseEntity.accepted()
        .body(
            s.command(
                jwt.getSubject(),
                key,
                "message:" + id,
                input,
                () -> {
                  s.db
                      .sql("SELECT id FROM coach_thread WHERE id=:id FOR UPDATE")
                      .param("id", id)
                      .query(UUID.class)
                      .single();
                  long pending =
                      s.db
                          .sql(
                              "SELECT count(*) FROM ai_job WHERE thread_id=:id AND state IN ('QUEUED','RUNNING','CANCEL_REQUESTED')")
                          .param("id", id)
                          .query(Long.class)
                          .single();
                  if (pending > 0)
                    throw AiStore.error(
                        409,
                        "AI_JOB_STATE_CONFLICT",
                        "Wait for the saved response or cancel its job before sending another message.");
                  UUID job = UUID.randomUUID();
                  var result =
                      enqueue(
                          job,
                          jwt.getSubject(),
                          attempt,
                          id,
                          thread.get("kind").toString(),
                          Map.of("question", input.text()));
                  s.db
                      .sql(
                          "INSERT INTO coach_message(id,thread_id,job_id,role,text) VALUES(:id,:thread,:job,'USER',:text)")
                      .param("id", UUID.randomUUID())
                      .param("thread", id)
                      .param("job", job)
                      .param("text", input.text())
                      .update();
                  return result;
                }));
  }

  record Hint(@NotNull UUID attemptId, @NotBlank @Size(min = 2, max = 1000) String question) {}

  @PostMapping("/api/v1/ai/hints")
  ResponseEntity<Map<String, Object>> hint(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Hint input) {
    engine.snapshot(jwt.getSubject(), input.attemptId(), "COACH", null);
    return ResponseEntity.accepted()
        .body(
            s.command(
                jwt.getSubject(),
                key,
                "hint",
                input,
                () ->
                    enqueue(
                        UUID.randomUUID(),
                        jwt.getSubject(),
                        input.attemptId(),
                        null,
                        "COACH",
                        Map.of("question", input.question()))));
  }

  record Revision(
      @NotNull UUID attemptId,
      @NotNull UUID assessmentId,
      @NotNull UUID findingId,
      @NotBlank @Size(max = 10000) String revision) {}

  @PostMapping("/api/v1/ai/revision-checks")
  ResponseEntity<Map<String, Object>> revision(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Revision input) {
    engine.snapshot(jwt.getSubject(), input.attemptId(), "REVISION", null);
    return ResponseEntity.accepted()
        .body(
            s.command(
                jwt.getSubject(),
                key,
                "revision",
                input,
                () ->
                    enqueue(
                        UUID.randomUUID(),
                        jwt.getSubject(),
                        input.attemptId(),
                        null,
                        "REVISION",
                        input)));
  }

  @GetMapping("/api/v1/ai/jobs/{id}")
  Map<String, Object> ownJob(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    var job =
        s.one(
            "SELECT jsonb_build_object('id',id,'attemptId',attempt_id,'state',state,'feature',feature,'result',result,'errorCode',error_code,'version',revision)::text FROM ai_job WHERE id=:id AND owner_id=:owner",
            Map.of("id", id, "owner", jwt.getSubject()));
    verifyResult(job);
    return job;
  }

  private void verifyResult(Map<String, Object> job) {
    if (job.get("result") != null && job.get("state").equals("COMPLETED")) {
      var result = s.json.valueToTree(job.get("result"));
      engine.verify(result.path("retrievalId").asString(), result.get("citations"));
    }
  }

  Map<String, Object> enqueue(
      UUID id, String owner, UUID attempt, UUID thread, String feature, Object payload) {
    s.db
        .sql(
            "INSERT INTO ai_job(id,owner_id,feature,attempt_id,thread_id,payload,fingerprint) VALUES(:id,:owner,:feature,:attempt,:thread,CAST(:payload AS jsonb),:hash)")
        .param("id", id)
        .param("owner", owner)
        .param("feature", feature)
        .param("attempt", attempt)
        .param("thread", thread)
        .param("payload", s.json(payload))
        .param("hash", AiStore.hash(s.json(payload)))
        .update();
    return Map.of("id", id, "state", "QUEUED");
  }

  private Map<String, Object> ownedThread(Jwt jwt, UUID id) {
    return s.one(
        "SELECT to_jsonb(t)::text FROM coach_thread t WHERE id=:id AND owner_id=:owner",
        Map.of("id", id, "owner", jwt.getSubject()));
  }

  @GetMapping("/internal/ai/jobs/{id}/context-binding")
  Map<String, Object> contextBinding(@PathVariable UUID id) {
    return s.one(
        "SELECT jsonb_build_object('jobId',id,'ownerId',owner_id,'attemptId',attempt_id,'purpose',feature,'state',state)::text FROM ai_job WHERE id=:id AND state IN ('QUEUED','RUNNING','COMPLETED')",
        Map.of("id", id));
  }
}
