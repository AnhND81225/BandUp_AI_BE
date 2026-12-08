package com.bandup.aitutor.usage;

import com.bandup.aitutor.persistence.AiStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class AudioReconciliationController {
  private final AiStore s;

  AudioReconciliationController(AiStore s) {
    this.s = s;
  }

  record Reconcile(
      @DecimalMin("0") @DecimalMax("180.5") double audioSeconds,
      @NotBlank @Size(max = 1000) String evidenceRef,
      @NotBlank @Size(max = 2000) String reason) {}

  @PostMapping("/api/v1/admin/ai/reservations/{id}/reconcile-audio")
  @PreAuthorize("hasAuthority('PERM_AI_BUDGET_MANAGER')")
  Map<String, Object> reconcile(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Reconcile input) {
    if (!Double.isFinite(input.audioSeconds()))
      throw AiStore.error(422, "VALIDATION_FAILED", "Use finite audio seconds.");
    return s.command(
        jwt.getSubject(),
        key,
        "audio-reconcile:" + id,
        input,
        () -> {
          s.db.sql("SELECT pg_advisory_xact_lock(51005001)").query(Object.class).single();
          var row =
              s.one(
                  "SELECT to_jsonb(q)::text FROM ai_quota_reservation q JOIN audio_reservation a ON a.call_id=q.id WHERE q.id=:id FOR UPDATE OF q",
                  Map.of("id", id));
          if (!row.get("state").equals("UNKNOWN"))
            throw AiStore.error(
                409,
                "AI_JOB_STATE_CONFLICT",
                "Only an unknown audio reservation can be reconciled.");
          s.db
              .sql("UPDATE audio_reservation SET actual_seconds=:seconds WHERE call_id=:id")
              .param("id", id)
              .param("seconds", input.audioSeconds())
              .update();
          s.db
              .sql("UPDATE ai_quota_reservation SET state='SETTLED',actual_tokens=0 WHERE id=:id")
              .param("id", id)
              .update();
          s.db
              .sql(
                  "UPDATE ai_call_usage SET audio_seconds=:seconds,usage_quality='REPORTED' WHERE call_id=:id")
              .param("id", id)
              .param("seconds", input.audioSeconds())
              .update();
          s.audit(
              jwt.getSubject(),
              "AUDIO_USAGE_RECONCILE",
              id,
              input.reason(),
              Map.of(
                  "evidenceRef",
                  input.evidenceRef(),
                  "audioSeconds",
                  input.audioSeconds(),
                  "costStatus",
                  "UNKNOWN"));
          return Map.of(
              "id", id, "state", "SETTLED", "billingUnit", "SECONDS", "costStatus", "UNKNOWN");
        });
  }
}
