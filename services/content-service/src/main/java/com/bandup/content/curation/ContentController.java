package com.bandup.content.curation;

import static com.bandup.content.curation.dto.ContentRequests.*;
import static com.bandup.content.security.ContentPermissions.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class ContentController {
  private final ContentService service;
  private final PublishedCatalog catalog;

  ContentController(ContentService service, PublishedCatalog catalog) {
    this.service = service;
    this.catalog = catalog;
  }

  @GetMapping("/api/v1/content/skills")
  List<Map<String, Object>> skills() {
    return catalog.skills();
  }

  @GetMapping("/api/v1/content/items")
  Map<String, Object> catalog(
      @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) UUID cursor,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String difficulty,
      @RequestParam(defaultValue = "false") boolean includeLevels,
      @RequestParam(required = false) String skill,
      @RequestParam(required = false) String type,
      @RequestParam(defaultValue = "Academic") String track) {
    return catalog.catalog(limit, cursor, skill, type, track, q, difficulty, includeLevels);
  }

  @GetMapping(value = "/api/v1/content/items/{id}/audio", produces = "audio/wav")
  org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> audio(
      @PathVariable UUID id, @RequestParam UUID versionId) {
    return org.springframework.http.ResponseEntity.ok()
        .cacheControl(org.springframework.http.CacheControl.noStore())
        .body(new org.springframework.core.io.ByteArrayResource(catalog.audio(id, versionId)));
  }

  @GetMapping("/api/v1/content/items/{id}")
  Map<String, Object> item(@PathVariable UUID id, @RequestParam(required = false) UUID versionId) {
    return catalog.item(id, versionId);
  }

  @GetMapping("/api/v1/admin/content/knowledge/sources")
  @PreAuthorize(EDITORS)
  List<Map<String, Object>> sources() {
    return service.sources();
  }

  @PostMapping("/api/v1/admin/content/knowledge/sources")
  @PreAuthorize(AUTHOR)
  Map<String, Object> source(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody SourceInput input) {
    return service.source(jwt, key, input);
  }

  @PostMapping("/api/v1/admin/content/knowledge/sources/{id}/review")
  @PreAuthorize(REVIEWER)
  Map<String, Object> sourceReview(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Decision input) {
    return service.sourceReview(jwt, id, key, input);
  }

  @PostMapping("/api/v1/admin/content/items")
  @PreAuthorize(AUTHOR)
  Map<String, Object> draft(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Draft input) {
    return service.draft(jwt, key, input);
  }

  @GetMapping("/api/v1/admin/content/items")
  @PreAuthorize(EDITORS)
  List<Map<String, Object>> drafts(@AuthenticationPrincipal Jwt jwt) {
    return service.drafts(jwt);
  }

  @GetMapping("/api/v1/admin/content/items/{id}/versions/{versionId}")
  @PreAuthorize(EDITORS)
  Map<String, Object> draftDetail(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID versionId) {
    return service.draftDetail(jwt, id, versionId);
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/submit")
  @PreAuthorize(AUTHOR)
  Map<String, Object> submit(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return service.submit(jwt, id, versionId, key, input);
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/review")
  @PreAuthorize(REVIEWER)
  Map<String, Object> review(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Decision input) {
    return service.review(jwt, id, versionId, key, input);
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/publish")
  @PreAuthorize(PUBLISHER)
  Map<String, Object> publish(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return service.publish(jwt, id, versionId, key, input);
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/retire")
  @PreAuthorize(PUBLISHER)
  Map<String, Object> retire(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return service.retire(jwt, id, versionId, key, input);
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents")
  @PreAuthorize(AUTHOR)
  Map<String, Object> knowledge(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Knowledge input) {
    return service.knowledge(jwt, key, input);
  }

  @GetMapping("/api/v1/admin/content/knowledge/documents")
  @PreAuthorize(EDITORS)
  List<Map<String, Object>> knowledgeList(@AuthenticationPrincipal Jwt jwt) {
    return service.knowledgeList(jwt);
  }

  @GetMapping(
      value = "/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/markdown",
      produces = "text/markdown")
  @PreAuthorize(EDITORS)
  String markdown(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID versionId) {
    return service.markdown(jwt, id, versionId);
  }

  @GetMapping("/api/v1/admin/content/knowledge/documents/{id}")
  @PreAuthorize(EDITORS)
  Map<String, Object> knowledgeDetail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return service.knowledgeDetail(jwt, id);
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/submit")
  @PreAuthorize(AUTHOR)
  Map<String, Object> knowledgeSubmit(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return service.knowledgeSubmit(jwt, id, versionId, key, input);
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/review")
  @PreAuthorize(REVIEWER)
  Map<String, Object> knowledgeReview(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Decision input) {
    return service.knowledgeReview(jwt, id, versionId, key, input);
  }

  @GetMapping("/api/v1/admin/content/audit")
  @PreAuthorize(PUBLISHER)
  List<Map<String, Object>> audit() {
    return service.audit();
  }
}
