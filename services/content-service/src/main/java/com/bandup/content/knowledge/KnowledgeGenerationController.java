package com.bandup.content.knowledge;

import com.bandup.content.curation.dto.ContentRequests;
import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class KnowledgeGenerationController {
  private final KnowledgeGeneration service;

  KnowledgeGenerationController(KnowledgeGeneration service) {
    this.service = service;
  }

  @PostMapping("/api/v1/admin/content/knowledge/generations")
  @PreAuthorize(ContentPermissions.AUTHOR)
  ResponseEntity<Map<String, Object>> create(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody KnowledgeGeneration.Request input) {
    return ResponseEntity.accepted().body(service.enqueue(actor, key, input));
  }

  @GetMapping("/api/v1/admin/content/knowledge/generations")
  @PreAuthorize(ContentPermissions.EDITORS)
  List<Map<String, Object>> jobs(@AuthenticationPrincipal Jwt actor) {
    return service.list(actor);
  }

  @PostMapping("/api/v1/admin/content/knowledge/generations/{id}/retry")
  @PreAuthorize(ContentPermissions.AUTHOR)
  ResponseEntity<Map<String, Object>> retry(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentRequests.Command input) {
    return ResponseEntity.accepted().body(service.retry(actor, id, key, input));
  }
}
