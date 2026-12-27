package com.bandup.aitutor.operations;

import com.bandup.aitutor.exception.DomainProblem;
import com.bandup.aitutor.persistence.AiStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin")
class AiAdminController {
  private final AiStore s;

  AiAdminController(AiStore s) {
    this.s = s;
  }

  static final String READ =
      "hasAnyAuthority('PERM_AI_VIEWER','PERM_AI_OPERATOR','PERM_AI_BUDGET_MANAGER')";
  static final String BUDGET = "hasAuthority('PERM_AI_BUDGET_MANAGER')";
  static final String OPERATOR = "hasAuthority('PERM_AI_OPERATOR')";

  @GetMapping("/ai/usage/rag")
  @PreAuthorize(READ)
  List<Map<String, Object>> rag() {
    return s.rows(
        """
        WITH jobs AS (
        SELECT j.id,j.feature,j.state,j.attempts,extract(epoch FROM j.finished_at-j.created_at)*1000 AS elapsed
        FROM ai_job j WHERE j.created_at>=now()-interval '30 days' AND j.finished_at IS NOT NULL
        AND j.state IN ('COMPLETED','CANCELLED','FAILED','REVIEW_NEEDED')
        AND j.feature IN ('COACH','ASSESSMENT','REVISION','SPEAKING_TEXT','SPEAKING_AUDIO')),
        billing AS (
        SELECT j.id,count(*) AS calls,
        CASE WHEN count(*)=count(u.estimated_cost) THEN sum(u.estimated_cost) END AS usd,
        sum(u.latency_ms) FILTER(WHERE u.feature='QUERY_EMBEDDING') AS embedding,
        sum(u.latency_ms) FILTER(WHERE u.feature=j.feature) AS generation
        FROM jobs j JOIN ai_call_usage u ON u.logical_job_id=j.id GROUP BY j.id),
        timing AS (SELECT job_id AS id,sum(search_ms) AS search,sum(verify_ms) AS verify FROM rag_stage_measurement GROUP BY job_id)
        SELECT jsonb_build_object('feature',feature,'state',state,'requests',count(*),'known',count(usd),
        'meanUsd',avg(usd),'retries',sum(greatest(attempts-1,0)),
        'totalUsd',sum(usd),'calls',coalesce(sum(calls),0),
        'endToEnd',percentile_disc(array[0.5,0.95,0.99]) WITHIN GROUP (ORDER BY elapsed),
        'embedding',percentile_disc(array[0.5,0.95,0.99]) WITHIN GROUP (ORDER BY embedding),
        'generation',percentile_disc(array[0.5,0.95,0.99]) WITHIN GROUP (ORDER BY generation),
        'search',percentile_disc(array[0.5,0.95,0.99]) WITHIN GROUP (ORDER BY search),
        'verify',percentile_disc(array[0.5,0.95,0.99]) WITHIN GROUP (ORDER BY verify),
        'samples',jsonb_build_array(count(elapsed),count(embedding),count(search),count(generation),count(verify)))::text
        FROM jobs LEFT JOIN billing USING(id) LEFT JOIN timing USING(id)
        GROUP BY feature,state ORDER BY feature,state
        """,
        Map.of());
  }

  @GetMapping("/ai/usage/calls")
  @PreAuthorize(READ)
  List<Map<String, Object>> calls(
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant to,
      @RequestParam(required = false) String model,
      @RequestParam(required = false) String feature,
      @RequestParam(required = false) UUID cursor) {
    var args = filters(from, to, model, feature);
    String page = "";
    if (cursor != null) {
      args.put("cursor", cursor);
      page = " AND u.call_id<:cursor";
    }
    return s.rows(
        "SELECT (to_jsonb(u)-'owner_id')::text FROM ai_call_usage u WHERE "
            + FILTER
            + page
            + " ORDER BY u.call_id DESC LIMIT 100",
        args);
  }

