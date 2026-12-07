package com.bandup.content.rag;

import com.bandup.content.curation.dto.ContentRequests;
import com.bandup.content.persistence.ContentStore;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RagOperations {
  record Preview(
      @AssertTrue boolean synthetic,
      @NotBlank @Size(max = 1000) String queryText,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 80) String skillId,
      @NotBlank @Size(max = 20) String language,
      @NotNull @Pattern(regexp = "exact-v1|hybrid-rrf-v1") String policy,
      UUID targetIndex) {}

  record Switch(
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotBlank @Size(max = 2000) String reason,
      UUID reportId,
      UUID gateId) {}

  private final ContentStore store;
  private final RagSearch search;
  private final JdbcClient db;
  private final TransactionTemplate tx;
  private final RagEmbedding embedding;
  private final String model;
  private final RagEvaluation evaluation;

  RagOperations(
      ContentStore store,
      RagSearch search,
      JdbcClient db,
      org.springframework.transaction.PlatformTransactionManager manager,
      RagEmbedding embedding,
      RagEvaluation evaluation,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String model) {
    this.store = store;
    this.search = search;
    this.db = db;
    this.tx = new TransactionTemplate(manager);
    this.embedding = embedding;
    this.evaluation = evaluation;
    this.model = model;
  }

  Map<String, Object> status() {
    var result = new LinkedHashMap<String, Object>();
    result.put("control", store.one("SELECT to_jsonb(c)::text FROM rag_control c", Map.of()));
    result.put("model", model);
    result.put("dimension", 1536);
    result.put(
        "candidatePolicy",
        Map.of("id", "hybrid-rrf-v1", "fusion", "RRF", "k", 60, "branchLimit", 20));
    result.put(
        "indexes",
        store.rows(
            "SELECT (to_jsonb(r)||jsonb_build_object('documentId',v.document_id,'title',v.title,'documentVersion',v.version,'chunkCount',(SELECT count(*) FROM knowledge_chunk k WHERE k.version_id=v.id),'embeddedCount',(SELECT count(*) FROM chunk_embedding e WHERE e.index_revision_id=r.id)))::text FROM index_revision r JOIN knowledge_document_version v ON v.id=r.version_id ORDER BY r.created_at DESC,r.id LIMIT 100",
            Map.of()));
    result.put(
        "retrieval",
        store.one(
            "SELECT jsonb_build_object('requests',count(*),'noContext',count(*) FILTER(WHERE status='NO_CONTEXT'),'p95Ms',percentile_disc(0.95) WITHIN GROUP(ORDER BY duration_ms),'window','last24h','includesEmbedding',false)::text FROM retrieval_log WHERE created_at>=now()-interval '24 hours'",
            Map.of()));
    result.put(
        "recentTraces",
        store.rows(
            "SELECT (to_jsonb(l)-'corpus_hash')::text FROM retrieval_log l ORDER BY created_at DESC,id LIMIT 30",
            Map.of()));
    result.put(
        "reviewedCases",
        db.sql("SELECT count(*) FROM rag_case WHERE state='APPROVED'").query(Long.class).single());
    result.put(
        "productionQualityGate",
        "100 independently reviewed cases, real-provider report and approved thresholds required");
    return result;
  }

  Map<String, Object> metrics() {
    return Map.of(
        "retrieval",
        store.one(
            "SELECT jsonb_build_object('requests',count(*),'noContext',count(*) FILTER(WHERE status='NO_CONTEXT'),'p95Ms',percentile_disc(0.95) WITHIN GROUP(ORDER BY duration_ms),'window','last24h','includesEmbedding',false)::text FROM retrieval_log WHERE created_at>=now()-interval '24 hours'",
            Map.of()),
        "reports",
        store.rows(
            "SELECT jsonb_build_object('id',id,'state',state,'providerMode',provider_mode,'model',model,'metrics',metrics,'createdAt',created_at)::text FROM rag_report ORDER BY created_at DESC,id LIMIT 20",
            Map.of()));
  }

  List<Map<String, Object>> chunks(UUID index) {
    return store.rows(
        "SELECT jsonb_build_object('id',k.id,'versionId',k.version_id,'ordinal',k.ordinal,'section',k.section,'startOffset',k.start_offset,'endOffset',k.end_offset,'textHash',k.text_hash,'embedded',e.chunk_id IS NOT NULL)::text FROM knowledge_chunk k JOIN index_revision r ON r.version_id=k.version_id LEFT JOIN chunk_embedding e ON e.chunk_id=k.id AND e.index_revision_id=r.id WHERE r.id=:id ORDER BY k.ordinal",
        Map.of("id", index));
  }

  Map<String, Object> preview(Jwt actor, UUID key, Preview input) {
    if (!input.synthetic())
      throw ContentStore.problem(
          422,
          "VALIDATION_FAILED",
          "Debugger accepts synthetic queries only; never paste learner text.");
    // Do not store query text in command/audit/log. The digest still detects key reuse.
    String fingerprint = ContentStore.hash(store.json(input));
    tx.executeWithoutResult(s -> {
      if (input.targetIndex() != null) inspectTarget(input.targetIndex());
    });
    Map<String, Object> vector = embedding.embed(key, input.queryText(), "query-preview-v1");
    var query =
        embedding.query(
            input.queryText(), input.track(), input.skillId(), input.language(), vector);
    tx.executeWithoutResult(s ->
        store.command(
            actor,
            key,
            "rag-preview",
            Map.of("digest", fingerprint),
            () -> {
              store.audit(
                  actor,
                  "RAG_PREVIEW",
                  key,
                  "Synthetic debugger; policy=" + input.policy() + "; no query text retained");
              return Map.of("id", key, "policy", input.policy());
            }));
    long start = System.nanoTime();
    var hits = search.search(query, input.policy(), input.targetIndex());
    return Map.of(
        "status",
        hits.isEmpty() ? "NO_CONTEXT" : "FOUND",
        "hits",
        hits,
        "policy",
        input.policy(),
        "model",
        model,
        "retrievalMs",
        (System.nanoTime() - start) / 1000000,
        "providerMode",
        vector.get("providerMode"),
        "callId",
        vector.get("callId"),
        "accounting",
        vector.getOrDefault("accounting", Map.of()));
  }

  Map<String, Object> rebuild(
      Jwt actor, UUID doc, UUID version, UUID key, ContentRequests.Command input) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "reindex:" + version,
            input,
            () -> {
              var v = store.lockedKnowledge(doc, version);
              store.version(v, "version", input.expectedVersion());
              store.state(v, "PUBLISHED");
              for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
                store.rights(UUID.fromString(v.get("source_id").toString()), use);
              UUID index = UUID.randomUUID(), job = UUID.randomUUID();
              db.sql(
                      "INSERT INTO index_revision(id,version_id,model,dimension,chunker_version,state,revision) SELECT :id,:version,:model,1536,:chunker,'BUILDING',coalesce(max(revision),0)+1 FROM index_revision WHERE version_id=:version")
                  .param("id", index)
                  .param("version", version)
                  .param("model", model)
                  .param("chunker", v.get("chunker_version"))
                  .update();
              db.sql(
                      "INSERT INTO ingestion_job(id,version_id,index_revision_id) VALUES(:id,:version,:index)")
                  .param("id", job)
                  .param("version", version)
                  .param("index", index)
                  .update();
              db.sql("UPDATE knowledge_document_version SET version=version+1 WHERE id=:id")
                  .param("id", version)
                  .update();
              store.audit(actor, "INDEX_SHADOW_BUILD", index, input.reason());
              return Map.of(
                  "id",
                  index,
                  "jobId",
                  job,
                  "state",
                  "BUILDING",
                  "version",
                  0,
                  "documentVersion",
                  input.expectedVersion() + 1);
            }));
  }

  Map<String, Object> switchIndex(Jwt actor, UUID id, UUID key, Switch input, boolean rollback) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            (rollback ? "rollback:" : "activate:") + id,
            input,
            () -> {
              db.sql("SELECT id FROM rag_control FOR UPDATE").query(Boolean.class).single();
              var r =
                  store.one(
                      "SELECT to_jsonb(r)::text FROM index_revision r WHERE id=:id FOR UPDATE",
                      Map.of("id", id));
              store.version(r, "version", input.expectedVersion());
              if (rollback) {
                store.state(r, "INACTIVE");
                if (r.get("activated_at") == null)
                  throw ContentStore.problem(
                      409,
                      "RAG_ROLLBACK_BLOCKED",
                      "Only a previously active authorized index can be restored.");
              } else {
                store.state(r, "READY");
                evaluation.requireGate(input.reportId(), input.gateId(), id);
              }
              var v =
                  store.one(
                      "SELECT (to_jsonb(v)||jsonb_build_object('source_id',d.source_id))::text FROM knowledge_document_version v JOIN knowledge_document d ON d.id=v.document_id WHERE v.id=:id FOR UPDATE OF v,d",
                      Map.of("id", UUID.fromString(r.get("version_id").toString())));
              store.state(v, "PUBLISHED");
              for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
                store.rights(UUID.fromString(v.get("source_id").toString()), use);
              inspectTarget(id);
              UUID doc = UUID.fromString(v.get("document_id").toString());
              db.sql(
                      "UPDATE index_revision SET state='INACTIVE',version=version+1 WHERE id=(SELECT active_index_id FROM knowledge_document WHERE id=:doc) AND state='ACTIVE'")
                  .param("doc", doc)
                  .update();
              db.sql(
                      "UPDATE index_revision SET state='ACTIVE',activated_at=now(),version=version+1 WHERE id=:id")
                  .param("id", id)
                  .update();
              db.sql("UPDATE knowledge_document SET active_index_id=:index WHERE id=:doc")
                  .param("index", id)
                  .param("doc", doc)
                  .update();
              store.audit(
                  actor, rollback ? "INDEX_ROLLBACK" : "INDEX_ACTIVATE", id, input.reason());
              return Map.of("id", id, "state", "ACTIVE", "version", input.expectedVersion() + 1);
            }));
  }

  void inspectTarget(UUID id) {
    var r =
        store.one("SELECT to_jsonb(r)::text FROM index_revision r WHERE id=:id", Map.of("id", id));
    if (!model.equals(r.get("model"))
        || !Set.of("READY", "ACTIVE", "INACTIVE").contains(r.get("state")))
      throw ContentStore.problem(
          409,
          "RAG_INDEX_NOT_READY",
          "Target must be complete, authorized and match the running embedding model.");
    long missing =
        db.sql(
                "SELECT count(*) FROM knowledge_chunk k WHERE version_id=:version AND NOT EXISTS(SELECT FROM chunk_embedding e WHERE e.chunk_id=k.id AND e.index_revision_id=:index)")
            .param("version", UUID.fromString(r.get("version_id").toString()))
            .param("index", id)
            .query(Long.class)
            .single();
    if (missing != 0)
      throw ContentStore.problem(409, "RAG_INDEX_NOT_READY", "Missing vectors prevent index use.");
    var v =
        store.one(
            "SELECT (to_jsonb(v)||jsonb_build_object('source_id',d.source_id))::text FROM knowledge_document_version v JOIN knowledge_document d ON d.id=v.document_id WHERE v.id=:id",
            Map.of("id", UUID.fromString(r.get("version_id").toString())));
    store.state(v, "PUBLISHED");
    for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
      store.rights(UUID.fromString(v.get("source_id").toString()), use);
  }

  Map<String, Object> policy(Jwt actor, UUID key, String policy, Switch input) {
    if (!Set.of("exact-v1", "hybrid-rrf-v1").contains(policy))
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Unknown retrieval policy.");
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "retrieval-policy:" + policy,
            input,
            () -> {
              var row =
                  store.one("SELECT to_jsonb(c)::text FROM rag_control c FOR UPDATE", Map.of());
              store.version(row, "version", input.expectedVersion());
              if (policy.equals("hybrid-rrf-v1"))
                evaluation.requireGate(input.reportId(), input.gateId(), null);
              db.sql("UPDATE rag_control SET active_policy=:policy,version=version+1 WHERE id=true")
                  .param("policy", policy)
                  .update();
              store.audit(actor, "RETRIEVAL_POLICY", key, input.reason());
              return Map.of("active_policy", policy, "version", input.expectedVersion() + 1);
            }));
  }
}
