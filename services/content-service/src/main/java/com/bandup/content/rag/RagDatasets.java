package com.bandup.content.rag;

import com.bandup.content.persistence.ContentStore;
import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/content/rag/datasets")
public class RagDatasets {
  private final ContentStore store;
  private final JdbcClient db;
  private final RagEvaluation evaluation;
  private final TransactionTemplate tx;

  RagDatasets(ContentStore store, JdbcClient db, RagEvaluation evaluation, TransactionTemplate tx) {
    this.store = store;
    this.db = db;
    this.evaluation = evaluation;
    this.tx = tx;
  }

  record Draft(
      @NotNull @Valid RagEvaluation.Case label,
      @NotNull @Pattern(regexp = "LICENSED|LIBRARY|AUTHORED|NEGATIVE") String origin,
      @NotNull @Pattern(regexp = "COACH|ASSESSMENT|REVISION|SPEAKING_TEXT|SPEAKING_AUDIO")
          String purpose,
      @NotNull @Pattern(regexp = "GUIDED|INDEPENDENT") String mode,
      @NotBlank @Size(max = 4000) String referenceAnswer,
      @NotBlank @Size(max = 512) String sourceRef) {}

  record Batch(
      @NotBlank @Size(max = 120) String name,
      @NotEmpty @Size(max = 200) List<@NotNull @Valid Draft> cases) {}

  @PostMapping("/prepare")
  @PreAuthorize(ContentPermissions.AUTHOR)
  public Map<String, Object> prepare(
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Batch input) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "rag-dataset",
            input,
            () -> {
              UUID id = UUID.randomUUID();
              db.sql("INSERT INTO rag_dataset VALUES(:id,:name,:actor,now())")
                  .param("id", id)
                  .param("name", input.name())
                  .param("actor", actor.getSubject())
                  .update();
              Set<String> seen = new HashSet<>();
              List<UUID> ids = new ArrayList<>();
              for (var d : input.cases()) {
                var c = d.label();
                String hash =
                    ContentStore.hash(
                        store.json(
                            List.of(
                                c.queryText()
                                    .strip()
                                    .toLowerCase(Locale.ROOT)
                                    .replaceAll("\\s+", " "),
                                c.track(),
                                c.language(),
                                c.skillId(),
                                d.purpose(),
                                d.mode())));
                if (!seen.add(hash)
                    || !Objects.equals(
                        c.targetIndex(), input.cases().getFirst().label().targetIndex())
                    || d.origin().equals("NEGATIVE") != c.goldChunks().isEmpty())
                  throw ContentStore.problem(
                      422,
                      "VALIDATION_FAILED",
                      "Check duplicates, target index and negative labels.");
                UUID caseId =
                    UUID.fromString(
                        evaluation.addCase(actor, UUID.randomUUID(), c).get("id").toString());
                ids.add(caseId);
                db.sql(
                        "INSERT INTO rag_dataset_case VALUES(:dataset,:id,:pos,:hash,:origin,:purpose,:mode,:answer,:source)")
                    .param("dataset", id)
                    .param("id", caseId)
                    .param("pos", ids.size())
                    .param("hash", hash)
                    .param("origin", d.origin())
                    .param("purpose", d.purpose())
                    .param("mode", d.mode())
                    .param("answer", d.referenceAnswer())
                    .param("source", d.sourceRef())
                    .update();
              }
              return Map.of("id", id, "caseIds", ids);
            }));
  }

  @GetMapping
  @PreAuthorize(ContentPermissions.EDITORS)
  public List<Map<String, Object>> list() {
    return store.rows(
        "SELECT jsonb_build_object('id',d.id,'name',d.name,'size',count(*),'approved',count(*) FILTER(WHERE c.state='APPROVED'))::text FROM rag_dataset d JOIN rag_dataset_case x ON x.dataset_id=d.id JOIN rag_case c ON c.id=x.case_id GROUP BY d.id ORDER BY d.created_at DESC LIMIT 100",
        Map.of());
  }

  @GetMapping("/{id}/cases")
  @PreAuthorize(ContentPermissions.EDITORS)
  public List<Map<String, Object>> cases(
      @PathVariable UUID id, @RequestParam(defaultValue = "0") int cursor) {
    if (cursor < 0 || cursor > 200)
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Invalid cursor.");
    return store.rows(
        "SELECT (to_jsonb(c)||to_jsonb(x)-'fingerprint')::text FROM rag_dataset_case x JOIN rag_case c ON c.id=x.case_id WHERE x.dataset_id=:id AND x.position>:cursor ORDER BY x.position LIMIT 50",
        Map.of("id", id, "cursor", cursor));
  }
}
