package com.bandup.content;

import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class KnowledgeGenerationController {
  private final KnowledgeGeneration service;

  KnowledgeGenerationController(KnowledgeGeneration service) {
    this.service = service;
  }

  @PostMapping("/api/v1/admin/content/knowledge/generations")
  @PreAuthorize(ContentService.AUTHOR)
  ResponseEntity<Map<String, Object>> create(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody KnowledgeGeneration.Request input) {
    return ResponseEntity.accepted().body(service.enqueue(actor, key, input));
  }

  @GetMapping("/api/v1/admin/content/knowledge/generations")
  @PreAuthorize(ContentService.EDITORS)
  List<Map<String, Object>> jobs(@AuthenticationPrincipal Jwt actor) {
    return service.list(actor);
  }

  @PostMapping("/api/v1/admin/content/knowledge/generations/{id}/retry")
  @PreAuthorize(ContentService.AUTHOR)
  ResponseEntity<Map<String, Object>> retry(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentService.Command input) {
    return ResponseEntity.accepted().body(service.retry(actor, id, key, input));
  }
}
