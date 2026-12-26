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
@RequestMapping("/api/v1/admin/content/rag/reports/{report}")
public class RagReviews {
  private final ContentStore store;
  private final JdbcClient db;
  private final RagSearch search;
  private final TransactionTemplate tx;

  RagReviews(ContentStore store, JdbcClient db, RagSearch search, TransactionTemplate tx) {
    this.store = store;
    this.db = db;
    this.search = search;
    this.tx = tx;
  }

  static void sample(JdbcClient db, UUID report) {
    db.sql(
            """
            WITH pool AS (
            SELECT j.id,row_number() OVER(PARTITION BY j.variant,x.purpose,c.skill_id,cardinality(c.gold_chunks)=0 ORDER BY md5(j.id::text)) AS turn,
            count(*) OVER(PARTITION BY j.variant,x.purpose,c.skill_id,cardinality(c.gold_chunks)=0) AS size,
            count(*) OVER() AS total FROM rag_judgment j JOIN rag_case c ON c.id=j.case_id
            LEFT JOIN rag_dataset_case x ON x.case_id=c.id WHERE report_id=:id),
            ranked AS (SELECT id,total,row_number() OVER(ORDER BY (turn-0.5)/size,md5(id::text)) AS n FROM pool)
            UPDATE rag_judgment j SET sampled=true FROM ranked r WHERE j.id=r.id AND r.n<=ceil(r.total*0.2)
            """)
        .param("id", report)
        .update();
  }

  private void check(UUID report, Jwt actor) {
    var row =
        store.one(
            "SELECT to_jsonb(r)-'cases'-'outcomes' AS record FROM rag_report r WHERE id=:id",
            Map.of("id", report));
    if (!actor.getSubject().equals(row.get("reviewer_id"))
        || actor.getSubject().equals(row.get("actor_id")))
      throw ContentStore.problem(403, "ACCESS_DENIED", "Assigned independent reviewer required.");
    store.state(row, "COMPLETED");
    UUID target =
        row.get("target_index") == null
            ? null
            : UUID.fromString(row.get("target_index").toString());
    if (!search.corpusHash(target).equals(row.get("corpus_hash"))
        || !search.corpusHash(null).equals(row.get("baseline_hash")))
      throw ContentStore.problem(409, "RAG_CORPUS_CHANGED", "Source access has changed.");
  }

  @GetMapping("/reviews")
  @PreAuthorize(ContentPermissions.REVIEWER)
  public List<Map<String, Object>> reviews(
      @PathVariable UUID report, @AuthenticationPrincipal Jwt actor) {
    check(report, actor);
    return store.rows(
        """
        SELECT jsonb_build_object('id',j.id,'caseId',j.case_id,'query',c.query_text,'reference',x.reference_answer,
        'variant',j.variant,'sampled',j.sampled,'disputed',j.disputed,'version',j.version,'result',j.result)::text
        FROM rag_judgment j JOIN rag_case c ON c.id=j.case_id LEFT JOIN rag_dataset_case x ON x.case_id=j.case_id
        WHERE report_id=:id AND (sampled OR disputed) AND decision IS NULL ORDER BY disputed DESC,j.id LIMIT 20
        """,
        Map.of("id", report));
  }

  record Decision(
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotBlank @Size(max = 2000) String evidence,
      @Min(0) @NotNull Integer supported,
      @Min(0) @NotNull Integer correct) {}

  @PostMapping("/results/{id}/review")
  @PreAuthorize(ContentPermissions.REVIEWER)
  public Map<String, Object> review(
      @PathVariable UUID report,
      @PathVariable UUID id,
      @AuthenticationPrincipal Jwt actor,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Decision input) {
    return tx.execute(t ->
        store.command(
            actor,
            key,
            "rag-result:" + report + ":" + id,
            input,
            () -> {
              check(report, actor);
              var row =
                  store.one(
                      "SELECT jsonb_build_object('version',version,'claims',result->'claims','pairs',result->'pairs','exactPairs',result->'exactPairs')::text FROM rag_judgment WHERE report_id=:report AND id=:id AND (sampled OR disputed) FOR UPDATE",
                      Map.of("report", report, "id", id));
              store.version(row, "version", input.expectedVersion());
              if (row.get("exactPairs") instanceof Number exact
                      && input.correct() > exact.intValue()
                  || input.supported() > ((Number) row.get("claims")).intValue()
                  || input.correct()
                      > Math.min(input.supported(), ((Number) row.get("pairs")).intValue()))
                throw ContentStore.problem(422, "VALIDATION_FAILED", "Invalid evidence counts.");
              if (db.sql(
                          "UPDATE rag_judgment SET decision=CAST(:d AS jsonb),version=version+1,reviewer_id=:actor,reviewed_at=now() WHERE id=:id AND decision IS NULL")
                      .param("d", store.json(input))
                      .param("actor", actor.getSubject())
                      .param("id", id)
                      .update()
                  != 1) throw ContentStore.problem(409, "VERSION_CONFLICT", "Already reviewed.");
              return Map.of("id", id, "reviewed", true);
            }));
  }
}
