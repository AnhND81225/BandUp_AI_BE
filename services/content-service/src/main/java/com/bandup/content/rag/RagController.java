package com.bandup.content.rag;

import static com.bandup.content.rag.RagService.*;

import com.bandup.content.curation.dto.ContentRequests;
import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
public class RagController {
  private final RagService service;

  RagController(RagService service) {
    this.service = service;
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/index")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  @Transactional
  ResponseEntity<Map<String, Object>> index(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentRequests.Command input) {
    return service.index(jwt, id, versionId, key, input);
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/publish")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  @Transactional
  Map<String, Object> publish(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentRequests.Command input) {
    return service.publish(jwt, id, versionId, key, input);
  }

  @PostMapping("/api/v1/admin/content/knowledge/sources/{id}/revoke")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  @Transactional
  Map<String, Object> revoke(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentRequests.Command input) {
    return service.revoke(jwt, id, key, input);
  }

  @GetMapping("/api/v1/admin/content/knowledge/ingestion-jobs")
  @PreAuthorize("hasAnyAuthority('PERM_KNOWLEDGE_PUBLISHER','PERM_AI_OPERATOR')")
  List<Map<String, Object>> jobs() {
    return service.jobs();
  }

  @PostMapping("/api/v1/admin/content/knowledge/ingestion-jobs/{id}/retry")
  @PreAuthorize("hasAnyAuthority('PERM_KNOWLEDGE_PUBLISHER','PERM_AI_OPERATOR')")
  @Transactional
  ResponseEntity<Map<String, Object>> retry(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentRequests.Command input) {
    return service.retry(jwt, id, key, input);
  }

  @GetMapping("/internal/content/items/{id}")
  Map<String, Object> exact(@PathVariable UUID id, @RequestParam UUID versionId) {
    return service.exact(id, versionId);
  }

  @PostMapping("/internal/content/retrieval")
  Map<String, Object> retrieve(@Valid @RequestBody Query query) {
    return service.retrieve(query);
  }

  @PostMapping("/internal/content/retrieval/verify")
  Map<String, Object> verify(@Valid @RequestBody Verification request) {
    return service.verify(request);
  }

  @PostMapping("/internal/content/retrieval/verify-batch")
  Map<String, Object> batch(@Valid @RequestBody Batch input) {
    return service.batch(input);
  }
}