  static final String FILTER =
      "u.started_at>=:from AND u.started_at<:to AND (CAST(:model AS text) IS NULL OR u.model=:model) AND (CAST(:feature AS text) IS NULL OR u.feature=:feature)";

  private Map<String, Object> filters(Instant from, Instant to, String model, String feature) {
    Instant end = to == null ? Instant.now() : to,
        start = from == null ? end.minus(Duration.ofDays(1)) : from;
    if (!start.isBefore(end)
        || Duration.between(start, end).compareTo(Duration.ofDays(31)) > 0
        || model != null && model.length() > 120
        || feature != null && feature.length() > 30)
      throw AiStore.error(
          422,
          "VALIDATION_FAILED",
          "Choose a valid usage range up to31 days and supported filter lengths.");
    var args = new HashMap<String, Object>();
    args.put("from", start.atOffset(ZoneOffset.UTC));
    args.put("to", end.atOffset(ZoneOffset.UTC));
    args.put("model", model);
    args.put("feature", feature);
    return args;
  }

  @GetMapping("/ai/usage/summary")
  @PreAuthorize(READ)
  Map<String, Object> summary(
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant to,
      @RequestParam(required = false) String model,
      @RequestParam(required = false) String feature) {
    var args = filters(from, to, model, feature);
    var result =
        s.one(
            "SELECT jsonb_build_object('requests',count(*),'audioSeconds',sum(audio_seconds),'audioRequests',count(*) FILTER(WHERE billing_unit='SECONDS'),'unknownAudioRequests',count(*) FILTER(WHERE billing_unit='SECONDS' AND audio_seconds IS NULL),'inputTokens',coalesce(sum(input_tokens),0),'outputTokens',coalesce(sum(output_tokens),0),'cachedInputTokens',coalesce(sum(cached_input_tokens),0),'reasoningTokens',coalesce(sum(reasoning_tokens),0),'unknownUsageRequests',count(*) FILTER(WHERE usage_quality='UNKNOWN'),'simulatedRequests',count(*) FILTER(WHERE usage_quality='SIMULATED'),'unknownCostRequests',count(*) FILTER(WHERE estimated_cost IS NULL),'estimatedCostUsd',sum(estimated_cost),'successCount',count(*) FILTER(WHERE status='COMPLETED'),'failedCount',count(*) FILTER(WHERE status NOT IN ('COMPLETED','STARTED')),'p95LatencyMs',percentile_cont(0.95) WITHIN GROUP(ORDER BY latency_ms))::text FROM ai_call_usage u WHERE "
                + FILTER,
            args);
    result.put("from", args.get("from"));
    result.put("to", args.get("to"));
    result.put("asOf", Instant.now());
    result.put("isEstimate", true);
    return result;
  }

  @GetMapping("/ai/usage/timeseries")
  @PreAuthorize(READ)
  List<Map<String, Object>> timeseries(
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant to,
      @RequestParam(required = false) String model,
      @RequestParam(required = false) String feature) {
    return s.rows(
        "SELECT jsonb_build_object('day',(started_at AT TIME ZONE 'UTC')::date,'requests',count(*),'audioSeconds',sum(audio_seconds),'audioRequests',count(*) FILTER(WHERE billing_unit='SECONDS'),'unknownAudioRequests',count(*) FILTER(WHERE billing_unit='SECONDS' AND audio_seconds IS NULL),'inputTokens',coalesce(sum(input_tokens),0),'outputTokens',coalesce(sum(output_tokens),0),'unknownUsageRequests',count(*) FILTER(WHERE usage_quality='UNKNOWN'),'estimatedCostUsd',sum(estimated_cost))::text FROM ai_call_usage u WHERE "
            + FILTER
            + " GROUP BY (started_at AT TIME ZONE 'UTC')::date ORDER BY (started_at AT TIME ZONE 'UTC')::date",
        filters(from, to, model, feature));
  }

