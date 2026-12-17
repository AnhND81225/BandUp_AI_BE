package com.bandup.practice.attempt;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/practice/exams")
@PreAuthorize("hasRole('LEARNER')")
class ExamController {
  private final TimedExams exams;

  ExamController(TimedExams exams) {
    this.exams = exams;
  }

  record Start(
      @NotNull UUID blueprintId,
      @NotNull @Pattern(regexp = "Academic|General Training") String track) {}

  record Answers(
      @NotNull @PositiveOrZero Long expectedRevision,
      @NotNull @Size(max = 30)
          Map<@Pattern(regexp = "[a-zA-Z0-9_-]{1,40}") String, @NotNull @Min(0) @Max(5) Integer>
              answers,
      @Size(max = 10000) String writing,
      UUID mediaId) {}

  @GetMapping
  List<?> history(@AuthenticationPrincipal Jwt jwt) {
    return exams.history(jwt.getSubject());
  }

  @PostMapping
  Object start(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Start request) {
    return exams.start(jwt, key, request);
  }

  @GetMapping("/{id}")
  Object resume(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return exams.resume(jwt, id);
  }

  @PatchMapping("/{id}/sections/{section}")
  Object save(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable int section,
      @Valid @RequestBody Answers request) {
    return exams.answer(jwt, id, section, request, null);
  }

  @PostMapping("/{id}/sections/{section}/submit")
  Object submit(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable int section,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Answers request) {
    return exams.answer(jwt, id, section, request, key);
  }
}
