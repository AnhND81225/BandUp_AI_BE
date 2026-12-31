package com.bandup.aitutor.usage;

import com.bandup.aitutor.persistence.AiStore;
import com.bandup.aitutor.provider.AiProvider;
import java.math.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class UsageLedger {
  private final AiStore s;
  private final String provider;

  UsageLedger(AiStore s, @Value("${AI_PROVIDER:disabled}") String provider) {
    this.s = s;
    this.provider = provider.equals("auto") ? "openai" : provider;
  }

  public static String promptVersion(String feature) {
    return switch (feature) {
      case "COACH" -> "grounded-coach-v6.0";
      case "SPEAKING_AUDIO" -> "grounded-speaking-v1";
      case "CONTENT_GENERATION" -> "knowledge-draft-v1";
      default -> "grounded-writing-v1";
    };
  }

  public record Reservation(UUID id, int maxOutput) {}

  public Reservation reserve(
      UUID job,
      String owner,
      String feature,
      String model,
      int inputBound,
      int desiredOutput,
      String kind) {
    return reserveUnit(
        job, owner, feature, model, inputBound, desiredOutput, kind, 0, promptVersion(feature));
  }

  public Reservation reserveEvaluation(UUID id, String model, int bound, String prompt) {
    return reserveUnit(
        id, "system:content", "CONTENT_GENERATION", model, bound, 2048, "TEXT", 0, prompt);
  }

  public Reservation reserveDiagnostic(UUID job, String model, int inputBound) {
    return reserveUnit(
        job,
        "system:content",
        "CONTENT_GENERATION",
        model,
        inputBound,
        2048,
        "TEXT",
        0,
        "diagnostic-draft-v1");
  }

  public Reservation reserveAudio(UUID job, String owner, String model, double seconds) {
    return reserveUnit(
        job,
        owner,
        "SPEECH_TRANSCRIPTION",
        model,
        0,
        0,
        "SPEECH",
        seconds,
        promptVersion("SPEECH_TRANSCRIPTION"));
  }

  private Reservation reserveUnit(
      UUID job,
      String owner,
      String feature,
      String model,
      int inputBound,
      int desiredOutput,
      String kind,
      double audioSeconds,
      String prompt) {
    return s.tx.execute(status -> {
      s.db.sql("SELECT pg_advisory_xact_lock(51005001)").query(Object.class).single();
      String plan = owner.equals("system:content") ? "SYSTEM_INGEST" : "DEFAULT";
      var policies =
          s.rows(
              "SELECT to_jsonb(p)::text FROM ai_quota_policy p WHERE (scope='GLOBAL' AND scope_key='*') OR (scope='PLAN' AND scope_key=:plan) OR (scope='USER' AND scope_key=:owner) OR (scope='FEATURE' AND scope_key=:feature) ORDER BY id FOR UPDATE",
              Map.of("plan", plan, "owner", owner, "feature", feature));
      if (policies.stream().noneMatch(p -> p.get("scope").equals("GLOBAL"))
          || policies.stream().noneMatch(p -> p.get("scope").equals("PLAN")))
        throw AiStore.error(
            403,
            "AI_FEATURE_DISABLED",
            "AI access requires an approved policy. Your practice remains saved.");
      if (policies.stream().anyMatch(p -> !Boolean.TRUE.equals(p.get("enabled"))))
        throw AiStore.error(
            503,
            "AI_EMERGENCY_PAUSED",
            "AI requests are paused by policy. Continue manual practice and check later.");
      int maxOutput =
          policies.stream()
              .mapToInt(p -> ((Number) p.get("max_output_tokens")).intValue())
              .min()
              .orElseThrow();
      maxOutput = Math.min(maxOutput, desiredOutput);
      if (policies.stream()
          .anyMatch(p -> inputBound > ((Number) p.get("max_input_tokens")).intValue()))
        throw AiStore.error(
            422,
            "AI_INPUT_TOO_LARGE",
            "This context exceeds the approved input budget. Shorten the request; your draft is retained.");
      long reserved = (long) inputBound + maxOutput;
      var rates =
          s.rows(
              "SELECT to_jsonb(r)::text FROM ai_rate_card r WHERE model=:model AND kind=:kind AND effective_at<=now() ORDER BY effective_at DESC LIMIT 1",
              Map.of("model", model, "kind", kind));
      BigDecimal cost = null;
      UUID rateId = null;
      if (!rates.isEmpty()) {
        var rate = rates.getFirst();
        rateId = UUID.fromString(rate.get("id").toString());
        cost =
            kind.equals("SPEECH")
                ? decimal(rate, "audio_per_second")
                    .multiply(BigDecimal.valueOf(audioSeconds))
                    .setScale(8, RoundingMode.CEILING)
                : decimal(rate, "input_per_million")
                    .multiply(BigDecimal.valueOf(inputBound))
                    .add(
                        decimal(rate, "output_per_million").multiply(BigDecimal.valueOf(maxOutput)))
                    .divide(BigDecimal.valueOf(1000000), 8, RoundingMode.CEILING);
      }
      for (var policy : policies) {
        var usage =
            s.one(
                "SELECT jsonb_build_object('requests',count(*) FILTER(WHERE day_utc=(now() AT TIME ZONE 'UTC')::date),'tokens',coalesce(sum(CASE WHEN state='SETTLED' THEN actual_tokens ELSE reserved_tokens END) FILTER(WHERE day_utc=(now() AT TIME ZONE 'UTC')::date),0),'cost',coalesce(sum(CASE WHEN state='SETTLED' THEN actual_cost ELSE reserved_cost END) FILTER(WHERE day_utc=(now() AT TIME ZONE 'UTC')::date),0),'unknownCost',count(*) FILTER(WHERE (CASE WHEN state='SETTLED' THEN actual_cost ELSE reserved_cost END) IS NULL AND day_utc=(now() AT TIME ZONE 'UTC')::date),'concurrent',count(*) FILTER(WHERE state IN ('RESERVED','UNKNOWN')))::text FROM ai_quota_reservation WHERE state<>'RELEASED' AND (:scope='GLOBAL' OR (:scope='PLAN' AND plan=:key) OR (:scope='USER' AND owner_id=:key) OR (:scope='FEATURE' AND feature=:key))",
                Map.of("scope", policy.get("scope"), "key", policy.get("scope_key")));
        if (((Number) usage.get("requests")).longValue()
                >= ((Number) policy.get("max_requests")).longValue()
            || new java.math.BigDecimal(usage.get("tokens").toString())
                    .add(java.math.BigDecimal.valueOf(reserved))
                    .compareTo(new java.math.BigDecimal(policy.get("max_tokens").toString()))
                > 0)
          throw AiStore.error(
              429,
              "AI_DAILY_QUOTA_EXCEEDED",
              "The approved daily AI quota is exhausted. Your work remains saved; retry after the UTC daily reset or contact support.");
        if (((Number) usage.get("concurrent")).intValue()
            >= ((Number) policy.get("max_concurrent")).intValue())
          throw AiStore.error(
              429,
              "AI_CONCURRENCY_LIMIT",
              "The approved AI concurrency limit is reached. Check existing jobs before retrying.");
        if (policy.get("spend_usd") != null
            && (cost == null
                || ((Number) usage.get("unknownCost")).longValue() > 0
                || decimal(usage, "cost").add(cost).compareTo(decimal(policy, "spend_usd")) > 0))
          throw AiStore.error(
              429,
              "AI_SPEND_LIMIT",
              "The cost budget cannot admit this request. A reviewed rate card and available budget are required.");
      }
      UUID id = UUID.randomUUID();
      String ids =
          "{"
              + policies.stream()
                  .map(p -> p.get("id").toString())
                  .collect(java.util.stream.Collectors.joining(","))
              + "}";
      s.db
          .sql(
              "INSERT INTO ai_quota_reservation(id,logical_job_id,owner_id,plan,feature,model,policy_ids,reserved_tokens,reserved_cost,rate_card_id,state) VALUES(:id,:job,:owner,:plan,:feature,:model,CAST(:policies AS uuid[]),:tokens,:cost,:rate,'RESERVED')")
          .param("id", id)
          .param("job", job)
          .param("owner", owner)
          .param("plan", plan)
          .param("feature", feature)
          .param("model", model)
          .param("policies", ids)
          .param("tokens", reserved)
          .param("cost", cost)
          .param("rate", rateId)
          .update();
      s.db
          .sql(
              "INSERT INTO ai_call_usage(call_id,logical_job_id,owner_id,feature,model,provider,prompt_version,status,usage_quality,rate_card_id) VALUES(:id,:job,:owner,:feature,:model,:provider,:prompt,'STARTED','UNKNOWN',:rate)")
          .param("id", id)
          .param("job", job)
          .param("owner", owner)
          .param("feature", feature)
          .param("model", model)
          .param("provider", provider)
          .param("prompt", kind.equals("EMBEDDING") ? "embedding-v1" : prompt)
          .param("rate", rateId)
          .update();
      return new Reservation(id, maxOutput);
    });
  }

  public void settle(UUID id, AiProvider.Usage usage, String status, long latency) {
    s.tx.executeWithoutResult(tx -> {
      s.db.sql("SELECT pg_advisory_xact_lock(51005001)").query(Object.class).single();
      var row =
          s.one(
              "SELECT to_jsonb(r)::text FROM ai_quota_reservation r WHERE id=:id FOR UPDATE",
              Map.of("id", id));
      if (!row.get("state").equals("RESERVED")) return;
      boolean known =
          usage != null
              && usage.input() != null
              && usage.output() != null
              && usage.input() >= 0
              && usage.output() >= 0;
      BigDecimal cost = null;
      if (known && row.get("rate_card_id") != null) {
        var rate =
            s.one(
                "SELECT to_jsonb(r)::text FROM ai_rate_card r WHERE id=:id",
                Map.of("id", UUID.fromString(row.get("rate_card_id").toString())));
        long cached =
            usage.cached() == null ? 0 : Math.min(usage.input(), Math.max(0, usage.cached()));
        cost =
            decimal(rate, "input_per_million")
                .multiply(BigDecimal.valueOf(usage.input() - cached))
                .add(decimal(rate, "cached_per_million").multiply(BigDecimal.valueOf(cached)))
                .add(
                    decimal(rate, "output_per_million")
                        .multiply(BigDecimal.valueOf(usage.output())))
                .divide(BigDecimal.valueOf(1000000), 8, RoundingMode.HALF_UP);
      }
      s.db
          .sql(
              "UPDATE ai_quota_reservation SET state=:state,actual_tokens=:tokens,actual_cost=:cost WHERE id=:id")
          .param("state", known ? "SETTLED" : "UNKNOWN")
          .param("tokens", known ? usage.input() + usage.output() : null)
          .param("cost", cost)
          .param("id", id)
          .update();
      s.db
          .sql(
              "UPDATE ai_call_usage SET status=:status,usage_quality=:quality,provider_response_id=:request,resolved_model=:resolved,input_tokens=:input,output_tokens=:output,cached_input_tokens=:cached,reasoning_tokens=:reasoning,estimated_cost=:cost,finished_at=now(),latency_ms=:latency WHERE call_id=:id")
          .param("status", status)
          .param("quality", known ? (usage.simulated() ? "SIMULATED" : "REPORTED") : "UNKNOWN")
          .param("request", usage == null ? null : usage.responseId())
          .param("resolved", usage == null ? null : usage.resolvedModel())
          .param("input", known ? usage.input() : null)
          .param("output", known ? usage.output() : null)
          .param("cached", known ? usage.cached() : null)
          .param("reasoning", known ? usage.reasoning() : null)
          .param("cost", cost)
          .param("latency", latency)
          .param("id", id)
          .update();
    });
  }

  public static BigDecimal decimal(Map<String, Object> row, String key) {
    return new BigDecimal(row.get(key).toString());
  }
}