  @GetMapping("/ai/jobs")
  @PreAuthorize(READ)
  List<Map<String, Object>> jobs(@RequestParam(required = false) UUID cursor) {
    var args = new HashMap<String, Object>();
    String where = "";
    if (cursor != null) {
      where = " WHERE id<:cursor";
      args.put("cursor", cursor);
    }
    return s.rows(
        "SELECT jsonb_build_object('id',id,'ownerService','ai-tutor','attemptId',attempt_id,'feature',feature,'state',state,'attempts',attempts,'version',revision,'createdAt',created_at,'finishedAt',finished_at,'errorCode',error_code)::text FROM ai_job"
            + where
            + " ORDER BY id DESC LIMIT 100",
        args);
  }

  @GetMapping("/ai/jobs/{id}")
  @PreAuthorize(READ)
  Map<String, Object> job(@PathVariable UUID id) {
    return s.one(
        "SELECT jsonb_build_object('id',id,'ownerService','ai-tutor','attemptId',attempt_id,'feature',feature,'state',state,'attempts',attempts,'version',revision,'createdAt',created_at,'finishedAt',finished_at,'errorCode',error_code,'schemaVersion',1)::text FROM ai_job WHERE id=:id",
        Map.of("id", id));
  }

  record Action(
      @NotNull @PositiveOrZero Long expectedVersion, @NotBlank @Size(max = 2000) String reason) {}

  @PostMapping("/ai/jobs/{id}/cancel")
  @PreAuthorize(OPERATOR)
  ResponseEntity<Map<String, Object>> cancel(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return ResponseEntity.accepted()
        .body(
            s.command(
                jwt.getSubject(),
                key,
                "cancel:" + id,
                input,
                () -> {
                  var row =
                      s.one(
                          "SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id FOR UPDATE",
                          Map.of("id", id));
                  version(row, "revision", input.expectedVersion());
                  String state = row.get("state").toString();
                  if (!Set.of("QUEUED", "RUNNING", "CANCEL_REQUESTED", "CANCELLED").contains(state))
                    throw conflict();
                  String next =
                      state.equals("QUEUED")
                          ? "CANCELLED"
                          : state.equals("RUNNING") ? "CANCEL_REQUESTED" : state;
                  s.db
                      .sql("UPDATE ai_job SET state=:state,revision=revision+1 WHERE id=:id")
                      .param("id", id)
                      .param("state", next)
                      .update();
                  s.audit(
                      jwt.getSubject(), "JOB_CANCEL", id, input.reason(), Map.of("state", next));
                  return Map.of("id", id, "state", next);
                }));
  }

  @PostMapping("/ai/jobs/{id}/retry")
  @PreAuthorize(OPERATOR)
  ResponseEntity<Map<String, Object>> retry(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return ResponseEntity.accepted()
        .body(
            s.command(
                jwt.getSubject(),
                key,
                "retry:" + id,
                input,
                () -> {
                  var row =
                      s.one(
                          "SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id FOR UPDATE",
                          Map.of("id", id));
                  version(row, "revision", input.expectedVersion());
                  if (!Set.of("FAILED", "REVIEW_NEEDED", "CANCELLED").contains(row.get("state"))
                      || row.get("feature").equals("ASSESSMENT")
                      || ((Number) row.get("attempts")).intValue() >= 3) throw conflict();
                  // Assessment retries are owned by Assessment; other jobs reuse immutable inputs
                  // with fresh admission.
                  s.db
                      .sql(
                          "UPDATE ai_job SET state='QUEUED',error_code=NULL,lease_id=NULL,lease_until=NULL,revision=revision+1 WHERE id=:id")
                      .param("id", id)
                      .update();
                  s.audit(
                      jwt.getSubject(), "JOB_RETRY", id, input.reason(), Map.of("state", "QUEUED"));
                  return Map.of("id", id, "state", "QUEUED");
                }));
  }

