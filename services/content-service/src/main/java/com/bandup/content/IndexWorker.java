package com.bandup.content;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class IndexWorker {
  private final boolean enabled;
  private final ContentController c;
  private final JdbcClient db;
  private final ServiceHttp http;
  private final String ai;
  private final TransactionTemplate tx;

  IndexWorker(
      ContentController c,
      JdbcClient db,
      ServiceHttp http,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai,
      org.springframework.transaction.PlatformTransactionManager manager,
      @Value("${bandup.ingest.enabled:true}") boolean enabled) {
    this.enabled = enabled;
    this.c = c;
    this.db = db;
    this.http = http;
    this.ai = ai;
    this.tx = new TransactionTemplate(manager);
  }

  @Scheduled(fixedDelayString = "${bandup.ingest.delay-ms:2000}")
  void tick() {
    if (!enabled) return;
    try {
      runOne();
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(IndexWorker.class)
          .warn("Index storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  boolean runOne() {
    UUID lease = UUID.randomUUID();
    var job =
        tx.execute(status -> {
          var rows =
              c.rows(
                  "SELECT to_jsonb(j)::text FROM ingestion_job j WHERE state='QUEUED' OR (state='RUNNING' AND lease_until<now()) ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED",
                  Map.of());
          if (rows.isEmpty()) return null;
          var j = rows.getFirst();
          db.sql(
                  "UPDATE ingestion_job SET state='RUNNING',lease_id=:lease,lease_until=now()+interval '60 seconds',version=version+1 WHERE id=:id")
              .param("lease", lease)
              .param("id", UUID.fromString(j.get("id").toString()))
              .update();
          return j;
        });
    if (job == null) return false;
    UUID id = UUID.fromString(job.get("id").toString()),
        version = UUID.fromString(job.get("version_id").toString()),
        index = UUID.fromString(job.get("index_revision_id").toString());
    try {
      var revision =
          c.one("SELECT to_jsonb(r)::text FROM index_revision r WHERE id=:id", Map.of("id", index));
      var doc =
          c.one(
              "SELECT (to_jsonb(v)||jsonb_build_object('source_id',d.source_id))::text FROM knowledge_document_version v JOIN knowledge_document d ON d.id=v.document_id WHERE v.id=:id",
              Map.of("id", version));
      for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
        tx.executeWithoutResult(
            status -> c.rights(UUID.fromString(doc.get("source_id").toString()), use));
      var missing =
          c.rows(
              "SELECT to_jsonb(k)::text FROM knowledge_chunk k WHERE version_id=:version AND NOT EXISTS(SELECT FROM chunk_embedding e WHERE e.chunk_id=k.id AND index_revision_id=:index) ORDER BY ordinal LIMIT 1",
              Map.of("version", version, "index", index));
      if (!missing.isEmpty()) {
        var chunk = missing.getFirst();
        String fingerprint =
            ContentController.hash(
                chunk.get("text_hash") + ":curated-v1:" + revision.get("model") + ":1536");
        // One bounded chunk per lease; paid call is outside every database transaction.
        UUID callKey =
            UUID.nameUUIDFromBytes(
                (index + ":" + chunk.get("id") + ":" + job.get("attempts"))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var result =
            http.call(
                "POST",
                ai + "/internal/ai/embeddings",
                Map.of(
                    "id",
                    callKey,
                    "fingerprint",
                    fingerprint,
                    "text",
                    chunk.get("text"),
                    "model",
                    revision.get("model")));
        var values = c.json(result.get("vector"));
        List<Double> vector = new ArrayList<>();
        for (Object value : (List<?>) result.get("vector")) {
          if (!(value instanceof Number number))
            throw new IllegalStateException("RAG_VECTOR_INVALID");
          vector.add(number.doubleValue());
        }
        RagController.vector(vector);
        if (!revision.get("model").equals(result.get("model"))
            || ((Number) result.get("dimension")).intValue() != 1536)
          throw new IllegalStateException("RAG_MODEL_MISMATCH");
        tx.executeWithoutResult(status -> {
          // Recheck authoritative rights after provider completion and before committing vectors.
          for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
            c.rights(UUID.fromString(doc.get("source_id").toString()), use);
          var current =
              c.one(
                  "SELECT to_jsonb(j)::text FROM ingestion_job j WHERE id=:id FOR UPDATE",
                  Map.of("id", id));
          if (!lease.toString().equals(current.get("lease_id"))) return;
          db.sql(
                  "INSERT INTO chunk_embedding(chunk_id,index_revision_id,fingerprint,embedding,call_id) VALUES(:chunk,:index,:fingerprint,CAST(:vector AS vector),:call) ON CONFLICT DO NOTHING")
              .param("chunk", UUID.fromString(chunk.get("id").toString()))
              .param("index", index)
              .param("fingerprint", fingerprint)
              .param("vector", values)
              .param("call", UUID.fromString(result.get("callId").toString()))
              .update();
          db.sql(
                  "UPDATE ingestion_job SET state='QUEUED',lease_id=NULL,lease_until=NULL WHERE id=:id")
              .param("id", id)
              .update();
        });
      } else
        tx.executeWithoutResult(status -> {
          db.sql("UPDATE index_revision SET state='READY' WHERE id=:id AND state='BUILDING'")
              .param("id", index)
              .update();
          db.sql(
                  "UPDATE ingestion_job SET state='COMPLETED',lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id AND lease_id=:lease")
              .param("id", id)
              .param("lease", lease)
              .update();
        });
    } catch (Exception ex) {
      String code = ex instanceof ContentProblem p ? p.code : "RAG_INGESTION_FAILED";
      db.sql(
              "UPDATE ingestion_job SET state='FAILED',attempts=attempts+1,error_code=:error,lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id AND lease_id=:lease")
          .param("error", code)
          .param("id", id)
          .param("lease", lease)
          .update();
      org.slf4j.LoggerFactory.getLogger(IndexWorker.class)
          .warn("Index job retained: code={}, type={}", code, ex.getClass().getSimpleName());
    }
    return true;
  }
}
