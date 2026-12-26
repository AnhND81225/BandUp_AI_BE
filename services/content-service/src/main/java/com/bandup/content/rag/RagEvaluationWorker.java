package com.bandup.content.rag;

import com.bandup.content.exception.ContentProblem;
import com.bandup.content.persistence.ContentStore;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
public class RagEvaluationWorker {
  private final ContentStore store;
  private final RagSearch search;
  private final RagEmbedding embedding;
  private final JdbcClient db;
  private final TransactionTemplate tx;
  private final ObjectMapper json;

  @Value("${bandup.rag-judge.hybrid-only:false}")
  private boolean hybridOnly;

  @Value("${bandup.rag-judge.enabled:false}")
  private boolean judgeEnabled;

  private final boolean enabled;
  private final String model;

  RagEvaluationWorker(
      ContentStore store,
      RagSearch search,
      RagEmbedding embedding,
      JdbcClient db,
      org.springframework.transaction.PlatformTransactionManager manager,
      ObjectMapper json,
      @Value("${bandup.rag-evaluation.enabled:true}") boolean enabled,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String model) {
    this.store = store;
    this.search = search;
    this.embedding = embedding;
    this.db = db;
    this.tx = new TransactionTemplate(manager);
    this.json = json;
    this.enabled = enabled;
    this.model = model;
  }