  @GetMapping("/ai/quotas")
  @PreAuthorize(READ)
  List<Map<String, Object>> quotas() {
    return s.rows(
        "SELECT to_jsonb(p)::text FROM ai_quota_policy p ORDER BY scope,scope_key LIMIT 200",
        Map.of());
  }

  record Policy(
      @NotNull @Pattern(regexp = "GLOBAL|PLAN|USER|FEATURE") String scope,
      @NotBlank @Size(max = 255) String scopeKey,
      @NotNull Boolean enabled,
      @NotNull @PositiveOrZero Long maxRequests,
      @NotNull @PositiveOrZero Long maxTokens,
      @Min(1) @Max(1000000) int maxInputTokens,
      @Min(1) @Max(16000) int maxOutputTokens,
      @Min(0) @Max(100) int maxConcurrent,
      @DecimalMin("0") BigDecimal spendUsd,
      @NotBlank @Size(max = 2000) String reason) {}

  @PostMapping("/ai/quotas")
  @PreAuthorize(BUDGET)
  Map<String, Object> createPolicy(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Policy input) {
    return s.command(
        jwt.getSubject(),
        key,
        "policy",
        input,
        () -> {
          admissionLock();
          UUID id = UUID.randomUUID();
          if (input.scope().equals("GLOBAL") && !input.scopeKey().equals("*")
              || input.scope().equals("PLAN")
                  && !Set.of("DEFAULT", "SYSTEM_INGEST").contains(input.scopeKey()))
            throw AiStore.error(
                422,
                "VALIDATION_FAILED",
                "Use the defined global/default or system ingestion policy scope.");
          if (s.db
                  .sql("SELECT count(*) FROM ai_quota_policy WHERE scope=:scope AND scope_key=:key")
                  .param("scope", input.scope())
                  .param("key", input.scopeKey())
                  .query(Long.class)
                  .single()
              != 0) throw conflict();
          s.db
              .sql(
                  "INSERT INTO ai_quota_policy(id,scope,scope_key,enabled,max_requests,max_tokens,max_input_tokens,max_output_tokens,max_concurrent,spend_usd) VALUES(:id,:scope,:key,:enabled,:requests,:tokens,:input,:output,:concurrent,:spend)")
              .param("id", id)
              .param("scope", input.scope())
              .param("key", input.scopeKey())
              .param("enabled", input.enabled())
              .param("requests", input.maxRequests())
              .param("tokens", input.maxTokens())
              .param("input", input.maxInputTokens())
              .param("output", input.maxOutputTokens())
              .param("concurrent", input.maxConcurrent())
              .param("spend", input.spendUsd())
              .update();
          s.audit(
              jwt.getSubject(),
              "QUOTA_CREATE",
              id,
              input.reason(),
              Map.of("scope", input.scope(), "key", input.scopeKey()));
          return Map.of("id", id, "version", 0);
        });
  }

  record PolicyUpdate(
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotNull Boolean enabled,
      @NotNull @PositiveOrZero Long maxRequests,
      @NotNull @PositiveOrZero Long maxTokens,
      @Min(1) @Max(1000000) int maxInputTokens,
      @Min(1) @Max(16000) int maxOutputTokens,
      @Min(0) @Max(100) int maxConcurrent,
      @DecimalMin("0") BigDecimal spendUsd,
      @NotBlank @Size(max = 2000) String reason) {}

