package com.bandup.content.rag;

import com.bandup.content.client.ServiceHttp;
import com.bandup.content.exception.ContentProblem;
import com.bandup.content.persistence.ContentStore;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class IndexWorker {
  private record Lease(UUID id, UUID version, UUID index, UUID token, int attempt) {}

  private record Index(UUID id, String model, String chunker, UUID source) {}

  private record Chunk(UUID id, String text, String hash) {}

  private final boolean enabled;
  private final ContentStore store;
  private final JdbcClient db;
  private final ServiceHttp http;
  private final String ai, model;
  private final TransactionTemplate tx;

  IndexWorker(
      ContentStore store,
      JdbcClient db,
      ServiceHttp http,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai,
      org.springframework.transaction.PlatformTransactionManager manager,
      @Value("${bandup.ingest.enabled:true}") boolean enabled,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String model) {
    this.enabled = enabled;
    this.store = store;
    this.db = db;
    this.http = http;
    this.ai = ai;
    this.model = model;
    this.tx = new TransactionTemplate(manager);
  }

  @Scheduled(fixedDelayString = "${bandup.ingest.delay-ms:2000}")
  void tick() {
    if (!enabled) return;
    try {
      runOne();
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(getClass())
          .warn("Index storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  public boolean runOne() {
    Lease lease = claim();
    if (lease == null) return false;
    try {
      Index index = tx.execute(s -> authorizedIndex(lease));
      var missing =
          db.sql(
                  """
                  SELECT k.id,k.text,k.text_hash FROM knowledge_chunk k WHERE version_id=:version
                  AND NOT EXISTS(SELECT FROM chunk_embedding e WHERE e.chunk_id=k.id AND e.index_revision_id=:index)
                  ORDER BY ordinal LIMIT 1
                  """)
              .param("version", lease.version())
              .param("index", lease.index())
              .query((r, n) ->
                  new Chunk(
                      r.getObject("id", UUID.class), r.getString("text"), r.getString("text_hash")))
              .optional();
      if (missing.isEmpty()) finish(lease);
      else {
        Chunk chunk = missing.get();
        String fingerprint =
            ContentStore.hash(chunk.hash() + ":" + index.chunker() + ":" + index.model() + ":1536");
        UUID key =
            UUID.nameUUIDFromBytes(
                (lease.index() + ":" + chunk.id() + ":" + lease.attempt())
                    .getBytes(StandardCharsets.UTF_8));
        // One bounded provider operation, outside the claim/commit database transactions.
        var result =
            http.call(
                "POST",
                ai + "/internal/ai/embeddings",
                Map.of(
                    "id",
                    key,
                    "fingerprint",
                    fingerprint,
                    "text",
                    chunk.text(),
                    "model",
                    index.model(),
                    "chunkerVersion",
                    index.chunker()));
        String vector = validatedVector(index, result);
        commitChunk(
            lease, chunk, fingerprint, vector, UUID.fromString(result.get("callId").toString()));
      }
    } catch (Exception ex) {
      fail(lease, ex);
    }
    return true;
  }

  private Lease claim() {
    return tx.execute(s -> {
      UUID token = UUID.randomUUID();
      var rows =
          db.sql(
                  """
                  SELECT id,version_id,index_revision_id,attempts FROM ingestion_job
                  WHERE state='QUEUED' OR (state='RUNNING' AND lease_until<now())
                  ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                  """)
              .query((r, n) ->
                  new Lease(
                      r.getObject("id", UUID.class),
                      r.getObject("version_id", UUID.class),
                      r.getObject("index_revision_id", UUID.class),
                      token,
                      r.getInt("attempts")))
              .list();
      if (rows.isEmpty()) return null;
      Lease lease = rows.getFirst();
      db.sql(
              "UPDATE ingestion_job SET state='RUNNING',lease_id=:lease,lease_until=now()+interval '60 seconds',version=version+1 WHERE id=:id")
          .param("id", lease.id())
          .param("lease", token)
          .update();
      return lease;
    });
  }

  private Index authorizedIndex(Lease lease) {
    var index =
        db.sql(
                """
                SELECT r.id,r.model,r.chunker_version,d.source_id FROM index_revision r
                JOIN knowledge_document_version v ON v.id=r.version_id JOIN knowledge_document d ON d.id=v.document_id
                WHERE r.id=:id AND r.state='BUILDING' AND v.state IN ('INDEXING','PUBLISHED')
                """)
            .param("id", lease.index())
            .query((r, n) ->
                new Index(
                    r.getObject("id", UUID.class),
                    r.getString("model"),
                    r.getString("chunker_version"),
                    r.getObject("source_id", UUID.class)))
            .optional()
            .orElseThrow(() ->
                ContentStore.problem(
                    409, "RAG_INDEX_NOT_READY", "Index is revoked or no longer building."));
    if (!model.equals(index.model()))
      throw ContentStore.problem(
          422, "RAG_MODEL_MISMATCH", "Resume with the matching reviewed embedding configuration.");
    for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
      store.knowledgeRights(index.source(), use);
    return index;
  }

  private boolean owns(Lease lease) {
    return db.sql(
            "SELECT id FROM ingestion_job WHERE id=:id AND lease_id=:lease AND state='RUNNING' AND lease_until>now() FOR UPDATE")
        .param("id", lease.id())
        .param("lease", lease.token())
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  private String validatedVector(Index index, Map<String, Object> result) {
    if (!index.model().equals(result.get("model"))
        || !(result.get("dimension") instanceof Number n)
        || n.intValue() != 1536
        || !(result.get("vector") instanceof List<?> values))
      throw ContentStore.problem(422, "RAG_MODEL_MISMATCH", "Invalid embedding model/dimension.");
    List<Double> vector = new ArrayList<>();
    for (Object value : values) {
      if (!(value instanceof Number number))
        throw ContentStore.problem(422, "RAG_VECTOR_INVALID", "Invalid vector value.");
      vector.add(number.doubleValue());
    }
    return RagService.vector(vector);
  }

  private void commitChunk(Lease lease, Chunk chunk, String fingerprint, String vector, UUID call) {
    tx.executeWithoutResult(s -> {
      if (!owns(lease)) return;
      authorizedIndex(lease); // Authoritative rights and revision state after provider IO.
      db.sql(
              "INSERT INTO chunk_embedding(chunk_id,index_revision_id,fingerprint,embedding,call_id) VALUES(:chunk,:index,:fingerprint,CAST(:vector AS vector),:call) ON CONFLICT(chunk_id,index_revision_id) DO NOTHING")
          .param("chunk", chunk.id())
          .param("index", lease.index())
          .param("fingerprint", fingerprint)
          .param("vector", vector)
          .param("call", call)
          .update();
      db.sql("UPDATE ingestion_job SET state='QUEUED',lease_id=NULL,lease_until=NULL WHERE id=:id")
          .param("id", lease.id())
          .update();
    });
  }

  private void finish(Lease lease) {
    tx.executeWithoutResult(s -> {
      db.sql("SELECT id FROM rag_control FOR UPDATE").query(Boolean.class).single();
      if (!owns(lease)) return;
      authorizedIndex(lease);
      db.sql(
              "UPDATE index_revision SET state='READY',version=version+1 WHERE id=:id AND state='BUILDING'")
          .param("id", lease.index())
          .update();
      publishInitialUpload(lease);
      db.sql(
              "UPDATE ingestion_job SET state='COMPLETED',lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id")
          .param("id", lease.id())
          .update();
    });
  }

  private void publishInitialUpload(Lease lease) {
    var uploads =
        store.rows(
            "SELECT jsonb_build_object('id',d.id,'author',v.author_id)::text FROM knowledge_document d JOIN knowledge_document_version v ON v.document_id=d.id WHERE v.id=:version AND v.publication_policy='ADMIN_UPLOAD' AND v.state='INDEXING' AND d.active_index_id IS NULL FOR UPDATE OF d,v",
            Map.of("version", lease.version()));
    if (uploads.isEmpty()) return;
    var upload = uploads.getFirst();
    db.sql(
            "UPDATE index_revision SET state='ACTIVE',activated_at=now(),version=version+1 WHERE id=:id AND state='READY'")
        .param("id", lease.index())
        .update();
    db.sql("UPDATE knowledge_document SET active_index_id=:index WHERE id=:doc")
        .param("index", lease.index())
        .param("doc", UUID.fromString(upload.get("id").toString()))
        .update();
    db.sql(
            "UPDATE knowledge_document_version SET state='PUBLISHED',version=version+1 WHERE id=:version")
        .param("version", lease.version())
        .update();
    db.sql(
            "INSERT INTO content_audit(id,actor_id,operation,target_id,reason) VALUES(:id,:actor,'KNOWLEDGE_UPLOAD_AVAILABLE',:target,'Complete initial index automatically published under admin-upload-v1; no independent review')")
        .param("id", UUID.randomUUID())
        .param("actor", upload.get("author"))
        .param("target", lease.version())
        .update();
  }

  private void fail(Lease lease, Exception ex) {
    String code = ex instanceof ContentProblem p ? p.code : "RAG_INGESTION_FAILED";
    db.sql(
            "UPDATE ingestion_job SET state='FAILED',attempts=attempts+1,error_code=:error,lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id AND lease_id=:lease")
        .param("id", lease.id())
        .param("lease", lease.token())
        .param("error", code)
        .update();
    org.slf4j.LoggerFactory.getLogger(getClass())
        .warn("Index job retained: code={}, type={}", code, ex.getClass().getSimpleName());
  }
}
