package com.bandup.content.knowledge;

import com.bandup.content.persistence.ContentStore;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class KnowledgeLibrary {
  private final ContentStore store;
  private final KnowledgeDrafts drafts;
  private final KnowledgeParser parser;
  private final JdbcClient db;
  private final TransactionTemplate tx;

  KnowledgeLibrary(
      ContentStore store,
      KnowledgeDrafts drafts,
      KnowledgeParser parser,
      JdbcClient db,
      org.springframework.transaction.PlatformTransactionManager manager) {
    this.store = store;
    this.drafts = drafts;
    this.parser = parser;
    this.db = db;
    this.tx = new TransactionTemplate(manager);
  }

  Map<String, Object> importFile(Jwt actor, UUID key, KnowledgeDrafts.Import input) {
    tx.executeWithoutResult(s -> drafts.eligible(actor.getSubject(), input.metadata()));
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(input.base64());
    } catch (IllegalArgumentException ex) {
      throw ContentStore.problem(
          422, "KNOWLEDGE_IMPORT_INVALID", "Use a valid base64 file payload.");
    }
    var parsed = parser.parse(bytes, input.format());
    return finishImport(actor, key, input, bytes, parsed);
  }

  private Map<String, Object> finishImport(
      Jwt actor,
      UUID key,
      KnowledgeDrafts.Import input,
      byte[] bytes,
      KnowledgeParser.Parsed parsed) {
    String fingerprint =
        ContentStore.hash(
            store.json(input.metadata())
                + ":"
                + input.format()
                + ":"
                + ContentStore.hash(Base64.getEncoder().encodeToString(bytes)));
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "knowledge-import",
            Map.of("fingerprint", fingerprint),
            () -> {
              db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
                  .param("key", "import:" + actor.getSubject() + ":" + fingerprint)
                  .query(Object.class)
                  .single();
              var old =
                  store.rows(
                      """
                      SELECT jsonb_build_object('id',d.id,'versionId',v.id,'revision',v.revision,'state',v.state,'version',v.version,'duplicate',true)::text
                      FROM knowledge_import i JOIN knowledge_document_version v ON v.id=i.version_id JOIN knowledge_document d ON d.id=v.document_id
                      WHERE i.actor_id=:actor AND i.source_id=:source AND i.fingerprint=:hash
                      """,
                      Map.of(
                          "actor",
                          actor.getSubject(),
                          "source",
                          input.metadata().sourceId(),
                          "hash",
                          fingerprint));
              if (!old.isEmpty()) return old.getFirst();
              var result =
                  new LinkedHashMap<>(
                      drafts.create(
                          actor.getSubject(),
                          input.metadata(),
                          parsed,
                          "File import; rights verified, independent content review required"));
              UUID id = UUID.randomUUID();
              db.sql(
                      "INSERT INTO knowledge_import(id,actor_id,source_id,fingerprint,format,byte_size,version_id) VALUES(:id,:actor,:source,:hash,:format,:size,:version)")
                  .param("id", id)
                  .param("actor", actor.getSubject())
                  .param("source", input.metadata().sourceId())
                  .param("hash", fingerprint)
                  .param("format", input.format())
                  .param("size", bytes.length)
                  .param("version", UUID.fromString(result.get("versionId").toString()))
                  .update();
              result.put("importId", id);
              result.put("duplicate", false);
              return result;
            }));
  }

  private static final String VISIBLE =
      """
      FROM knowledge_document d JOIN knowledge_document_version v ON v.document_id=d.id
      JOIN index_revision r ON r.id=d.active_index_id AND r.version_id=v.id JOIN source s ON s.id=d.source_id
      WHERE %s
      """
          .formatted(ContentStore.ELIGIBLE + " AND v.publication_policy='INDEPENDENT_REVIEW'");

  Map<String, Object> list(String track, String skill, String query, UUID cursor, int limit) {
    if (!Set.of("Academic", "General Training").contains(track)
        || limit < 1
        || limit > 50
        || query != null && query.length() > 200)
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Check library filters.");
    var params = new HashMap<String, Object>();
    params.put("track", track);
    params.put("limit", limit + 1);
    String filters = " AND v.track=:track";
    if (skill != null && !skill.isBlank()) {
      filters += " AND v.skill_id=:skill";
      params.put("skill", skill);
    }
    if (query != null && !query.isBlank()) {
      filters +=
          " AND EXISTS(SELECT FROM knowledge_chunk k WHERE k.version_id=v.id AND k.search_vector @@ websearch_to_tsquery('simple',:query))";
      params.put("query", query);
    }
    if (cursor != null) {
      filters += " AND d.id>:cursor";
      params.put("cursor", cursor);
    }
    var rows =
        store.rows(
            """
            SELECT jsonb_build_object('id',d.id,'versionId',v.id,'title',v.title,'objective',v.objective,'skillId',v.skill_id,'track',v.track,'language',v.language,'attribution',s.attribution,'sourceLabel',s.title)::text
            """
                + VISIBLE
                + filters
                + " ORDER BY d.id LIMIT :limit",
            params);
    boolean more = rows.size() > limit;
    var items = rows.subList(0, Math.min(limit, rows.size()));
    var result = new LinkedHashMap<String, Object>();
    result.put("items", items);
    result.put("nextCursor", more ? items.getLast().get("id") : null);
    return result;
  }

  Map<String, Object> detail(UUID id) {
    return store.one(
        """
        SELECT jsonb_build_object('id',d.id,'versionId',v.id,'title',v.title,'objective',v.objective,'skillId',v.skill_id,'track',v.track,'language',v.language,
        'sourceId',s.id,'sourceLabel',s.title,'sourceUrl',CASE WHEN s.uri LIKE 'https://%' THEN s.uri ELSE NULL END,'attribution',s.attribution,
        'chunks',(SELECT jsonb_agg(jsonb_build_object('id',k.id,'section',k.section,'text',k.text) ORDER BY k.ordinal) FROM knowledge_chunk k WHERE k.version_id=v.id))::text
        """
            + VISIBLE
            + " AND d.id=:id",
        Map.of("id", id));
  }
}
