package com.bandup.profile.privacy;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class PrivacyController {
  private final PrivacyService privacy;

  PrivacyController(PrivacyService privacy) {
    this.privacy = privacy;
  }

  record Request(
      @NotNull @Pattern(regexp = "EXPORT|DELETE") String kind,
      @NotBlank @Size(max = 40) String confirmation) {}

  record Action(@PositiveOrZero long expectedVersion, @Size(min = 8, max = 1000) String reason) {}

  @GetMapping("/api/v1/profile/privacy/requests")
  @PreAuthorize("hasRole('LEARNER')")
  List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
    return privacy.list(jwt.getSubject());
  }

  @GetMapping("/api/v1/profile/privacy/requests/{id}")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return privacy.owned(jwt.getSubject(), id);
  }

  @PostMapping("/api/v1/profile/privacy/requests")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> create(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Request input) {
    return privacy.create(jwt, key, input.kind(), input.confirmation());
  }

  @PostMapping("/api/v1/profile/privacy/requests/{id}/cancel")
  @PreAuthorize("hasRole('LEARNER')")
  Map<String, Object> cancel(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return privacy.cancel(jwt, id, key, input.expectedVersion());
  }

  @GetMapping("/api/v1/admin/privacy/requests")
  @PreAuthorize("hasAuthority('PERM_SECURITY_ADMIN')")
  List<Map<String, Object>> pending() {
    return privacy.pending();
  }

  @PostMapping("/api/v1/admin/privacy/requests/{id}/approve")
  @PreAuthorize("hasAuthority('PERM_SECURITY_ADMIN')")
  Map<String, Object> approve(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Action input) {
    return privacy.approve(jwt, id, key, input.expectedVersion(), input.reason());
  }

  @GetMapping("/internal/profile/privacy/requests/{id}")
  Map<String, Object> binding(@PathVariable UUID id, @RequestParam UUID leaseId) {
    return privacy.binding(id, leaseId);
  }
}
