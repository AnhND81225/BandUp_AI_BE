package com.bandup.content;

import static com.bandup.content.BankService.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class BankController {
  private final BankService service;

  BankController(BankService service) {
    this.service = service;
  }

  @PostMapping("/api/v1/admin/content/bank")
  @PreAuthorize(ContentService.AUTHOR)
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
}
