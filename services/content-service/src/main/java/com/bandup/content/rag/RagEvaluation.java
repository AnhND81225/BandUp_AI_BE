package com.bandup.content.rag;

import com.bandup.content.exception.ContentProblem;
import com.bandup.content.persistence.ContentStore;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Reviewed labels and release decisions are separate from measured retrieval outcomes. */
@Service
public class RagEvaluation {
  record Case(
      @NotBlank @Size(max = 1000) String queryText,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 80) String skillId,
      @NotBlank @Size(max = 20) String language,
      @NotNull @Pattern(regexp = "ANSWERABLE|UNANSWERABLE|INJECTION|REVOKED|WRONG_TRACK|BILINGUAL")
          String category,
      @NotNull @Size(max = 20) List<@NotNull UUID> goldChunks,
      @NotBlank @Size(max = 255) String reviewerId,
      UUID targetIndex) {}

  record Run(
      @NotEmpty @Size(max = 200) List<@NotNull UUID> caseIds,
      @NotBlank @Size(max = 255) String reviewerId,
      UUID targetIndex) {}

  record Review(
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotNull Boolean approved,
      @NotBlank @Size(max = 2000) String evidence,
      @DecimalMin("0") @DecimalMax("1") Double groundedness,
      @DecimalMin("0") @DecimalMax("1") Double citationValidity) {}

  record Thresholds(
      @DecimalMin("0") @DecimalMax("1") @NotNull Double minRecall5,
      @DecimalMin("0") @DecimalMax("1") @NotNull Double minGroundedness,
      @DecimalMin("0") @DecimalMax("1") @NotNull Double minCitationValidity,
      @DecimalMin("0") @DecimalMax("1") @NotNull Double minAbstentionRecall,
      @Min(1) @Max(10000) @NotNull Integer maxP95Ms,
      @NotBlank @Size(max = 255) String reviewerId,
      @NotBlank @Size(max = 1000) String ownerApprovalRef) {}

  private final ContentStore store;
  private final RagSearch search;
  private final JdbcClient db;
  private final TransactionTemplate tx;
  private final ObjectMapper json;
  private final String model;

  RagEvaluation(
      ContentStore store,
      RagSearch search,
      JdbcClient db,
      org.springframework.transaction.PlatformTransactionManager manager,
      ObjectMapper json,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String model) {
    this.store = store;
    this.search = search;
    this.db = db;
    this.tx = new TransactionTemplate(manager);
    this.json = json;
    this.model = model;
  }

  List<Map<String, Object>> cases() {
    return store.rows(
        "SELECT to_jsonb(c)::text FROM rag_case c ORDER BY created_at DESC,id LIMIT 200", Map.of());
  }

  List<Map<String, Object>> reports() {
    return store.rows(
        "SELECT (to_jsonb(r)-'cases'-'lease_id')::text FROM rag_report r ORDER BY created_at DESC,id LIMIT 30",
        Map.of());
  }

  List<Map<String, Object>> gates() {
    return store.rows(
        "SELECT to_jsonb(g)::text FROM rag_quality_gate g ORDER BY created_at DESC,id LIMIT 30",
        Map.of());
  }

  Map<String, Object> addCase(Jwt actor, UUID key, Case input) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "rag-case",
            input,
            () -> {
              independent(actor.getSubject(), input.reviewerId());
              if (input.category().equals("ANSWERABLE") && input.goldChunks().isEmpty()
                  || Set.of("UNANSWERABLE", "REVOKED", "WRONG_TRACK").contains(input.category())
                      && !input.goldChunks().isEmpty()
                  || new HashSet<>(input.goldChunks()).size() != input.goldChunks().size())
                throw ContentStore.problem(
                    422, "VALIDATION_FAILED", "Case label and unique gold chunks must agree.");
              for (UUID chunk : input.goldChunks()) {
                long eligible =
                    db.sql(
                            """
                            SELECT count(*) FROM knowledge_chunk k JOIN knowledge_document_version v ON v.id=k.version_id JOIN knowledge_document d ON d.id=v.document_id
                            JOIN source s ON s.id=d.source_id JOIN index_revision r ON r.version_id=v.id
                            WHERE %s AND k.id=:chunk AND v.skill_id=:skill AND v.track=:track AND v.language=:language
                            """
                                .formatted(ContentStore.ELIGIBLE))
                        .param("chunk", chunk)
                        .param("skill", input.skillId())
                        .param("track", input.track())
                        .param("language", input.language())
                        .query(Long.class)
                        .single();
                if (eligible != 1)
                  throw ContentStore.problem(
                      422,
                      "RAG_CITATION_INVALID",
                      "Gold chunks must be eligible published evidence for these filters.");
              }
              UUID id = UUID.randomUUID();
              db.sql(
                      "INSERT INTO rag_case(id,query_text,track,skill_id,language,category,gold_chunks,corpus_hash,author_id,reviewer_id) VALUES(:id,:query,:track,:skill,:language,:category,:gold,:corpus,:actor,:reviewer)")
                  .param("id", id)
                  .param("query", input.queryText())
                  .param("track", input.track())
                  .param("skill", input.skillId())
                  .param("language", input.language())
                  .param("category", input.category())
                  .param("gold", input.goldChunks().toArray(UUID[]::new))
                  .param("corpus", search.corpusHash(input.targetIndex()))
                  .param("actor", actor.getSubject())
                  .param("reviewer", input.reviewerId())
                  .update();
              store.audit(
                  actor,
                  "RAG_CASE_CREATE",
                  id,
                  "Synthetic/non-private evaluation case, independent label review pending");
              return Map.of("id", id, "state", "PENDING_REVIEW", "version", 0);
            }));
  }

  Map<String, Object> review(Jwt actor, UUID id, UUID key, Review input, String kind) {
    // The SQL identifier comes exclusively from this fixed enum-like allowlist.
    String table =
        switch (kind) {
          case "case" -> "rag_case";
          case "report" -> "rag_report";
          case "gate" -> "rag_quality_gate";
          default -> throw new IllegalArgumentException("kind");
        };
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "rag-review:" + kind + ":" + id,
            input,
            () -> {
              var row =
                  store.one(
                      "SELECT to_jsonb(r)::text FROM " + table + " r WHERE id=:id FOR UPDATE",
                      Map.of("id", id));
              store.version(row, "version", input.expectedVersion());
              String author = row.get(kind.equals("report") ? "actor_id" : "author_id").toString();
              if (!actor.getSubject().equals(row.get("reviewer_id"))
                  || actor.getSubject().equals(author))
                throw ContentStore.problem(
                    403, "ACCESS_DENIED", "Only the assigned independent reviewer may decide.");
              store.state(
                  row,
                  kind.equals("case")
                      ? "PENDING_REVIEW"
                      : kind.equals("gate") ? "PROPOSED" : "COMPLETED");
              String extra = "";
              if (kind.equals("report")) {
                if (input.approved()
                    && db.sql(
                            "SELECT EXISTS(SELECT 1 FROM rag_judgment WHERE report_id=:id AND (sampled OR disputed) AND decision IS NULL)")
                        .param("id", id)
                        .query(Boolean.class)
                        .single())
                  throw ContentStore.problem(
                      409, "RAG_REVIEW_PENDING", "Finish required result reviews first.");
                if (input.groundedness() == null || input.citationValidity() == null)
                  throw ContentStore.problem(
                      422,
                      "VALIDATION_FAILED",
                      "Record independently measured groundedness/citation validity and evidence reference.");
                extra = ",groundedness=:groundedness,citation_validity=:citations";
              }
              var statement =
                  db.sql(
                          "UPDATE "
                              + table
                              + " SET state=:state,evidence=:evidence,version=version+1"
                              + extra
                              + " WHERE id=:id")
                      .param("id", id)
                      .param("state", input.approved() ? "APPROVED" : "REJECTED")
                      .param("evidence", input.evidence());
              if (kind.equals("report"))
                statement
                    .param("groundedness", input.groundedness())
                    .param("citations", input.citationValidity());
              statement.update();
              store.audit(
                  actor, "RAG_REVIEW_" + kind.toUpperCase(Locale.ROOT), id, input.evidence());
              return Map.of(
                  "id",
                  id,
                  "state",
                  input.approved() ? "APPROVED" : "REJECTED",
                  "version",
                  input.expectedVersion() + 1);
            }));
  }

  Map<String, Object> enqueue(Jwt actor, UUID key, Run input) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "rag-evaluate",
            input,
            () -> {
              independent(actor.getSubject(), input.reviewerId());
              if (new HashSet<>(input.caseIds()).size() != input.caseIds().size())
                throw ContentStore.problem(422, "VALIDATION_FAILED", "Duplicate evaluation cases.");
              String corpus = search.corpusHash(input.targetIndex());
              var cases = new ArrayList<Map<String, Object>>();
              for (UUID id : input.caseIds()) {
                var c =
                    store.one(
                        "SELECT (to_jsonb(c)||jsonb_build_object('purpose',coalesce(x.purpose,'ASSESSMENT'),'mode',coalesce(x.mode,'INDEPENDENT'),'datasetId',x.dataset_id))::text FROM rag_case c LEFT JOIN rag_dataset_case x ON x.case_id=c.id WHERE c.id=:id",
                        Map.of("id", id));
                store.state(c, "APPROVED");
                if (!corpus.equals(c.get("corpus_hash")))
                  throw ContentStore.problem(
                      409,
                      "RAG_CORPUS_CHANGED",
                      "Review labels against the selected corpus/index revision before evaluation.");
                cases.add(c);
              }
              UUID id = UUID.randomUUID();
              db.sql(
                      "INSERT INTO rag_report(id,actor_id,reviewer_id,target_index,corpus_hash,baseline_hash,model,cases) VALUES(:id,:actor,:reviewer,:target,:corpus,:baseline,:model,CAST(:cases AS jsonb))")
                  .param("id", id)
                  .param("actor", actor.getSubject())
                  .param("reviewer", input.reviewerId())
                  .param("target", input.targetIndex())
                  .param("corpus", corpus)
                  .param("baseline", search.corpusHash(null))
                  .param("model", model)
                  .param("cases", store.json(cases))
                  .update();
              store.audit(
                  actor,
                  "RAG_EVALUATE",
                  id,
                  "Compare exact active baseline with hybrid candidate on reviewed labels");
              return Map.of("id", id, "state", "QUEUED", "version", 0);
            }));
  }

  Map<String, Object> proposeGate(Jwt actor, UUID key, Thresholds input) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "rag-quality-policy",
            input,
            () -> {
              independent(actor.getSubject(), input.reviewerId());
              UUID id = UUID.randomUUID();
              db.sql(
                      "INSERT INTO rag_quality_gate(id,author_id,reviewer_id,policy,approval_ref) VALUES(:id,:actor,:reviewer,CAST(:policy AS jsonb),:ref)")
                  .param("id", id)
                  .param("actor", actor.getSubject())
                  .param("reviewer", input.reviewerId())
                  .param("policy", store.json(input))
                  .param("ref", input.ownerApprovalRef())
                  .update();
              store.audit(actor, "RAG_GATE_PROPOSE", id, input.ownerApprovalRef());
              return Map.of("id", id, "state", "PROPOSED", "version", 0);
            }));
  }

  void requireGate(UUID reportId, UUID gateId, UUID target) {
    if (reportId == null || gateId == null)
      throw blocked(
          "An independently approved real-provider report and threshold policy are required.");
    var report =
        store.one(
            "SELECT to_jsonb(r)::text FROM rag_report r WHERE id=:id FOR UPDATE",
            Map.of("id", reportId));
    var gate =
        store.one(
            "SELECT to_jsonb(g)::text FROM rag_quality_gate g WHERE id=:id FOR UPDATE",
            Map.of("id", gateId));
    if (!"APPROVED".equals(report.get("state"))
        || !"APPROVED".equals(gate.get("state"))
        || !"OPENAI".equals(report.get("provider_mode"))
        || !model.equals(report.get("model"))
        || !Objects.equals(target == null ? null : target.toString(), report.get("target_index"))
        || !search.corpusHash(target).equals(report.get("corpus_hash"))
        || !search.corpusHash(null).equals(report.get("baseline_hash")))
      throw blocked(
          "Report must be approved, real-provider and match the current baseline/candidate corpus and model.");
    var metrics = json.valueToTree(report.get("metrics"));
    var policy = json.valueToTree(gate.get("policy"));
    // Prior reports also retain the case outcomes. Never infer abstention quality from an empty
    // cohort.
    var outcomes = json.valueToTree(report.get("outcomes"));
    if (!hasBothCohorts(outcomes, metrics.path("sampleSize").asInt())
        || !metrics.path("unknownCostCalls").isIntegralNumber()
        || metrics.path("unknownCostCalls").asLong() != 0
        || !metrics.path("hybridP95Ms").isNumber()
        || !metrics.path("hybridRecall5").isNumber()
        || !metrics.path("baselineRecall5").isNumber()
        || !metrics.path("hybridAbstentionRecall").isNumber()
        || !(report.get("groundedness") instanceof Number)
        || !(report.get("citation_validity") instanceof Number)
        || metrics.path("sampleSize").asInt() < 100
        || metrics.path("categoryCount").asInt() < 6
        || metrics.path("skillCount").asInt() < 2
        || !metrics.path("baselineComparable").asBoolean()
        || metrics.path("hybridRecall5").asDouble() < policy.path("minRecall5").asDouble()
        || metrics.path("hybridRecall5").asDouble() < metrics.path("baselineRecall5").asDouble()
        || metrics.path("hybridAbstentionRecall").asDouble()
            < policy.path("minAbstentionRecall").asDouble()
        || metrics.path("hybridP95Ms").asLong() > policy.path("maxP95Ms").asLong()
        || ((Number) report.get("groundedness")).doubleValue()
            < policy.path("minGroundedness").asDouble()
        || ((Number) report.get("citation_validity")).doubleValue()
            < policy.path("minCitationValidity").asDouble())
      throw blocked(
          "Reviewed sample coverage or measured quality/latency gates failed. Keep the previous policy/index.");
  }

  static boolean hasBothCohorts(tools.jackson.databind.JsonNode outcomes, int sampleSize) {
    if (!outcomes.isArray() || outcomes.size() != sampleSize) return false;
    int answerable = 0;
    for (var item : outcomes) {
      var label = item.path("answerable");
      if (!label.isBoolean()) return false;
      if (label.asBoolean()) answerable++;
    }
    return answerable > 0 && answerable < sampleSize;
  }

  private void independent(String actor, String reviewer) {
    if (actor.equals(reviewer))
      throw ContentStore.problem(403, "ACCESS_DENIED", "Assign an independent reviewer.");
  }

  private ContentProblem blocked(String detail) {
    return ContentStore.problem(409, "RAG_QUALITY_GATE_BLOCKED", detail);
  }
}