  @PatchMapping("/ai/quotas/{id}")
  @PreAuthorize(BUDGET)
  Map<String, Object> updatePolicy(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody PolicyUpdate input) {
    return s.command(
        jwt.getSubject(),
        key,
        "policy-update:" + id,
        input,
        () -> {
          admissionLock();
          var old =
              s.one(
                  "SELECT to_jsonb(p)::text FROM ai_quota_policy p WHERE id=:id FOR UPDATE",
                  Map.of("id", id));
          version(old, "version", input.expectedVersion());
          s.db
              .sql(
                  "UPDATE ai_quota_policy SET enabled=:enabled,max_requests=:requests,max_tokens=:tokens,max_input_tokens=:input,max_output_tokens=:output,max_concurrent=:concurrent,spend_usd=:spend,version=version+1,effective_at=now() WHERE id=:id")
              .param("id", id)
              .param("enabled", input.enabled())
              .param("requests", input.maxRequests())
              .param("tokens", input.maxTokens())
              .param("input", input.maxInputTokens())
              .param("output", input.maxOutputTokens())
              .param("concurrent", input.maxConcurrent())
              .param("spend", input.spendUsd())
              .update();
          s.audit(
              jwt.getSubject(),
              "QUOTA_UPDATE",
              id,
              input.reason(),
              Map.of("before", old, "after", input));
          return Map.of("id", id, "version", input.expectedVersion() + 1);
        });
  }

  @PostMapping({"/ai/emergency-pause", "/ai/emergency-resume"})
  @PreAuthorize(BUDGET)
  Map<String, Object> pause(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input,
      jakarta.servlet.http.HttpServletRequest request) {
    boolean enable = request.getRequestURI().endsWith("resume");
    return s.command(
        jwt.getSubject(),
        key,
        "emergency:" + enable,
        input,
        () -> {
          admissionLock();
          UUID id = UUID.fromString("00000000-0000-0000-0000-000000000001");
          var old =
              s.one(
                  "SELECT to_jsonb(p)::text FROM ai_quota_policy p WHERE id=:id FOR UPDATE",
                  Map.of("id", id));
          version(old, "version", input.expectedVersion());
          s.db
              .sql(
                  "UPDATE ai_quota_policy SET enabled=:enabled,version=version+1,effective_at=now() WHERE id=:id")
              .param("enabled", enable)
              .param("id", id)
              .update();
          s.audit(
              jwt.getSubject(),
              enable ? "EMERGENCY_RESUME" : "EMERGENCY_PAUSE",
              id,
              input.reason(),
              Map.of("enabled", enable));
          return Map.of("id", id, "enabled", enable, "version", input.expectedVersion() + 1);
        });
  }

  record Rate(
      @NotBlank @Size(max = 120) String model,
      @NotNull @Pattern(regexp = "TEXT|EMBEDDING|SPEECH") String kind,
      @NotNull @DecimalMin("0") BigDecimal inputPerMillion,
      @NotNull @DecimalMin("0") BigDecimal cachedPerMillion,
      @NotNull @DecimalMin("0") BigDecimal outputPerMillion,
      @DecimalMin("0") BigDecimal audioPerSecond,
      @NotBlank @Size(max = 1000) String sourceRef,
      @NotBlank @Size(max = 2000) String reason) {}

  @PostMapping("/ai/rate-cards")
  @PreAuthorize(BUDGET)
  Map<String, Object> rate(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Rate input) {
    return s.command(
        jwt.getSubject(),
        key,
        "rate-card",
        input,
        () -> {
          if (input.kind().equals("SPEECH") && input.audioPerSecond() == null
              || !input.kind().equals("SPEECH") && input.audioPerSecond() != null)
            throw AiStore.error(
                422,
                "USAGE_UNIT_MISMATCH",
                "Speech rates require a reviewed per-second amount; token rates must not include audio units.");
          UUID id = UUID.randomUUID();
          s.db
              .sql(
                  "INSERT INTO ai_rate_card(id,model,kind,input_per_million,cached_per_million,output_per_million,audio_per_second,source_ref) VALUES(:id,:model,:kind,:input,:cached,:output,:audio,:source)")
              .param("id", id)
              .param("model", input.model())
              .param("kind", input.kind())
              .param("input", input.inputPerMillion())
              .param("cached", input.cachedPerMillion())
              .param("output", input.outputPerMillion())
              .param("audio", input.audioPerSecond())
              .param("source", input.sourceRef())
              .update();
          s.audit(
              jwt.getSubject(),
              "RATE_CARD_CREATE",
              id,
              input.reason(),
              Map.of("model", input.model(), "kind", input.kind()));
          return Map.of("id", id, "currency", "USD", "isEstimate", true);
        });
  }

