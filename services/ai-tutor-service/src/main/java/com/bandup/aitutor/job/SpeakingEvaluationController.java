package com.bandup.aitutor.job;

import com.bandup.aitutor.persistence.AiStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Voice requests use immutable Practice snapshots and the existing grounded job worker. */
@RestController
class SpeakingEvaluationController {
  private final AiStore s;
  private final AiEngine engine;

  SpeakingEvaluationController(AiStore s, AiEngine engine) {
    this.s = s;
    this.engine = engine;
  }

  record Start(@NotNull UUID voiceSnapshotId) {}

  @PostMapping("/api/v1/ai/speaking/evaluations")
  ResponseEntity<Map<String, Object>> create(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Start input) {
    var snapshot = engine.voiceSnapshot(jwt.getSubject(), input.voiceSnapshotId());
    var result =
        s.command(
            jwt.getSubject(),
            input.voiceSnapshotId(),
            "speaking-evaluation",
            input,
            () -> {
              UUID id = UUID.randomUUID();
              UUID attempt =
                  snapshot.get("contextAttemptId") == null
                      ? null
                      : UUID.fromString(snapshot.get("contextAttemptId").toString());
              s.db
                  .sql(
                      "INSERT INTO ai_job(id,owner_id,feature,attempt_id,payload,fingerprint) VALUES(:id,:owner,'SPEAKING_AUDIO',:attempt,CAST(:payload AS jsonb),:hash)")
                  .param("id", id)
                  .param("owner", jwt.getSubject())
                  .param("attempt", attempt)
                  .param("payload", s.json(input))
                  .param("hash", AiStore.hash(s.json(input)))
                  .update();
              return Map.of("id", id, "state", "QUEUED");
            });
    return ResponseEntity.accepted().body(result);
  }

  @GetMapping("/api/v1/ai/speaking/evaluations/{snapshotId}")
  Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID snapshotId) {
    engine.voiceSnapshot(jwt.getSubject(), snapshotId);
    var result =
        s.one(
            "SELECT jsonb_build_object('id',id,'state',state,'result',result,'errorCode',error_code,'version',revision)::text FROM ai_job WHERE owner_id=:owner AND feature='SPEAKING_AUDIO' AND payload->>'voiceSnapshotId'=:snapshot ORDER BY created_at DESC LIMIT 1",
            Map.of("owner", jwt.getSubject(), "snapshot", snapshotId.toString()));
    if ("COMPLETED".equals(result.get("state")) && result.get("result") != null) {
      var output = s.json.valueToTree(result.get("result"));
      engine.verify(output.path("retrievalId").asString(), output.get("citations"));
    }
    return result;
  }

  record Retry(@jakarta.validation.constraints.PositiveOrZero long expectedVersion) {}

  @PostMapping("/api/v1/ai/speaking/evaluations/{snapshotId}/retry")
  ResponseEntity<Map<String, Object>> retry(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID snapshotId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Retry input) {
    engine.voiceSnapshot(jwt.getSubject(), snapshotId);
    return ResponseEntity.accepted()
        .body(
            s.command(
                jwt.getSubject(),
                key,
                "voice-review-retry:" + snapshotId,
                input,
                () -> {
                  var job =
                      s.one(
                          "SELECT to_jsonb(j)::text FROM ai_job j WHERE owner_id=:owner AND feature='SPEAKING_AUDIO' AND payload->>'voiceSnapshotId'=:snapshot FOR UPDATE",
                          Map.of("owner", jwt.getSubject(), "snapshot", snapshotId.toString()));
                  UUID id = UUID.fromString(job.get("id").toString());
                  long pending =
                      s.db
                          .sql(
                              "SELECT count(*) FROM ai_quota_reservation WHERE logical_job_id=:id AND state IN ('RESERVED','UNKNOWN')")
                          .param("id", id)
                          .query(Long.class)
                          .single();
                  if (!job.get("state").equals("FAILED")
                      || ((Number) job.get("revision")).longValue() != input.expectedVersion()
                      || ((Number) job.get("attempts")).intValue() >= 3
                      || pending != 0)
                    throw AiStore.error(
                        409,
                        "AI_RETRY_UNAVAILABLE",
                        "Only a known failed language review can be explicitly retried with a fresh budget. Unknown calls require operator reconciliation.");
                  s.db
                      .sql(
                          "UPDATE ai_job SET state='QUEUED',error_code=NULL,result=NULL,lease_id=NULL,lease_until=NULL,revision=revision+1 WHERE id=:id")
                      .param("id", id)
                      .update();
                  s.audit(
                      jwt.getSubject(),
                      "VOICE_REVIEW_RETRY",
                      id,
                      "Owner requested a fresh bounded attempt",
                      Map.of("snapshotId", snapshotId));
                  return Map.of(
                      "id", id, "state", "QUEUED", "version", input.expectedVersion() + 1);
                }));
  }
}
