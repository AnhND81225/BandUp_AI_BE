package com.bandup.content.rag;

import com.bandup.content.persistence.ContentStore;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Both branches operate on the same authorized corpus before ranking. No private query is logged. */
@Service
public class RagSearch {
  private final ContentStore store;
  private final JdbcClient db;

  RagSearch(ContentStore store, JdbcClient db) {
    this.store = store;
    this.db = db;
  }

  private static final String CORPUS =
      """
      FROM chunk_embedding e JOIN knowledge_chunk k ON k.id=e.chunk_id
      JOIN index_revision r ON r.id=e.index_revision_id
      JOIN knowledge_document_version v ON v.id=k.version_id
      JOIN knowledge_document d ON d.id=v.document_id JOIN source s ON s.id=d.source_id
      WHERE v.state='PUBLISHED' AND r.version_id=v.id AND %s
      AND s.allowed_uses @> '["DISPLAY","TEACH","EMBED"]'::jsonb
      AND r.model=:model AND r.dimension=1536
      AND ((CAST(:target AS uuid) IS NULL AND r.id=d.active_index_id AND r.state='ACTIVE')
        OR (CAST(:target AS uuid) IS NOT NULL AND ((r.id=:target AND r.state IN ('READY','ACTIVE','INACTIVE'))
          OR (r.id=d.active_index_id AND r.state='ACTIVE'
            AND d.id<>(SELECT v2.document_id FROM index_revision r2 JOIN knowledge_document_version v2 ON v2.id=r2.version_id WHERE r2.id=:target)))))
      """
          .formatted(ContentStore.KNOWLEDGE_RIGHTS);

  List<Map<String, Object>> search(RagService.Query query, String policy, UUID target) {
    return execute(query, policy, target, null);
  }

  List<Map<String, Object>> rank(
      RagService.Query query, String policy, UUID target, Set<String> gold) {
    return execute(query, policy, target, gold);
  }