  @GetMapping("/ai/reservations")
  @PreAuthorize(BUDGET)
  List<Map<String, Object>> reservations() {
    return s.rows(
        "SELECT (to_jsonb(r)-'owner_id')::text FROM ai_quota_reservation r WHERE state IN ('RESERVED','UNKNOWN') ORDER BY created_at LIMIT 100",
        Map.of());
  }

  record Reconcile(
      @NotNull @PositiveOrZero Long inputTokens,
      @NotNull @PositiveOrZero Long outputTokens,
      @NotBlank @Size(max = 1000) String evidenceRef,
      @NotBlank @Size(max = 2000) String reason) {}

  @PostMapping("/ai/reservations/{id}/reconcile")
  @PreAuthorize(BUDGET)
  Map<String, Object> reconcile(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Reconcile input) {
    return s.command(
        jwt.getSubject(),
        key,
        "reconcile:" + id,
        input,
        () -> {
          admissionLock();
          var row =
              s.one(
                  "SELECT to_jsonb(r)::text FROM ai_quota_reservation r WHERE id=:id FOR UPDATE",
                  Map.of("id", id));
          if (!row.get("state").equals("UNKNOWN")) throw conflict();
          long audio =
              s.db
                  .sql("SELECT count(*) FROM audio_reservation WHERE call_id=:id")
                  .param("id", id)
                  .query(Long.class)
                  .single();
          if (audio != 0)
            throw AiStore.error(
                422,
                "USAGE_UNIT_MISMATCH",
                "Reconcile this reservation using audio seconds, not token counts.");
          long total = Math.addExact(input.inputTokens(), input.outputTokens());
          s.db
              .sql(
                  "UPDATE ai_quota_reservation SET state='SETTLED',actual_tokens=:tokens WHERE id=:id")
              .param("tokens", total)
              .param("id", id)
              .update();
          s.db
              .sql(
                  "UPDATE ai_call_usage SET usage_quality='REPORTED',input_tokens=:input,output_tokens=:output WHERE call_id=:id")
              .param("input", input.inputTokens())
              .param("output", input.outputTokens())
              .param("id", id)
              .update();
          s.audit(
              jwt.getSubject(),
              "USAGE_RECONCILE",
              id,
              input.reason(),
              Map.of("evidenceRef", input.evidenceRef(), "tokens", total, "costStatus", "UNKNOWN"));
          return Map.of("id", id, "state", "SETTLED", "costStatus", "UNKNOWN");
        });
  }

  @GetMapping("/audit-events")
  @PreAuthorize(
      "hasAnyAuthority('PERM_AI_VIEWER','PERM_AI_OPERATOR','PERM_AI_BUDGET_MANAGER','PERM_SECURITY_ADMIN')")
  List<Map<String, Object>> audit() {
    return s.rows(
        "SELECT (to_jsonb(a)||jsonb_build_object('metadata',a.metadata-'before'-'after'-'key'))::text FROM admin_audit_event a ORDER BY created_at DESC LIMIT 100",
        Map.of());
  }

  private void admissionLock() {
    s.db.sql("SELECT pg_advisory_xact_lock(51005001)").query(Object.class).single();
  }

  private void version(Map<String, Object> row, String field, long expected) {
    if (((Number) row.get(field)).longValue() != expected) throw conflict();
  }

  private DomainProblem conflict() {
    return AiStore.error(
        409,
        "AI_JOB_STATE_CONFLICT",
        "This operation is not valid for the current version or state. Reload before deciding to retry.");
  }
}
