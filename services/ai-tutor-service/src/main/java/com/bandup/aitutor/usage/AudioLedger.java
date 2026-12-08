package com.bandup.aitutor.usage;

import com.bandup.aitutor.persistence.AiStore;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Audio seconds are a separate unit; existing global admission/pauses/concurrency still apply. */
@Component
public class AudioLedger {
  private final AiStore s;
  private final UsageLedger common;
  private final int userSeconds, globalSeconds;

  AudioLedger(
      AiStore s,
      UsageLedger common,
      @Value("${SPEECH_USER_SECONDS_PER_DAY:900}") int userSeconds,
      @Value("${SPEECH_GLOBAL_SECONDS_PER_DAY:7200}") int globalSeconds) {
    if (userSeconds < 1 || globalSeconds < 1)
      throw new IllegalStateException("Speech limits must be positive");
    this.s = s;
    this.common = common;
    this.userSeconds = userSeconds;
    this.globalSeconds = globalSeconds;
  }

  public UUID reserve(UUID job, String owner, String model, double duration) {
    if (!Double.isFinite(duration) || duration < 1 || duration > 180)
      throw AiStore.error(
          422, "MEDIA_DURATION_INVALID", "Audio duration exceeds the supported bounds.");
    return s.tx.execute(status -> {
      s.db.sql("SELECT pg_advisory_xact_lock(51005001)").query(Object.class).single();
      // Deepgram duration may round by up to1s; reserve the parser's upper bound.
      double seconds = Math.min(180.5, Math.ceil(duration + 1));
      var usage =
          s.one(
              "SELECT jsonb_build_object('global',COALESCE(sum(CASE WHEN q.state='SETTLED' THEN a.actual_seconds ELSE a.reserved_seconds END),0),'owner',COALESCE(sum(CASE WHEN q.state='SETTLED' THEN a.actual_seconds ELSE a.reserved_seconds END) FILTER(WHERE q.owner_id=:owner),0))::text FROM audio_reservation a JOIN ai_quota_reservation q ON q.id=a.call_id WHERE q.day_utc=(now() AT TIME ZONE 'UTC')::date AND q.state<>'RELEASED'",
              Map.of("owner", owner));
      if (((Number) usage.get("global")).doubleValue() + seconds > globalSeconds
          || ((Number) usage.get("owner")).doubleValue() + seconds > userSeconds)
        throw AiStore.error(
            429,
            "SPEECH_DAILY_QUOTA_EXCEEDED",
            "The daily audio-seconds budget is exhausted. The recording remains saved.");
      UUID id = common.reserveAudio(job, owner, model, seconds).id();
      s.db
          .sql("INSERT INTO audio_reservation(call_id,reserved_seconds) VALUES(:id,:seconds)")
          .param("id", id)
          .param("seconds", seconds)
          .update();
      s.db
          .sql(
              "UPDATE ai_call_usage SET provider='deepgram',billing_unit='SECONDS',prompt_version='recorded-speech-v1' WHERE call_id=:id")
          .param("id", id)
          .update();
      return id;
    });
  }

  public void settle(
      UUID id,
      Double seconds,
      String request,
      String resolved,
      boolean simulated,
      String state,
      long latency,
      boolean rejected) {
    s.tx.executeWithoutResult(status -> {
      s.db.sql("SELECT pg_advisory_xact_lock(51005001)").query(Object.class).single();
      var row =
          s.one(
              "SELECT to_jsonb(q)::text FROM ai_quota_reservation q WHERE id=:id FOR UPDATE",
              Map.of("id", id));
      if (!Set.of("RESERVED", "UNKNOWN").contains(row.get("state"))) return;
      boolean known =
          seconds != null && Double.isFinite(seconds) && seconds >= 0 && seconds <= 180.5;
      java.math.BigDecimal cost = null;
      if (known && row.get("rate_card_id") != null) {
        var rate =
            s.one(
                "SELECT to_jsonb(r)::text FROM ai_rate_card r WHERE id=:id",
                Map.of("id", UUID.fromString(row.get("rate_card_id").toString())));
        cost =
            UsageLedger.decimal(rate, "audio_per_second")
                .multiply(java.math.BigDecimal.valueOf(seconds))
                .setScale(8, java.math.RoundingMode.HALF_UP);
      }
      s.db
          .sql("UPDATE audio_reservation SET actual_seconds=:seconds WHERE call_id=:id")
          .param("id", id)
          .param("seconds", known ? seconds : null, java.sql.Types.NUMERIC)
          .update();
      s.db
          .sql(
              "UPDATE ai_quota_reservation SET state=:state,actual_tokens=:tokens,actual_cost=:cost WHERE id=:id")
          .param("id", id)
          .param("state", rejected ? "RELEASED" : known ? "SETTLED" : "UNKNOWN")
          .param("cost", cost)
          .param("tokens", known ? 0 : null, java.sql.Types.BIGINT)
          .update();
      s.db
          .sql(
              "UPDATE ai_call_usage SET provider=:provider,status=:state,usage_quality=:quality,provider_response_id=:request,resolved_model=:model,audio_seconds=:seconds,estimated_cost=:cost,finished_at=now(),latency_ms=:latency WHERE call_id=:id")
          .param("id", id)
          .param("provider", simulated ? "fake" : "deepgram")
          .param("state", state)
          .param("quality", known ? (simulated ? "SIMULATED" : "REPORTED") : "UNKNOWN")
          .param("cost", cost)
          .param("request", request)
          .param("model", resolved)
          .param("seconds", known ? seconds : null, java.sql.Types.NUMERIC)
          .param("latency", latency)
          .update();
      // No price is guessed; absent reviewed rate cards remain unknown cost.
    });
  }
}
