package com.bandup.content.bank;

import static com.bandup.content.bank.BankService.*;

import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
public class BankController {
  private final BankService service;

  BankController(BankService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/admin/content/bank/coverage")
  @PreAuthorize(ContentPermissions.EDITORS)
  List<Map<String, Object>> coverage(
      @RequestParam @Pattern(regexp = "Academic|General Training") String track) {
    return service.coverage(track);
  }

  @GetMapping("/api/v1/admin/content/bank/evidence")
  @PreAuthorize(ContentPermissions.AUTHOR)
  org.springframework.http.ResponseEntity<List<Map<String, Object>>> evidence(
      @RequestParam UUID sourceId, @RequestParam String track, @RequestParam String skill) {
    return org.springframework.http.ResponseEntity.ok()
        .cacheControl(org.springframework.http.CacheControl.noStore())
        .body(service.evidence(sourceId, track, skill));
  }

  @GetMapping("/api/v1/admin/content/bank/proposals/{id}")
  @PreAuthorize(ContentPermissions.AUTHOR)
  org.springframework.http.ResponseEntity<Map<String, Object>> proposal(
      @AuthenticationPrincipal Jwt actor, @PathVariable UUID id) {
    return org.springframework.http.ResponseEntity.ok()
        .cacheControl(org.springframework.http.CacheControl.noStore())
        .body(service.proposal(actor, id));
  }

  @PostMapping("/api/v1/admin/content/bank")
  @PreAuthorize(ContentPermissions.AUTHOR)
  @Transactional
  Map<String, Object> draft(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Bank input) {
    return service.draft(jwt, key, input);
  }

  @GetMapping("/internal/content/bank/{version}/key")
  Map<String, Object> key(@PathVariable UUID version) {
    return service.key(version);
  }

  @GetMapping("/internal/content/plan-bank")
  Map<String, Object> bank(@RequestParam String track) {
    return service.bank(track);
  }

  @PostMapping("/internal/content/reading-availability")
  Map<String, Boolean> availability(@RequestBody List<UUID> versions) {
    return service.availability(versions);
  }

  @GetMapping("/api/v1/content/grammar")
  List<Map<String, Object>> grammar(@RequestParam String track) {
    return service.grammar(track);
  }

  @GetMapping(value = "/api/v1/admin/content/grammar/templates", produces = "application/json")
  @PreAuthorize(ContentPermissions.AUTHOR)
  org.springframework.core.io.Resource templates() {
    return new org.springframework.core.io.ClassPathResource("grammar-drafts.json");
  }

  @GetMapping(value = "/api/v1/admin/content/bank/templates", produces = "application/json")
  @PreAuthorize(ContentPermissions.AUTHOR)
  org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> skillTemplates() {
    return org.springframework.http.ResponseEntity.ok()
        .cacheControl(org.springframework.http.CacheControl.noStore())
        .body(new org.springframework.core.io.ClassPathResource("skill-bank-drafts.json"));
  }
}
