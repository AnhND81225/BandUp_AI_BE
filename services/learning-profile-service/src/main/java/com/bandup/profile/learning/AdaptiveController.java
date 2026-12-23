package com.bandup.profile.learning;

import com.bandup.profile.client.ServiceHttp;
import com.bandup.profile.exception.ProfileProblem;
import com.bandup.profile.persistence.AdaptiveStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class AdaptiveController {
  private final AdaptiveStore s;
  private final JourneyService journey;
  private final StudyTime studyTime;
  private final AdaptivePlanner planner;
  private final ServiceHttp http;
  private final String assessment, practice, ai;

  AdaptiveController(
      AdaptiveStore s,
      AdaptivePlanner planner,
      JourneyService journey,
      StudyTime studyTime,
      ServiceHttp http,
      @Value("${ASSESSMENT_URL:http://assessment-service:8084}") String assessment,
      @Value("${PRACTICE_URL:http://practice-service:8083}") String practice,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai) {
    this.ai = ai;
    this.s = s;
    this.journey = journey;
    this.studyTime = studyTime;
    this.planner = planner;
    this.http = http;
    this.assessment = assessment;
    this.practice = practice;
  }

  @GetMapping("/api/v1/profile/skills")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> skills(@AuthenticationPrincipal Jwt jwt) {
    return skills(jwt.getSubject());
  }

  private Map<String, Object> skills(String owner) {
    var definitions =
        s.rows(
            "SELECT jsonb_build_object('id',id,'parentId',parent_id,'label',label,'objective',objective)::text FROM skill_definition ORDER BY id",
            Map.of());
    var states =
        s.rows(
            "SELECT body::text FROM skill_state WHERE owner_id=:owner ORDER BY skill_id,comparison_key",
            Map.of("owner", owner));
    for (var state : states)
      if (state.get("freshUntil") != null
          && !Instant.parse(state.get("freshUntil").toString()).isAfter(Instant.now())) {
        state.put("state", "REVIEW_DUE");
        state.put("freshness", "REVIEW_DUE");
        state.put("reasonCode", "EVIDENCE_REVIEW_DUE");
      }
    var achievements =
        s.rows(
            "SELECT jsonb_build_object('skillId',skill_id,'comparisonKey',comparison_key,'achievedAt',achieved_at,'policyVersion',policy_version)::text FROM skill_achievement WHERE owner_id=:owner ORDER BY skill_id,comparison_key",
            Map.of("owner", owner));
    var bySkill =
        java.util.stream.Collectors.groupingBy((Map<String, Object> row) -> row.get("skillId"));
    var earned = achievements.stream().collect(bySkill);
    var measured = states.stream().collect(bySkill);
    for (var skill : definitions) {
      skill.put("achievements", earned.getOrDefault(skill.get("id"), List.of()));
      var variants = measured.getOrDefault(skill.get("id"), List.of());
      skill.put("measurements", variants);
      skill.put(
          "state",
          variants.isEmpty()
              ? "UNASSESSED"
              : variants.size() == 1 ? variants.getFirst().get("state") : "MULTIPLE_CONTEXTS");
      skill.put("accuracy", variants.size() == 1 ? variants.getFirst().get("accuracy") : null);
    }
    return Map.of(
        "items", definitions, "projection", checkpoint(owner), "estimatedBandAvailable", false);
  }

  @GetMapping("/api/v1/profile/mistakes")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> mistakes(@AuthenticationPrincipal Jwt jwt) {
    return Map.of(
        "items",
        mistakes(jwt.getSubject()),
        "projection",
        checkpoint(jwt.getSubject()),
        "trend",
        trend(jwt.getSubject()));
  }

  private List<Map<String, Object>> mistakes(String owner) {
    return s.rows(
        "SELECT (body||jsonb_build_object('id',id,'skillId',skill_id,'patternKey',pattern_key,'state',state,'relapseCount',relapse_count,'repairingAt',repairing_at,'resolvedAt',resolved_at))::text FROM mistake WHERE owner_id=:owner AND state<>'WITHDRAWN' ORDER BY body->>'lastSeen' DESC,id LIMIT 100",
        Map.of("owner", owner));
  }

  @GetMapping("/api/v1/profile/mistakes/{id}")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> mistake(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    String owner = jwt.getSubject();
    var result =
        s.one(
            "SELECT (body||jsonb_build_object('id',id,'skillId',skill_id,'patternKey',pattern_key,'state',state))::text FROM mistake WHERE id=:id AND owner_id=:owner",
            Map.of("id", id, "owner", owner));
    var evidence =
        s.rows(
            "SELECT jsonb_build_object('evaluationId',e.evaluation_id,'attemptId',e.attempt_id,'findingId',f.finding_id,'finding',f.body,'submittedAt',e.body->'context'->>'submittedAt','provisional',e.body->>'measurement'<>'REVIEWED_OBJECTIVE')::text FROM grouped_mistake_evidence f JOIN assessment_evidence e ON e.evaluation_id=f.evaluation_id AND e.active WHERE f.mistake_id=:id AND e.owner_id=:owner ORDER BY e.received_at DESC LIMIT 30",
            Map.of("id", id, "owner", owner));
    var checked = new HashMap<String, Boolean>();
    for (var item : evidence) {
      String evaluation = item.get("evaluationId").toString();
      boolean available =
          checked.computeIfAbsent(
              evaluation,
              k -> {
                try {
                  http.get(
                      assessment
                          + "/internal/assessments/"
                          + k
                          + "/projection?ownerId="
                          + ServiceHttp.encode(owner));
                  return true;
                } catch (ProfileProblem ex) {
                  return false;
                }
              });
      if (!available) {
        item.put("finding", null);
        item.put("availability", "SOURCE_OR_SERVICE_UNAVAILABLE");
      }
    }
    result.put("evidence", evidence);
    result.put(
        "transfers",
        s.rows(
            "SELECT jsonb_build_object('id',id,'sourceAttemptId',source_attempt_id,'dueAt',due_at)::text FROM transfer_request WHERE owner_id=:owner AND mistake_id=:id ORDER BY due_at",
            Map.of("owner", owner, "id", id)));
    return result;
  }

  @PostMapping({"/api/v1/profile/mistakes/{id}/resolve", "/api/v1/profile/skills/{id}/mastery"})
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> denyManual() {
    throw AdaptiveStore.error(
        409,
        "MASTERY_EVIDENCE_INSUFFICIENT",
        "Only verified fresh independent results can resolve a mistake or establish mastery.");
  }

  record PlanInput(@NotNull Integer minutes, @PositiveOrZero Long setupRevision) {}

  @PostMapping("/api/v1/profile/plans")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> create(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody PlanInput input) {
    return planner.create(jwt.getSubject(), key, input.minutes(), input.setupRevision());
  }

  @GetMapping("/api/v1/profile/plans/today")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> today(
      @AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "15") int minutes) {
    return planner.today(jwt.getSubject(), minutes);
  }

  @GetMapping("/api/v1/profile/plans/{id}")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> plan(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return planner.read(jwt.getSubject(), id);
  }

  record Start(@NotNull UUID attemptId, @NotNull @Positive Long expectedVersion) {}

  record Action(@NotNull @Positive Long expectedVersion) {}

  @PostMapping("/api/v1/profile/plans/{id}/tasks/{task}/start")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> start(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID task,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Start input) {
    return planner.start(
        jwt.getSubject(), key, id, task, input.attemptId(), input.expectedVersion());
  }

  @PostMapping("/api/v1/profile/plans/{id}/tasks/{task}/complete")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> complete(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID task,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return planner.action(jwt.getSubject(), key, id, task, input.expectedVersion(), true);
  }

  @PostMapping("/api/v1/profile/plans/{id}/tasks/{task}/skip")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> skip(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID task,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return planner.action(jwt.getSubject(), key, id, task, input.expectedVersion(), false);
  }

  @GetMapping("/api/v1/profile/lessons/{id}/progress")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> progress(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return s.one(
        "SELECT jsonb_build_object('taskId',t.id,'planId',p.id,'state',t.state,'attemptId',t.attempt_id,'evaluationId',t.completed_evaluation_id,'completedAt',t.completed_at)::text FROM plan_task t JOIN learning_plan p ON p.id=t.plan_id WHERE t.id=:id AND p.owner_id=:owner",
        Map.of("id", id, "owner", jwt.getSubject()));
  }

  @PostMapping("/api/v1/profile/study-time")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, UUID> pulse(
      @AuthenticationPrincipal Jwt jwt, @RequestBody Map<String, Object> input) {
    return Map.of("pulseId", studyTime.pulse(jwt.getSubject(), input));
  }

  @GetMapping("/api/v1/profile/dashboard")
  @PreAuthorize("hasRole('LEARNER')")
  @Transactional(
      readOnly = true,
      isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  Map<String, Object> dashboard(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(defaultValue = "15") int minutes,
      @RequestParam(defaultValue = "7") int studyDays) {
    AdaptivePlanner.validateDuration(minutes);
    if (!Set.of(7, 30, 60).contains(studyDays))
      throw AdaptiveStore.error(422, "VALIDATION_FAILED", "Choose 7, 30 or 60 study days.");
    String owner = jwt.getSubject();
    var samples =
        journey.startingResults(owner).stream()
            .collect(
                java.util.stream.Collectors.partitioningBy(
                    row -> "DIAGNOSTIC".equals(row.get("kind"))));
    var baseline = samples.get(true);
    var skillSummary = skills(owner);
    // Count due words only. The review queue rechecks display rights before returning text.
    var counts =
        s.db
            .sql(
                """
                SELECT (SELECT count(*) FROM plan_task t JOIN learning_plan p ON p.id=t.plan_id
                          WHERE p.owner_id=:owner AND t.state='COMPLETED') AS completed,
                       (SELECT count(*) FROM vocabulary_card
                          WHERE owner_id=:owner AND retired_at IS NULL AND due_at<=now()) AS due
                """)
            .param("owner", owner)
            .query()
            .singleRow();
    var result =
        new LinkedHashMap<String, Object>(
            Map.of(
                "skills",
                skillSummary,
                "mistakes",
                mistakes(owner),
                "projection",
                skillSummary.get("projection"),
                "trend",
                trend(owner),
                "baseline",
                baseline,
                "completedTaskCount",
                counts.get("completed"),
                "scheduledWords",
                counts.get("due"),
                "estimatedBandAvailable",
                false));
    journey
        .activity(owner)
        .ifPresent(activity -> {
          result.put("activity", activity);
          result.put("studyTime", studyTime.history(owner, activity.today(), studyDays));
        });
    var coverage = journey.coverage(owner);
    result.put("coverage", coverage);
    result.put("practiceSamples", samples.get(false));
    journey.roadmap(owner, baseline.isEmpty()).ifPresent(roadmap -> result.put("roadmap", roadmap));
    var groups = journey.relatedPatterns(owner);
    result.put("relatedPatterns", groups);
    JourneyService.nextAction(
            planner.snapshot(owner, minutes),
            baseline.isEmpty(),
            ((Number) result.get("scheduledWords")).longValue(),
            groups,
            coverage,
            ((Map<?, ?>) result.get("projection")).get("status"))
        .ifPresent(action -> result.put("nextAction", action));
    return result;
  }

  private List<Map<String, Object>> trend(String owner) {
    return s.rows(
        """
        SELECT jsonb_build_object(
          'studyDate', study_date,
          'skillIds', COALESCE(jsonb_agg(DISTINCT skill ORDER BY skill)
            FILTER (WHERE skill IS NOT NULL), '[]'::jsonb),
          'submittedAttemptCount', count(DISTINCT attempt_id),
          'findingAttemptCount', count(DISTINCT attempt_id) FILTER (WHERE has_finding),
          'objectiveMeasuredAttemptCount', count(DISTINCT attempt_id) FILTER (WHERE objective)
        )::text
        FROM (
          SELECT e.attempt_id, NULLIF(trim(e.body->'context'->>'skillId'), '') AS skill,
            COALESCE((e.body->'context'->>'studyDate')::date,
              ((e.body->'context'->>'submittedAt')::timestamptz AT TIME ZONE p.timezone)::date) AS study_date,
            jsonb_array_length(e.body->'feedback'->'findings') > 0 AS has_finding,
            e.body->>'measurement' = 'REVIEWED_OBJECTIVE' AS objective
          FROM assessment_evidence e JOIN learner_preference p ON p.owner_id=e.owner_id
          WHERE e.owner_id=:owner AND e.active
        ) d GROUP BY study_date ORDER BY study_date DESC LIMIT 30
        """,
        Map.of("owner", owner));
  }

  Map<String, Object> checkpoint(String owner) {
    var result =
        s.rows(
            "SELECT jsonb_build_object('revision',revision,'asOf',as_of,'status',CASE WHEN EXISTS(SELECT FROM correction_evidence ce WHERE ce.owner_id=c.owner_id AND ce.state='PENDING') THEN 'PROJECTION_PENDING' WHEN last_error IS NULL THEN 'CURRENT_AS_OF' ELSE 'ASSESSMENT_INCOMPLETE' END,'pendingCorrections',(SELECT count(*) FROM correction_evidence ce WHERE ce.owner_id=c.owner_id AND ce.state='PENDING'),'errorCode',last_error)::text FROM projection_checkpoint c WHERE c.owner_id=:owner",
            Map.of("owner", owner));
    return result.isEmpty() ? Map.of("revision", 0, "status", "NO_EVIDENCE") : result.getFirst();
  }

  @GetMapping("/internal/profile/projection-status")
  Map<String, Object> projectionStatus(
      @RequestParam String ownerId, @RequestParam UUID evaluationId) {
    var evidence =
        s.db
            .sql(
                "SELECT active FROM assessment_evidence WHERE owner_id=:owner AND evaluation_id=:id")
            .param("owner", ownerId)
            .param("id", evaluationId)
            .query(Boolean.class)
            .optional();
    String status = evidence.isPresent() ? (evidence.get() ? "APPLIED" : "SUPERSEDED") : "PENDING";
    return Map.of(
        "status",
        status,
        "projection",
        evidence.isPresent() ? checkpoint(ownerId) : Map.of("revision", 0, "status", "PENDING"));
  }

  @GetMapping("/internal/profile/learner-context")
  Map<String, Object> context(
      @RequestParam String ownerId,
      @RequestParam UUID attemptId,
      @RequestParam UUID jobId,
      @RequestParam String purpose) {
    if (ownerId.isBlank()
        || ownerId.length() > 255
        || !Set.of("ASSESSMENT", "COACH", "REVISION", "SPEAKING_TEXT", "SPEAKING_AUDIO")
            .contains(purpose))
      throw AdaptiveStore.error(
          422, "VALIDATION_FAILED", "A verified learner job and practice context are required.");
    var binding = http.get(ai + "/internal/ai/jobs/" + jobId + "/context-binding");
    if (!jobId.toString().equals(binding.get("jobId"))
        || !ownerId.equals(binding.get("ownerId"))
        || !attemptId.toString().equals(binding.get("attemptId"))
        || !purpose.equals(binding.get("purpose")))
      throw AdaptiveStore.error(
          403, "ACCESS_DENIED", "The job is not bound to this learner, attempt and purpose.");
    var relation =
        http.get(
            practice
                + "/internal/practice/relationships/"
                + attemptId
                + "?ownerId="
                + ServiceHttp.encode(ownerId));
    if (!ownerId.equals(relation.get("ownerId"))
        || !attemptId.toString().equals(relation.get("id"))
        || !purpose.equals("ASSESSMENT") && !"GUIDED".equals(relation.get("mode")))
      throw AdaptiveStore.error(
          403, "ACCESS_DENIED", "This learner context is not authorized for the job purpose.");
    var mistakes =
        mistakes(ownerId).stream()
            .filter(m ->
                Set.of("DETECTED", "RECURRING", "REPAIRING", "REOPENED").contains(m.get("state")))
            .limit(5)
            .map(m ->
                Map.of(
                    "skillId",
                    m.get("skillId"),
                    "patternKey",
                    m.get("patternKey"),
                    "state",
                    m.get("state"),
                    "provisional",
                    ((Number) m.get("provisionalOccurrences")).intValue() > 0))
            .toList();
    return Map.of(
        "jobId",
        jobId,
        "attemptId",
        attemptId,
        "preferredLanguage",
        s.db
            .sql(
                "SELECT preferred_language FROM learner_preference WHERE owner_id=:owner AND preferred_language IS NOT NULL")
            .param("owner", ownerId)
            .query(String.class)
            .optional()
            .orElse("en"),
        "selectedSkillId",
        relation.get("skillId"),
        "mistakes",
        mistakes,
        "skills",
        s.rows(
            "SELECT body::text FROM skill_state WHERE owner_id=:owner ORDER BY skill_id,comparison_key LIMIT 10",
            Map.of("owner", ownerId)),
        "plans",
        s.rows(
            "SELECT jsonb_build_object('id',p.id,'version',p.version,'studyDate',p.study_date)::text FROM learning_plan p WHERE owner_id=:owner ORDER BY created_at DESC LIMIT 1",
            Map.of("owner", ownerId)),
        "projection",
        checkpoint(ownerId),
        "policyVersion",
        "adaptive-v1");
  }
}
