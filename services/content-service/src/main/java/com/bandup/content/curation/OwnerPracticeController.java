package com.bandup.content.curation;

import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/content/practice")
@PreAuthorize(ContentPermissions.OWNER)
class OwnerPracticeController {
  private final OwnerPractice practice;

  OwnerPracticeController(OwnerPractice practice) {
    this.practice = practice;
  }

  @PostMapping("/imports")
  Map<String, Object> importDrafts(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody OwnerPractice.Import input) {
    return practice.importDrafts(actor, key, input);
  }

  @PostMapping("/items/{id}/versions/{versionId}/publish")
  Map<String, Object> publish(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody OwnerPractice.Publication input) {
    return practice.publish(actor, id, versionId, key, input);
  }
}
