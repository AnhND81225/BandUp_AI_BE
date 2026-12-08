package com.bandup.practice.speaking;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class VoiceController {
  private final VoiceService voice;

  VoiceController(VoiceService voice) {
    this.voice = voice;
  }

  record Start(
      UUID contextAttemptId, @Size(max = 500) String topic, @Size(max = 80) String skillId) {}

  record Confirm(
      @NotNull UUID mediaId,
      @Min(0) long expectedVersion,
      @NotBlank @Size(max = 5000) String transcript) {}

  record Freeze(
      @Min(0) long expectedVersion, @NotNull @Pattern(regexp = "FOLLOW_UP|FINAL") String phase) {}

  @PostMapping("/api/v1/practice/speaking/voice-sessions")
  Map<String, Object> start(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Start input) {
    return voice.start(jwt, key, input.contextAttemptId(), input.topic(), input.skillId());
  }

  @GetMapping("/api/v1/practice/speaking/voice-sessions")
  List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
    return voice.list(jwt.getSubject());
  }

  @GetMapping("/api/v1/practice/speaking/voice-sessions/{id}")
  Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return voice.get(jwt.getSubject(), id);
  }

  @PostMapping("/api/v1/practice/speaking/voice-sessions/{id}/turns")
  Map<String, Object> confirm(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Confirm input) {
    return voice.confirm(
        jwt, id, key, input.mediaId(), input.expectedVersion(), input.transcript());
  }

  @PostMapping("/api/v1/practice/speaking/voice-sessions/{id}/snapshots")
  Map<String, Object> freeze(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Freeze input) {
    return voice.freeze(jwt.getSubject(), id, key, input.expectedVersion(), input.phase());
  }

  @GetMapping("/internal/practice/voice-snapshots/{id}")
  Map<String, Object> snapshot(@PathVariable UUID id, @RequestParam String ownerId) {
    return voice.snapshot(ownerId, id);
  }
}
