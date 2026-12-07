package com.bandup.aitutor.incident;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class IncidentController {
  private final IncidentService incidents;

  IncidentController(IncidentService incidents) {
    this.incidents = incidents;
  }

  record Action(
      @PositiveOrZero long expectedVersion, @NotBlank @Size(min = 8, max = 1000) String reason) {}

  @PostMapping("/internal/ai/incidents")
  Map<String, Object> signal(@RequestBody IncidentService.Signal signal) {
    return incidents.signal(signal);
  }

  @GetMapping("/api/v1/admin/incidents")
  @PreAuthorize("hasAnyAuthority('PERM_AI_VIEWER','PERM_AI_OPERATOR')")
  Map<String, Object> list(
      @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) UUID cursor,
      @RequestParam(required = false) String state) {
    return incidents.list(limit, cursor, state);
  }

  @PostMapping("/api/v1/admin/incidents/{id}/acknowledge")
  @PreAuthorize("hasAuthority('PERM_AI_OPERATOR')")
  Map<String, Object> acknowledge(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return incidents.transition(
        jwt.getSubject(), id, key, input.expectedVersion(), input.reason(), "ACKNOWLEDGED");
  }

  @PostMapping("/api/v1/admin/incidents/{id}/resolve")
  @PreAuthorize("hasAuthority('PERM_AI_OPERATOR')")
  Map<String, Object> resolve(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return incidents.transition(
        jwt.getSubject(), id, key, input.expectedVersion(), input.reason(), "RESOLVED");
  }
}
