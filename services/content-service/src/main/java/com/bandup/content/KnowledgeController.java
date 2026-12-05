package com.bandup.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class KnowledgeController {
  private final KnowledgeLibrary library;

  KnowledgeController(KnowledgeLibrary library) {
    this.library = library;
  }

  record Import(
      @NotNull @Valid KnowledgeDrafts.Metadata metadata,
      @NotNull @Pattern(regexp = "txt|md|pdf") String format,
      @NotBlank @Size(max = 6990510) String base64) {}

  @PostMapping("/api/v1/admin/content/knowledge/imports")
  @PreAuthorize(ContentService.AUTHOR)
  Map<String, Object> importFile(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Import input) {
    return library.importFile(actor, key, input);
  }

  @GetMapping("/api/v1/content/knowledge")
  Map<String, Object> list(
      @RequestParam(defaultValue = "Academic") String track,
      @RequestParam(required = false) String skill,
      @RequestParam(required = false) String query,
      @RequestParam(required = false) UUID cursor,
      @RequestParam(defaultValue = "20") int limit) {
    return library.list(track, skill, query, cursor, limit);
  }

  @GetMapping("/api/v1/content/knowledge/{id}")
  Map<String, Object> detail(@PathVariable UUID id) {
    return library.detail(id);
  }
}