  private List<Map<String, Object>> execute(
      RagService.Query query, String policy, UUID target, Set<String> gold) {
    if (!Set.of("exact-v1", "hybrid-rrf-v1").contains(policy))
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Unknown retrieval policy.");
    var params = new HashMap<String, Object>();
    params.put("model", query.model());
    params.put("track", query.track());
    params.put("skill", query.skillId());
    params.put("language", query.language());
    params.put("vector", RagService.vector(query.vector()));
    params.put("limit", query.topK());
    params.put("target", target);
    String eligible =
        "SELECT k.id,k.search_vector,e.embedding "
            + CORPUS
            + " AND (v.general_context OR (v.track=:track AND v.skill_id=:skill)) AND (v.language=:language OR (v.general_context AND v.language='und'))";
    String ranked;
    if (policy.equals("hybrid-rrf-v1")) {
      if (query.queryText() == null || query.queryText().isBlank())
        throw ContentStore.problem(422, "VALIDATION_FAILED", "Hybrid requires bounded query text.");
      params.put("text", query.queryText());
      ranked =
          """
          WITH eligible AS MATERIALIZED (%s),
          vectors AS (SELECT id,row_number() OVER(ORDER BY embedding <=> CAST(:vector AS vector),id) rank FROM eligible ORDER BY embedding <=> CAST(:vector AS vector),id LIMIT 20),
          keywords AS (SELECT id,row_number() OVER(ORDER BY ts_rank_cd(search_vector,websearch_to_tsquery('simple',:text)) DESC,id) rank FROM eligible WHERE search_vector @@ websearch_to_tsquery('simple',:text) ORDER BY ts_rank_cd(search_vector,websearch_to_tsquery('simple',:text)) DESC,id LIMIT 20),
          scores AS (SELECT id,1.0/(60+rank) score FROM vectors UNION ALL SELECT id,1.0/(60+rank) FROM keywords),
          selected AS (SELECT id,sum(score) score FROM scores GROUP BY id ORDER BY sum(score) DESC,id LIMIT :limit)
          """
              .formatted(eligible);
    } else {
      ranked =
          "WITH eligible AS MATERIALIZED ("
              + eligible
              + "), selected AS (SELECT id,-(embedding <=> CAST(:vector AS vector)) score FROM eligible ORDER BY embedding <=> CAST(:vector AS vector),id LIMIT :limit) ";
    }
    // Evaluation needs the first hit beyond position ten, without releasing more text.
    if (gold != null) {
      params.remove("limit");
      params.put("gold", gold.isEmpty() ? List.of("") : List.copyOf(gold));
      return store.rows(
          ranked.replace(" LIMIT :limit", "")
              + """
              , positions AS (SELECT id,row_number() OVER(ORDER BY score DESC,id) AS n FROM selected),
              measured AS (SELECT id,n,min(n) FILTER(WHERE id::text IN (:gold)) OVER() first_hit FROM positions)
              SELECT jsonb_build_object('chunkId',id,'firstHit',first_hit)::text FROM measured WHERE n<=10 ORDER BY n
              """,
          params);
    }
    // Chunk text is released only after filtering; a single selected set prevents branch-specific
    // leaks.
    return store.rows(
        ranked
            + """
            SELECT jsonb_build_object('chunkId',k.id,'documentVersionId',v.id,'indexRevisionId',r.id,
            'sourceId',s.id,'label',v.title,'sourceLabel',s.title,'sourceUrl',CASE WHEN s.uri LIKE 'https://%' THEN s.uri ELSE NULL END,
            'section',k.section,'text',k.text,'attribution',s.attribution,'sourceStatus',s.rights_status,'publicationPolicy',v.publication_policy)::text
            FROM selected x JOIN knowledge_chunk k ON k.id=x.id JOIN knowledge_document_version v ON v.id=k.version_id
            JOIN knowledge_document d ON d.id=v.document_id JOIN source s ON s.id=d.source_id
            JOIN index_revision r ON r.version_id=v.id AND ((CAST(:target AS uuid) IS NOT NULL AND r.id=:target) OR (r.id=d.active_index_id AND (CAST(:target AS uuid) IS NULL OR d.id<>(SELECT v2.document_id FROM index_revision r2 JOIN knowledge_document_version v2 ON v2.id=r2.version_id WHERE r2.id=:target))))
            ORDER BY x.score DESC,k.id
            """,
        params);
  }

  String corpusHash(UUID target) {
    var params = new HashMap<String, Object>();
    params.put("target", target);
    // Includes source revision and expiry plus selected vectors; any rights/index change
    // invalidates a report.
    String snapshot =
        db.sql(
                """
                SELECT COALESCE(string_agg(concat_ws(':',r.id,r.model,r.dimension,v.content_hash,s.id,s.revision,s.expires_at,e.chunk_id,e.fingerprint),',' ORDER BY r.id,e.chunk_id),'EMPTY')
                FROM index_revision r JOIN knowledge_document_version v ON v.id=r.version_id JOIN knowledge_document d ON d.id=v.document_id
                JOIN source s ON s.id=d.source_id JOIN chunk_embedding e ON e.index_revision_id=r.id
                WHERE v.state='PUBLISHED' AND r.version_id=v.id AND %s AND s.allowed_uses @> '["DISPLAY","TEACH","EMBED"]'::jsonb
                AND ((CAST(:target AS uuid) IS NULL AND r.state='ACTIVE' AND r.id=d.active_index_id)
                  OR (CAST(:target AS uuid) IS NOT NULL AND (r.id=:target OR (r.state='ACTIVE' AND r.id=d.active_index_id AND d.id<>(SELECT v2.document_id FROM index_revision r2 JOIN knowledge_document_version v2 ON v2.id=r2.version_id WHERE r2.id=:target)))))
                """
                    .formatted(ContentStore.KNOWLEDGE_RIGHTS))
            .params(params)
            .query(String.class)
            .single();
    return ContentStore.hash(snapshot);
  }
}
