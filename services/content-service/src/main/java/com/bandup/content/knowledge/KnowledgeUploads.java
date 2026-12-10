package com.bandup.content.knowledge;

import com.bandup.content.persistence.ContentStore;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Publisher-owned files enter the shared corpus only after complete, validated indexing. */
@Service
class KnowledgeUploads {
  record Upload(
      @NotBlank @Size(max = 200) @Pattern(regexp = "[^/\\\\\\p{Cntrl}]+") String fileName,
      @NotNull @Pattern(regexp = "txt|md|pdf") String format,
      @NotBlank @Size(max = 6990510) String base64) {}

  private final ContentStore store;
  private final JdbcClient db;
  private final KnowledgeParser parser;
  private final KnowledgeDrafts drafts;
  private final TransactionTemplate tx;
  private final String model;

  KnowledgeUploads(
      ContentStore store,
      JdbcClient db,
      KnowledgeParser parser,
      KnowledgeDrafts drafts,
      org.springframework.transaction.PlatformTransactionManager manager,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String model) {
    this.store = store;
    this.db = db;
    this.parser = parser;
    this.drafts = drafts;
    this.tx = new TransactionTemplate(manager);
    this.model = model;
  }

  Map<String, Object> upload(Jwt actor, UUID key, Upload input) {
    if (!input.fileName().toLowerCase(Locale.ROOT).endsWith("." + input.format()))
      throw ContentStore.problem(
          422, "KNOWLEDGE_IMPORT_INVALID", "Choose a file with a matching supported extension.");
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(input.base64());
    } catch (IllegalArgumentException error) {
      throw ContentStore.problem(
          422, "KNOWLEDGE_IMPORT_INVALID", "Use a valid base64 file payload.");
    }
    var parsed = parser.parse(bytes, input.format());
    String fingerprint =
        ContentStore.hash(
            input.fileName() + ":" + input.format() + ":" + ContentStore.hash(parsed.text()));
    UUID source = UUID.randomUUID();
    var saved =
        tx.execute(s ->
            store.command(
                actor,
                key,
                "direct-knowledge-upload",
                Map.of("fingerprint", fingerprint),
                () -> {
                  db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
                      .param("key", "direct-upload:" + actor.getSubject() + ":" + fingerprint)
                      .query(Object.class)
                      .single();
                  var old =
                      store.rows(
                          "SELECT jsonb_build_object('id',d.id)::text FROM knowledge_import i JOIN knowledge_document_version v ON v.id=i.version_id JOIN knowledge_document d ON d.id=v.document_id JOIN source s ON s.id=d.source_id WHERE i.actor_id=:actor AND i.fingerprint=:hash AND v.publication_policy='ADMIN_UPLOAD' AND s.rights_status<>'REVOKED'",
                          Map.of("actor", actor.getSubject(), "hash", fingerprint));
                  if (!old.isEmpty()) return Map.of("id", old.getFirst().get("id"));
                  UUID document = UUID.randomUUID(),
                      version = UUID.randomUUID(),
                      index = UUID.randomUUID(),
                      job = UUID.randomUUID();
                  db.sql(
                          "INSERT INTO source(id,uri,title,author,rights_status,license,terms,allowed_uses,permission_ref,attribution,created_by) VALUES(:id,:uri,:title,'Administrator upload','ADMIN_UPLOADED','Not independently verified','Admin-upload-v1: shared learner-support context without independent source/content review','[\"DISPLAY\",\"TEACH\",\"EMBED\"]'::jsonb,'owner-policy:admin-upload-v1',:title,:actor)")
                      .param("id", source)
                      .param("uri", "urn:bandup:upload:" + source)
                      .param("title", input.fileName())
                      .param("actor", actor.getSubject())
                      .update();
                  db.sql("INSERT INTO knowledge_document(id,source_id) VALUES(:id,:source)")
                      .param("id", document)
                      .param("source", source)
                      .update();
                  db.sql(
                          "INSERT INTO knowledge_document_version(id,document_id,revision,skill_id,track,language,title,objective,markdown,content_hash,chunker_version,state,author_id,reviewer_id,publication_policy,general_context) VALUES(:id,:doc,1,NULL,'Academic','und',:title,'General supporting knowledge',:text,:hash,'semantic-v1','INDEXING',:actor,NULL,'ADMIN_UPLOAD',true)")
                      .param("id", version)
                      .param("doc", document)
                      .param("title", input.fileName())
                      .param("text", parsed.text())
                      .param("hash", fingerprint)
                      .param("actor", actor.getSubject())
                      .update();
                  drafts.storeChunks(version, parsed);
                  db.sql(
                          "INSERT INTO index_revision(id,version_id,model,dimension,chunker_version,state) VALUES(:id,:version,:model,1536,'semantic-v1','BUILDING')")
                      .param("id", index)
                      .param("version", version)
                      .param("model", model)
                      .update();
                  db.sql(
                          "INSERT INTO ingestion_job(id,version_id,index_revision_id) VALUES(:id,:version,:index)")
                      .param("id", job)
                      .param("version", version)
                      .param("index", index)
                      .update();
                  db.sql(
                          "INSERT INTO knowledge_import(id,actor_id,source_id,fingerprint,format,byte_size,version_id) VALUES(:id,:actor,:source,:hash,:format,:size,:version)")
                      .param("id", UUID.randomUUID())
                      .param("actor", actor.getSubject())
                      .param("source", source)
                      .param("hash", fingerprint)
                      .param("format", input.format())
                      .param("size", bytes.length)
                      .param("version", version)
                      .update();
                  store.audit(
                      actor,
                      "KNOWLEDGE_DIRECT_UPLOAD",
                      document,
                      "Admin-upload-v1; auto-publish after complete indexing; no independent review recorded");
                  return Map.of("id", document);
                }));
    return status(UUID.fromString(saved.get("id").toString()));
  }

  // ponytail: latest 100 uploads; add a cursor when operators need older upload history.
  List<Map<String, Object>> list() {
    return store.rows(
        "SELECT "
            + STATUS
            + JOINS
            + " WHERE v.publication_policy='ADMIN_UPLOAD' ORDER BY v.created_at DESC,d.id LIMIT 100",
        Map.of());
  }

  private Map<String, Object> status(UUID id) {
    return store.one(
        "SELECT " + STATUS + JOINS + " WHERE d.id=:id AND v.publication_policy='ADMIN_UPLOAD'",
        Map.of("id", id));
  }

  private static final String JOINS =
      " FROM knowledge_document d JOIN source s ON s.id=d.source_id JOIN knowledge_document_version v ON v.document_id=d.id JOIN index_revision r ON r.version_id=v.id AND r.id=COALESCE(d.active_index_id,(SELECT next.id FROM index_revision next WHERE next.version_id=v.id ORDER BY next.revision DESC LIMIT 1)) JOIN ingestion_job j ON j.index_revision_id=r.id";
  private static final String STATUS =
      "jsonb_build_object('id',d.id,'fileName',v.title,'sourceId',s.id,'sourceVersion',s.revision,'versionId',v.id,'jobId',j.id,'jobVersion',j.version,'indexId',r.id,'state',CASE WHEN s.rights_status='REVOKED' OR r.state='REVOKED' THEN 'REMOVED' WHEN j.state IN ('FAILED','CANCELLED') THEN 'FAILED' WHEN v.state='PUBLISHED' AND r.state='ACTIVE' AND d.active_index_id=r.id AND j.state='COMPLETED' THEN 'AVAILABLE' ELSE 'PROCESSING' END,'jobState',j.state,'errorCode',j.error_code,'chunkCount',(SELECT count(*) FROM knowledge_chunk k WHERE k.version_id=v.id),'indexedChunks',(SELECT count(*) FROM chunk_embedding e WHERE e.index_revision_id=r.id),'createdAt',v.created_at,'publicationPolicy',v.publication_policy)::text";
}
