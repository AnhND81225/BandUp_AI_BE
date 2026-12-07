package com.bandup.assessment.evaluation;

import com.bandup.assessment.client.ServiceHttp;
import com.bandup.assessment.exception.DomainProblem;
import com.bandup.assessment.persistence.AssessmentStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class AssessmentController {
  private final AssessmentStore s;
  private final ServiceHttp http;
  private final String ai, profile, content;

  AssessmentController(
      AssessmentStore s,
      ServiceHttp http,
      @org.springframework.beans.factory.annotation.Value(
              "${AI_TUTOR_URL:http://ai-tutor-service:8086}")
          String ai,
      @org.springframework.beans.factory.annotation.Value(
              "${PROFILE_URL:http://learning-profile-service:8085}")
          String profile,
      @org.springframework.beans.factory.annotation.Value(
              "${CONTENT_URL:http://content-service:8082}")
          String content) {
    this.content = content;
    this.s = s;
    this.http = http;
    this.ai = ai;
    this.profile = profile;
  }

  static final String READ =
      "hasAnyAuthority('PERM_AI_VIEWER','PERM_AI_OPERATOR','PERM_AI_BUDGET_MANAGER')";
  static final String SELECT =
      """
      SELECT jsonb_build_object('id',e.id,'attemptId',e.attempt_id,'submittedRevision',e.submitted_revision,'revision',e.revision,'scorerVersion',e.scorer_version,'rubricVersion',e.rubric_version,'status',e.status,'feedback',e.feedback,'errorCode',e.error_code,'createdAt',e.created_at,'evaluatedAt',e.evaluated_at,'jobId',j.id,'jobVersion',j.version,'isOfficial',false,'projectionStatus','PENDING')::text
      FROM evaluation e JOIN assessment_job j ON j.evaluation_id=e.id
      """;

  @GetMapping("/api/v1/assessments/by-attempt/{id}")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> byAttempt(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return checked(
        s.one(
            SELECT
                + " WHERE e.attempt_id=:id AND e.owner_id=:owner ORDER BY e.revision DESC LIMIT 1",
            Map.of("id", id, "owner", jwt.getSubject())),
        jwt.getSubject());
  }

  @GetMapping("/api/v1/assessments/{id}")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return checked(
        s.one(
            SELECT + " WHERE e.id=:id AND e.owner_id=:owner",
            Map.of("id", id, "owner", jwt.getSubject())),
        jwt.getSubject());
  }

  @GetMapping("/api/v1/assessments")
  @PreAuthorize("hasRole('LEARNER')")
  List<Map<String, Object>> history(@AuthenticationPrincipal Jwt jwt) {
    var rows =
        s.rows(
            SELECT.replace("\'feedback\',e.feedback", "\'feedback\',NULL")
                + " WHERE e.owner_id=:owner ORDER BY e.created_at DESC,e.id LIMIT 50",
            Map.of("owner", jwt.getSubject()));
    return rows;
  }

  private Map<String, Object> checked(Map<String, Object> result, String owner) {
    if ("COMPLETED".equals(result.get("status")))
      try {
        var projection =
            http.get(
                profile
                    + "/internal/profile/projection-status?ownerId="
                    + ServiceHttp.encode(owner)
                    + "&evaluationId="
                    + result.get("id"));
        if (projection != null) {
          result.put("projectionStatus", projection.get("status"));
          result.put("projection", projection.get("projection"));
        }
      } catch (DomainProblem ex) {
        result.put("projectionStatus", "PENDING");
      }
    if ("COMPLETED".equals(result.get("status"))
        && "exact-choice-v1".equals(result.get("rubricVersion"))) {
      try {
        var context =
            s.one(
                "SELECT body::text FROM evaluation_context WHERE evaluation_id=:id",
                Map.of("id", UUID.fromString(result.get("id").toString())));
        http.get(content + "/internal/content/bank/" + context.get("contentVersionId") + "/key");
        result.put("feedbackAvailability", "AVAILABLE");
      } catch (DomainProblem ex) {
        result.put("feedback", null);
        result.put("feedbackAvailability", "SOURCE_REVIEW_REQUIRED");
      }
    }
    if ("COMPLETED".equals(result.get("status"))
        && !"exact-choice-v1".equals(result.get("rubricVersion"))) {
      try {
        http.get(ai + "/internal/ai/jobs/" + result.get("jobId"));
        result.put("feedbackAvailability", "AVAILABLE");
      } catch (DomainProblem ex) {
        result.put("feedback", null);
        result.put(
            "feedbackAvailability",
            ex.code.equals("RAG_CITATION_INVALID")
                ? "SOURCE_REVIEW_REQUIRED"
                : "TEMPORARILY_UNAVAILABLE");
        result.put("sourceErrorCode", ex.code);
      }
    }
    return result;
  }

  record Action(
      @NotNull @PositiveOrZero Long expectedVersion, @NotBlank @Size(max = 2000) String reason) {}

  @PostMapping("/api/v1/assessments/{id}/retry")
  @PreAuthorize("hasRole('LEARNER')")
  ResponseEntity<Map<String, Object>> retry(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action action) {
    return ResponseEntity.accepted().body(retry(jwt.getSubject(), id, key, action, false));
  }

  @GetMapping("/api/v1/admin/assessment/jobs")
  @PreAuthorize(READ)
  List<Map<String, Object>> jobs() {
    return s.rows(
        "SELECT (to_jsonb(j)||jsonb_build_object('ownerService','assessment','attemptId',e.attempt_id,'rubricVersion',e.rubric_version))::text FROM assessment_job j JOIN evaluation e ON e.id=j.evaluation_id ORDER BY j.created_at DESC,j.id LIMIT 100",
        Map.of());
  }

  @PostMapping("/api/v1/admin/assessment/jobs/{id}/retry")
  @PreAuthorize("hasAuthority('PERM_AI_OPERATOR')")
  ResponseEntity<Map<String, Object>> adminRetry(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action action) {
    var job =
        s.one("SELECT to_jsonb(j)::text FROM assessment_job j WHERE id=:id", Map.of("id", id));
    return ResponseEntity.accepted()
        .body(
            retry(
                jwt.getSubject(),
                UUID.fromString(job.get("evaluation_id").toString()),
                key,
                action,
                true));
  }

  @PostMapping("/api/v1/admin/assessment/jobs/{id}/cancel")
  @PreAuthorize("hasAuthority('PERM_AI_OPERATOR')")
  ResponseEntity<Map<String, Object>> cancel(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action action) {
    return ResponseEntity.accepted()
        .body(
            command(
                jwt.getSubject(),
                key,
                "cancel:" + id,
                action,
                () -> {
                  var job =
                      s.one(
                          "SELECT to_jsonb(j)::text FROM assessment_job j WHERE id=:id FOR UPDATE",
                          Map.of("id", id));
                  checkVersion(job, action.expectedVersion());
                  String state = job.get("state").toString();
                  if (state.equals("CANCELLED")) return Map.of("id", id, "state", state);
                  if (!Set.of("QUEUED", "WAITING", "RUNNING").contains(state)) throw conflict();
                  boolean immediate = job.get("ai_job_id") == null && !state.equals("RUNNING");
                  String next = immediate ? "CANCELLED" : "CANCEL_REQUESTED";
                  s.db
                      .sql(
                          "UPDATE assessment_job SET state=:state,cancel_requested=true,version=version+1,next_attempt_at=now() WHERE id=:id")
                      .param("id", id)
                      .param("state", next)
                      .update();
                  if (immediate)
                    s.db
                        .sql(
                            "UPDATE evaluation SET status='CANCELLED',error_code='AI_JOB_CANCELLED' WHERE id=:id")
                        .param("id", UUID.fromString(job.get("evaluation_id").toString()))
                        .update();
                  audit(jwt.getSubject(), "CANCEL", id, action.reason());
                  return Map.of("id", id, "state", next);
                }));
  }

  @GetMapping("/internal/assessments/{id}/findings/{findingId}")
  Map<String, Object> finding(
      @PathVariable UUID id,
      @PathVariable UUID findingId,
      @RequestParam String ownerId,
      @RequestParam UUID attemptId) {
    return s.one(
        "SELECT jsonb_build_object('assessmentId',e.id,'attemptId',e.attempt_id,'ownerId',e.owner_id,'submittedRevision',e.submitted_revision,'finding',f.body)::text FROM finding f JOIN evaluation e ON e.id=f.evaluation_id WHERE e.id=:id AND f.id=:finding AND e.owner_id=:owner AND e.attempt_id=:attempt AND e.status='COMPLETED'",
        Map.of("id", id, "finding", findingId, "owner", ownerId, "attempt", attemptId));
  }

  private Map<String, Object> retry(String actor, UUID id, UUID key, Action action, boolean admin) {
    return command(
        actor,
        key,
        "retry:" + id,
        action,
        () -> {
          var e =
              s.one(
                  "SELECT (to_jsonb(e)||jsonb_build_object('jobVersion',j.version,'ai_job_id',j.ai_job_id))::text FROM evaluation e JOIN assessment_job j ON j.evaluation_id=e.id WHERE e.id=:id"
                      + (admin ? "" : " AND e.owner_id=:actor")
                      + " FOR UPDATE OF e,j",
                  admin ? Map.of("id", id) : Map.of("id", id, "actor", actor));
          if (((Number) e.get("jobVersion")).longValue() != action.expectedVersion()
              || !Set.of("FAILED", "REVIEW_NEEDED", "CANCELLED").contains(e.get("status")))
            throw conflict();
          s.db
              .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
              .param("key", "assessment-retry:" + e.get("attempt_id"))
              .query(Object.class)
              .single();
          var latest =
              s.one(
                  "SELECT to_jsonb(e)::text FROM evaluation e WHERE attempt_id=:attempt AND scorer_version=:scorer AND rubric_version=:rubric ORDER BY revision DESC LIMIT 1",
                  Map.of(
                      "attempt",
                      UUID.fromString(e.get("attempt_id").toString()),
                      "scorer",
                      e.get("scorer_version"),
                      "rubric",
                      e.get("rubric_version")));
          if (!latest.get("id").equals(e.get("id"))) throw conflict();
          long revision =
              s.db
                  .sql(
                      "SELECT max(revision)+1 FROM evaluation WHERE attempt_id=:attempt AND scorer_version=:scorer AND rubric_version=:rubric")
                  .param("attempt", UUID.fromString(e.get("attempt_id").toString()))
                  .param("scorer", e.get("scorer_version"))
                  .param("rubric", e.get("rubric_version"))
                  .query(Long.class)
                  .single();
          if (revision > 3) throw conflict();
          UUID evaluation = UUID.randomUUID(), job = UUID.randomUUID();
          s.db
              .sql(
                  "INSERT INTO evaluation(id,owner_id,attempt_id,submitted_revision,revision,scorer_version,rubric_version,status) VALUES(:id,:owner,:attempt,:submitted,:revision,:scorer,:rubric,'QUEUED')")
              .param("id", evaluation)
              .param("owner", e.get("owner_id"))
              .param("attempt", UUID.fromString(e.get("attempt_id").toString()))
              .param("submitted", e.get("submitted_revision"))
              .param("revision", revision)
              .param("scorer", e.get("scorer_version"))
              .param("rubric", e.get("rubric_version"))
              .update();
          s.db
              .sql("INSERT INTO assessment_job(id,evaluation_id) VALUES(:id,:evaluation)")
              .param("id", job)
              .param("evaluation", evaluation)
              .update();
          audit(actor, "RETRY", id, action.reason());
          return Map.of("id", evaluation, "jobId", job, "status", "QUEUED");
        });
  }

  private Map<String, Object> command(
      String actor,
      UUID key,
      String operation,
      Object input,
      java.util.function.Supplier<Map<String, Object>> work) {
    return s.tx.execute(tx -> {
      s.db
          .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
          .param("key", actor + ":" + key)
          .query(Object.class)
          .single();
      String hash = AssessmentStore.hash(operation + ":" + s.json(input));
      var old =
          s.rows(
              "SELECT to_jsonb(c)::text FROM assessment_command c WHERE actor_id=:actor AND key=:key",
              Map.of("actor", actor, "key", key));
      if (!old.isEmpty()) {
        if (!hash.equals(old.getFirst().get("fingerprint"))) throw conflict();
        return s.parse(s.json(old.getFirst().get("result")));
      }
      var result = work.get();
      s.db
          .sql("INSERT INTO assessment_command VALUES(:actor,:key,:hash,CAST(:result AS jsonb))")
          .param("actor", actor)
          .param("key", key)
          .param("hash", hash)
          .param("result", s.json(result))
          .update();
      return result;
    });
  }

  private void audit(String actor, String action, UUID id, String reason) {
    s.db
        .sql("INSERT INTO assessment_audit VALUES(:id,:actor,:action,:target,:reason,now())")
        .param("id", UUID.randomUUID())
        .param("actor", actor)
        .param("action", action)
        .param("target", id)
        .param("reason", reason)
        .update();
  }

  private void checkVersion(Map<String, Object> row, long version) {
    if (((Number) row.get("version")).longValue() != version) throw conflict();
  }

  private DomainProblem conflict() {
    return new DomainProblem(
        HttpStatus.CONFLICT,
        "AI_JOB_STATE_CONFLICT",
        "The job changed or cannot perform this operation. Reload its current state before retrying.",
        null);
  }
}