  @Scheduled(fixedDelayString = "${bandup.rag-evaluation.delay-ms:2000}")
  void tick() {
    if (!enabled) return;
    try {
      runOne();
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(getClass())
          .warn("Evaluation storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  boolean runOne() {
    UUID lease = UUID.randomUUID();
    var report =
        tx.execute(s -> {
          var rows =
              store.rows(
                  "SELECT to_jsonb(r)::text FROM rag_report r WHERE state='QUEUED' OR (state='RUNNING' AND lease_until<now()) ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED",
                  Map.of());
          if (rows.isEmpty()) return null;
          var row = rows.getFirst();
          db.sql(
                  "UPDATE rag_report SET state='RUNNING',lease_id=:lease,lease_until=now()+interval '300 seconds',version=version+1 WHERE id=:id")
              .param("id", UUID.fromString(row.get("id").toString()))
              .param("lease", lease)
              .update();
          return row;
        });
    if (report == null) return false;
    UUID id = UUID.fromString(report.get("id").toString());
    UUID target =
        report.get("target_index") == null
            ? null
            : UUID.fromString(report.get("target_index").toString());
    try {
      unchanged(report, target);
      var cases = json.valueToTree(report.get("cases"));
      var outcomes = new ArrayList<Map<String, Object>>();
      for (var old : json.valueToTree(report.get("outcomes")))
        outcomes.add(
            json.treeToValue(
                old, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {}));
      var judgments = new LinkedHashMap<UUID, Map<String, Object>>();
      int cursor = outcomes.size();
      if (cursor < cases.size()) {
        var c = cases.get(cursor);
        String text = c.path("query_text").asString();
        UUID key =
            UUID.nameUUIDFromBytes(
                (id + ":" + c.path("id").asString()).getBytes(StandardCharsets.UTF_8));
        long started = System.nanoTime();
        var vector = embedding.embed(key, text, "query-eval-v1");
        var query =
            embedding.query(
                text,
                c.path("track").asString(),
                c.path("skill_id").asString(),
                c.path("language").asString(),
                vector);
        long embedded = System.nanoTime();
        query =
            new RagService.Query(
                query.vector(),
                query.model(),
                query.track(),
                query.skillId(),
                query.language(),
                c.path("purpose").asString("ASSESSMENT"),
                c.path("mode").asString("INDEPENDENT"),
                query.topK(),
                query.queryText());
        long baselineStart = System.nanoTime();
        var baseline = search.search(query, "exact-v1", null);
        long baselineMs = (System.nanoTime() - baselineStart) / 1000000;
        long hybridStart = System.nanoTime();
        var hybrid = search.search(query, "hybrid-rrf-v1", target);
        long hybridMs = (System.nanoTime() - hybridStart) / 1000000;
        var gold = new HashSet<String>();
        c.path("gold_chunks").forEach(g -> gold.add(g.asString()));
        var outcome = new LinkedHashMap<String, Object>();
        long rankedAt = System.nanoTime();
        RagBench.rank(outcome, "baseline", gold, search.rank(query, "exact-v1", null, gold));
        RagBench.rank(outcome, "hybrid", gold, search.rank(query, "hybrid-rrf-v1", target, gold));
        outcome.put("rankingMs", (System.nanoTime() - rankedAt) / 1000000);
        outcome.put("embeddingMs", (embedded - started) / 1000000);
        outcome.put("purpose", query.purpose());
        outcome.put("mode", query.mode());
        outcome.put("metricVersion", 2);
        outcome.put("caseId", c.path("id").asString());
        outcome.put("category", c.path("category").asString());
        outcome.put("skillId", c.path("skill_id").asString());
        outcome.put("answerable", !gold.isEmpty());
        outcome.put("baselineRecall5", recall(gold, baseline));
        outcome.put("hybridRecall5", recall(gold, hybrid));
        outcome.put("baselineNoContext", baseline.isEmpty());
        outcome.put("hybridNoContext", hybrid.isEmpty());
        outcome.put("baselineMs", baselineMs);
        outcome.put("hybridMs", hybridMs);
        outcome.put("endToEndMs", (rankedAt - started) / 1000000);
        outcome.put("baselineChunkIds", baseline.stream().map(h -> h.get("chunkId")).toList());
        outcome.put("hybridChunkIds", hybrid.stream().map(h -> h.get("chunkId")).toList());
        outcome.put("callId", vector.get("callId"));
        outcome.put("providerMode", vector.get("providerMode"));
        outcome.put("accounting", vector.getOrDefault("accounting", Map.of()));
        if (judgeEnabled && c.hasNonNull("datasetId")) {
          for (String variant : hybridOnly ? List.of("hybrid") : List.of("baseline", "hybrid")) {
            var hits = variant.equals("baseline") ? baseline : hybrid;
            if (hits.isEmpty()) continue;
            UUID resultId =
                UUID.nameUUIDFromBytes((key + ":" + variant).getBytes(StandardCharsets.UTF_8));
            unchanged(report, target);
            var result =
                new LinkedHashMap<>(embedding.judge(resultId, text, query.purpose(), hits));
            var publicFields = new LinkedHashMap<>(result);
            publicFields.remove("details");
            outcome.put(variant + "Judge", publicFields);
            result.put(
                "sources",
                hits.stream()
                    .limit(3)
                    .map(h -> Map.of("chunkId", h.get("chunkId"), "text", h.get("text")))
                    .toList());
            result.put("variant", variant);
            judgments.put(resultId, result);
          }
        }
        outcomes.add(outcome);
      }
      boolean complete = outcomes.size() == cases.size();
      tx.executeWithoutResult(s -> {
        var current =
            store.one(
                "SELECT to_jsonb(r)::text FROM rag_report r WHERE id=:id FOR UPDATE",
                Map.of("id", id));
        if (!lease.toString().equals(current.get("lease_id"))) return;
        unchanged(report, target);
        judgments.forEach((resultId, result) ->
            db.sql(
                    "INSERT INTO rag_judgment(id,report_id,case_id,variant,result,disputed) VALUES(:id,:report,:caseId,:variant,CAST(:result AS jsonb),:disputed)")
                .param("id", resultId)
                .param("report", id)
                .param("caseId", UUID.fromString(cases.get(cursor).path("id").asString()))
                .param("variant", result.get("variant"))
                .param("result", store.json(result))
                .param("disputed", result.get("disputed"))
                .update());
        if (complete) RagReviews.sample(db, id);
        var metrics = metrics(outcomes);
        boolean comparable =
            db.sql("SELECT count(*) FROM index_revision WHERE state='ACTIVE' AND model<>:model")
                    .param("model", model)
                    .query(Long.class)
                    .single()
                == 0;
        metrics.put("baselineComparable", comparable);
        String provider =
            outcomes.stream()
                    .allMatch(o ->
                        "OPENAI".equals(o.get("providerMode"))
                            && List.of("baselineJudge", "hybridJudge").stream()
                                .allMatch(k ->
                                    !o.containsKey(k)
                                        || o.get(k) instanceof Map<?, ?> j
                                            && "OPENAI".equals(j.get("provider"))))
                ? "OPENAI"
                : "SIMULATED";
        db.sql(
                "UPDATE rag_report SET state=:state,outcomes=CAST(:outcomes AS jsonb),metrics=CAST(:metrics AS jsonb),provider_mode=:provider,lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id")
            .param("id", id)
            .param("state", complete ? "COMPLETED" : "QUEUED")
            .param("outcomes", store.json(outcomes))
            .param("metrics", store.json(metrics))
            .param("provider", provider)
            .update();
      });
    } catch (Exception ex) {
      String code = ex instanceof ContentProblem p ? p.code : "RAG_EVALUATION_FAILED";
      db.sql(
              "UPDATE rag_report SET state='FAILED',error_code=:error,lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id AND lease_id=:lease")
          .param("id", id)
          .param("lease", lease)
          .param("error", code)
          .update();
      org.slf4j.LoggerFactory.getLogger(getClass())
          .warn("RAG evaluation retained: code={}, type={}", code, ex.getClass().getSimpleName());
    }
    return true;
  }

  private void unchanged(Map<String, Object> report, UUID target) {
    if (!model.equals(report.get("model"))
        || !search.corpusHash(target).equals(report.get("corpus_hash"))
        || !search.corpusHash(null).equals(report.get("baseline_hash")))
      throw ContentStore.problem(
          409,
          "RAG_CORPUS_CHANGED",
          "Corpus, rights or model changed during evaluation. Re-review labels and run a new report.");
  }

  private double recall(Set<String> gold, List<Map<String, Object>> hits) {
    if (gold.isEmpty()) return 0;
    return hits.stream()
            .map(h -> h.get("chunkId").toString())
            .filter(gold::contains)
            .distinct()
            .count()
        / (double) gold.size();
  }

  static Map<String, Object> metrics(List<Map<String, Object>> outcomes) {
    var result = new LinkedHashMap<String, Object>();
    result.put("sampleSize", outcomes.size());
    result.put(
        "answerableCases",
        outcomes.stream().filter(o -> Boolean.TRUE.equals(o.get("answerable"))).count());
    result.put(
        "noContextCases",
        outcomes.stream().filter(o -> Boolean.FALSE.equals(o.get("answerable"))).count());
    result.put("categoryCount", outcomes.stream().map(o -> o.get("category")).distinct().count());
    result.put("skillCount", outcomes.stream().map(o -> o.get("skillId")).distinct().count());
    for (String mode : List.of("baseline", "hybrid")) {
      var answerable =
          outcomes.stream().filter(o -> Boolean.TRUE.equals(o.get("answerable"))).toList();
      var unanswerable =
          outcomes.stream().filter(o -> !Boolean.TRUE.equals(o.get("answerable"))).toList();
      result.put(
          mode + "Recall5",
          answerable.stream()
              .mapToDouble(o -> ((Number) o.get(mode + "Recall5")).doubleValue())
              .average()
              .orElse(0));
      for (String metric : List.of("Precision5", "MRR", "Ndcg10")) {
        var values =
            answerable.stream()
                .map(o -> o.get(mode + metric))
                .filter(Number.class::isInstance)
                .mapToDouble(v -> ((Number) v).doubleValue())
                .toArray();
        if (values.length > 0 && values.length == answerable.size())
          result.put(mode + metric, Arrays.stream(values).average().orElseThrow());
      }
      long trueAbstention =
          unanswerable.stream().filter(o -> Boolean.TRUE.equals(o.get(mode + "NoContext"))).count();
      long abstentions =
          outcomes.stream().filter(o -> Boolean.TRUE.equals(o.get(mode + "NoContext"))).count();
      result.put(
          mode + "AbstentionRecall",
          unanswerable.isEmpty() ? 0 : trueAbstention / (double) unanswerable.size());
      result.put(
          mode + "AbstentionPrecision",
          abstentions == 0 ? 0 : trueAbstention / (double) abstentions);
      var times =
          outcomes.stream()
              .mapToLong(o -> ((Number) o.get(mode + "Ms")).longValue())
              .sorted()
              .toArray();
      result.put(
          mode + "P95Ms",
          times.length == 0 ? 0 : times[Math.max(0, (int) Math.ceil(times.length * 0.95) - 1)]);
    }
    BigDecimal cost = BigDecimal.ZERO;
    int unknown = 0;
    var counted = new HashSet<String>();
    for (var o : outcomes) {
      if (!counted.add(Objects.toString(o.get("callId")))) continue;
      Object amount =
          o.get("accounting") instanceof Map<?, ?> accounting
              ? accounting.get("estimatedCostUsd")
              : null;
      if (amount == null) unknown++;
      else cost = cost.add(new BigDecimal(amount.toString()));
    }
    result.put("linkedEmbeddingEstimatedCostUsd", unknown == counted.size() ? null : cost);
    result.put("unknownCostCalls", unknown);
    result.put("uniqueLinkedCalls", counted.size());
    result.put(
        "costNotice",
        "Linked ledger estimates, possibly reused embeddings; not incremental billing or invoice totals.");
    result.put(
        "latencyNotice",
        "Retrieval-only, sequential local workload; embedding excluded. Production load benchmark remains required.");
    return result;
  }
}
