package com.bandup.content.rag;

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
public class RagOperationsController {
  private final RagOperations operations;
  private final RagEvaluation evaluation;

  RagOperationsController(RagOperations operations, RagEvaluation evaluation) {
    this.operations = operations;
    this.evaluation = evaluation;
  }

  @GetMapping("/api/v1/admin/content/rag/metrics")
  @PreAuthorize(
      "hasAnyAuthority('PERM_KNOWLEDGE_PUBLISHER','PERM_AI_VIEWER','PERM_AI_OPERATOR','PERM_AI_BUDGET_MANAGER')")
  Map<String, Object> metrics() {
    return operations.metrics();
  }

  @GetMapping("/api/v1/admin/content/rag")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  Map<String, Object> status() {
    return operations.status();
  }

  @GetMapping("/api/v1/admin/content/rag/indexes/{id}/chunks")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  List<Map<String, Object>> chunks(@PathVariable UUID id) {
    return operations.chunks(id);
  }

  @PostMapping("/api/v1/admin/content/rag/preview")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  Map<String, Object> preview(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagOperations.Preview input) {
    return operations.preview(actor, key, input);
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/reindex")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  ResponseEntity<Map<String, Object>> rebuild(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentRequests.Command input) {
    return ResponseEntity.accepted().body(operations.rebuild(actor, id, versionId, key, input));
  }

  @PostMapping("/api/v1/admin/content/rag/indexes/{id}/activate")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  Map<String, Object> activate(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagOperations.Switch input) {
    return operations.switchIndex(actor, id, key, input, false);
  }

  @PostMapping("/api/v1/admin/content/rag/indexes/{id}/rollback")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  Map<String, Object> rollback(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagOperations.Switch input) {
    return operations.switchIndex(actor, id, key, input, true);
  }

  @PostMapping("/api/v1/admin/content/rag/policies/{policy}/activate")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  Map<String, Object> policy(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable String policy,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagOperations.Switch input) {
    return operations.policy(actor, key, policy, input);
  }

  @GetMapping("/api/v1/admin/content/rag/cases")
  @PreAuthorize(ContentPermissions.EDITORS)
  List<Map<String, Object>> cases() {
    return evaluation.cases();
  }

  @PostMapping("/api/v1/admin/content/rag/cases")
  @PreAuthorize(ContentPermissions.AUTHOR)
  ResponseEntity<Map<String, Object>> addCase(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagEvaluation.Case input) {
    return ResponseEntity.status(201).body(evaluation.addCase(actor, key, input));
  }

  @PostMapping("/api/v1/admin/content/rag/cases/{id}/review")
  @PreAuthorize(ContentPermissions.REVIEWER)
  Map<String, Object> reviewCase(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagEvaluation.Review input) {
    return evaluation.review(actor, id, key, input, "case");
  }

  @GetMapping("/api/v1/admin/content/rag/reports")
  @PreAuthorize(ContentPermissions.EDITORS)
  List<Map<String, Object>> reports() {
    return evaluation.reports();
  }

  @PostMapping("/api/v1/admin/content/rag/reports")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  ResponseEntity<Map<String, Object>> report(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagEvaluation.Run input) {
    return ResponseEntity.accepted().body(evaluation.enqueue(actor, key, input));
  }

  @PostMapping("/api/v1/admin/content/rag/reports/{id}/review")
  @PreAuthorize(ContentPermissions.REVIEWER)
  Map<String, Object> reviewReport(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagEvaluation.Review input) {
    return evaluation.review(actor, id, key, input, "report");
  }

  @GetMapping("/api/v1/admin/content/rag/gates")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  List<Map<String, Object>> gates() {
    return evaluation.gates();
  }

  @PostMapping("/api/v1/admin/content/rag/gates")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  ResponseEntity<Map<String, Object>> gate(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagEvaluation.Thresholds input) {
    return ResponseEntity.status(201).body(evaluation.proposeGate(actor, key, input));
  }

  @PostMapping("/api/v1/admin/content/rag/gates/{id}/review")
  @PreAuthorize(ContentPermissions.PUBLISHER)
  Map<String, Object> reviewGate(
      @AuthenticationPrincipal Jwt actor,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody RagEvaluation.Review input) {
    return evaluation.review(actor, id, key, input, "gate");
  }
}
