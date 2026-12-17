package com.bandup.content.bank;

import static com.bandup.content.security.ContentPermissions.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class ExamBlueprintController {
  private final ExamBlueprints bank;

  ExamBlueprintController(ExamBlueprints bank) {
    this.bank = bank;
  }

  record Pair(
      @NotBlank @Size(max = 160) String title,
      @NotNull UUID listening,
      @NotNull UUID reading,
      UUID writing,
      UUID discussion,
      @NotBlank @Size(max = 1000) String evidence) {}

  @GetMapping("/content/exams")
  List<Map<String, Object>> available(@RequestParam String track) {
    return bank.list(track);
  }

  @GetMapping("/admin/content/exams")
  @PreAuthorize(EDITORS)
  List<Map<String, Object>> admin() {
    return bank.list(null);
  }

  @PostMapping("/admin/content/exams/review")
  @PreAuthorize(REVIEWER)
  Map<String, Object> review(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Pair pair) {
    return bank.review(jwt, key, pair);
  }

  @PostMapping("/admin/content/exams/{id}/{action:publish|retire}")
  @PreAuthorize(PUBLISHER)
  Map<String, Object> change(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @PathVariable UUID id,
      @PathVariable String action) {
    return bank.change(jwt, key, id, action);
  }
}
