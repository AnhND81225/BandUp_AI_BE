package com.bandup.aitutor.speaking;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class SpeechController {
  private final SpeechJobs jobs;

  SpeechController(SpeechJobs jobs) {
    this.jobs = jobs;
  }

  record Create(@NotNull UUID mediaId) {}

  record Retry(@Min(0) long expectedVersion) {}

  @GetMapping("/api/v1/ai/speech/capabilities")
  Map<String, Object> capabilities() {
    return jobs.capabilities();
  }

  @PostMapping("/api/v1/ai/speech/jobs")
  ResponseEntity<Map<String, Object>> create(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Create input) {
    return ResponseEntity.accepted().body(jobs.create(jwt.getSubject(), input.mediaId()));
  }

  @GetMapping("/api/v1/ai/speech/jobs/{id}")
  Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return jobs.get(jwt.getSubject(), id);
  }

  @PostMapping("/api/v1/ai/speech/jobs/{id}/retry")
  Map<String, Object> retry(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Retry input) {
    return jobs.retry(jwt.getSubject(), id, key, input.expectedVersion());
  }

  @DeleteMapping("/api/v1/ai/speaking/media/{id}")
  ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    jobs.delete(jwt.getSubject(), id);
    return ResponseEntity.noContent().build();
  }
}
