package com.bandup.content.knowledge;

import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@PreAuthorize(ContentPermissions.PUBLISHER)
class KnowledgeUploadController {
  private final KnowledgeUploads uploads;

  KnowledgeUploadController(KnowledgeUploads uploads) {
    this.uploads = uploads;
  }

  @PostMapping("/api/v1/admin/content/knowledge/uploads")
  ResponseEntity<Map<String, Object>> upload(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody KnowledgeUploads.Upload input) {
    return ResponseEntity.accepted()
        .cacheControl(CacheControl.noStore())
        .body(uploads.upload(actor, key, input));
  }

  @GetMapping("/api/v1/admin/content/knowledge/uploads")
  ResponseEntity<List<Map<String, Object>>> list() {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(uploads.list());
  }
}
