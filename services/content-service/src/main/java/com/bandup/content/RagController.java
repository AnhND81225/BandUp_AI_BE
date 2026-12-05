package com.bandup.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
class RagController {
  private final ContentController c;
  private final JdbcClient db;
  private final ObjectMapper json;
  final String model;

  RagController(
      ContentController c,
      JdbcClient db,
      ObjectMapper json,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String model) {
    this.c = c;
    this.db = db;
    this.json = json;
    this.model = model;
  }

  static final String ELIGIBLE =
      """
      v.state='PUBLISHED' AND r.state='ACTIVE' AND d.active_index_id=r.id AND s.rights_status='VERIFIED'
      AND s.checked_at IS NOT NULL AND (s.expires_at IS NULL OR s.expires_at>now())
      AND s.allowed_uses @> '["DISPLAY","TEACH","EMBED"]'::jsonb
      """;

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/index")
  @PreAuthorize(ContentController.PUBLISHER)
  @Transactional
  ResponseEntity<Map<String, Object>> index(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentController.Command input) {
    return ResponseEntity.accepted()
        .body(
            c.command(
                jwt,
                key,
                "index:" + versionId,
                input,
                () -> {
                  var v = c.lockedKnowledge(id, versionId);
                  c.version(v, "version", input.expectedVersion());
                  c.state(v, "APPROVED");
                  for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
                    c.rights(UUID.fromString(v.get("source_id").toString()), use);
                  UUID revision = UUID.randomUUID(), job = UUID.randomUUID();
                  db.sql(
                          "INSERT INTO index_revision(id,version_id,model,dimension,chunker_version,state) VALUES(:id,:version,:model,1536,'curated-v1','BUILDING')")
                      .param("id", revision)
                      .param("version", versionId)
                      .param("model", model)
                      .update();
                  db.sql(
                          "INSERT INTO ingestion_job(id,version_id,index_revision_id) VALUES(:id,:version,:index)")
                      .param("id", job)
                      .param("version", versionId)
                      .param("index", revision)
                      .update();
                  db.sql(
                          "UPDATE knowledge_document_version SET state='INDEXING',version=version+1 WHERE id=:id")
                      .param("id", versionId)
                      .update();
                  c.audit(jwt, "KNOWLEDGE_INDEX", versionId, input.reason());
                  return Map.of(
                      "id",
                      job,
                      "indexRevisionId",
                      revision,
                      "state",
                      "QUEUED",
                      "version",
                      input.expectedVersion() + 1);
                }));
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/publish")
  @PreAuthorize(ContentController.PUBLISHER)
  @Transactional
  Map<String, Object> publish(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentController.Command input) {
    return c.command(
        jwt,
        key,
        "index-publish:" + versionId,
        input,
        () -> {
          var v = c.lockedKnowledge(id, versionId);
          c.version(v, "version", input.expectedVersion());
          c.state(v, "INDEXING");
          for (String use : List.of("DISPLAY", "TEACH", "EMBED"))
            c.rights(UUID.fromString(v.get("source_id").toString()), use);
          var revision =
              c.one(
                  "SELECT to_jsonb(r)::text FROM index_revision r WHERE version_id=:version AND model=:model FOR UPDATE",
                  Map.of("version", versionId, "model", model));
          if (!revision.get("state").equals("READY"))
            throw error(
                409,
                "RAG_INDEX_NOT_READY",
                "The reviewed index is not complete. Inspect ingestion status before publication.");
          long missing =
              db.sql(
                      "SELECT count(*) FROM knowledge_chunk k WHERE version_id=:version AND NOT EXISTS(SELECT FROM chunk_embedding e WHERE e.chunk_id=k.id AND e.index_revision_id=:index)")
                  .param("version", versionId)
                  .param("index", UUID.fromString(revision.get("id").toString()))
                  .query(Long.class)
                  .single();
          if (missing != 0)
            throw error(409, "RAG_INDEX_NOT_READY", "Missing chunk vectors prevent publication.");
          db.sql("SELECT id FROM knowledge_document WHERE id=:id FOR UPDATE")
              .param("id", id)
              .query(UUID.class)
              .single();
          db.sql(
                  "UPDATE index_revision SET state='REVOKED' WHERE id=(SELECT active_index_id FROM knowledge_document WHERE id=:id)")
              .param("id", id)
              .update();
          db.sql("UPDATE index_revision SET state='ACTIVE',activated_at=now() WHERE id=:id")
              .param("id", UUID.fromString(revision.get("id").toString()))
              .update();
          db.sql("UPDATE knowledge_document SET active_index_id=:index WHERE id=:id")
              .param("index", UUID.fromString(revision.get("id").toString()))
              .param("id", id)
              .update();
          db.sql(
                  "UPDATE knowledge_document_version SET state='PUBLISHED',version=version+1 WHERE id=:id")
              .param("id", versionId)
              .update();
          c.audit(jwt, "KNOWLEDGE_PUBLISH", versionId, input.reason());
          return Map.of(
              "versionId",
              versionId,
              "state",
              "PUBLISHED",
              "version",
              input.expectedVersion() + 1,
              "retrievable",
              true);
        });
  }

  @PostMapping("/api/v1/admin/content/knowledge/sources/{id}/revoke")
  @PreAuthorize(ContentController.PUBLISHER)
  @Transactional
  Map<String, Object> revoke(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentController.Command input) {
    return c.command(
        jwt,
        key,
        "source-revoke:" + id,
        input,
        () -> {
          var source =
              c.one(
                  "SELECT to_jsonb(s)::text FROM source s WHERE id=:id FOR UPDATE",
                  Map.of("id", id));
          c.version(source, "revision", input.expectedVersion());
          db.sql("UPDATE source SET rights_status='REVOKED',revision=revision+1 WHERE id=:id")
              .param("id", id)
              .update();
          db.sql(
                  "UPDATE index_revision SET state='REVOKED' WHERE version_id IN(SELECT v.id FROM knowledge_document_version v JOIN knowledge_document d ON d.id=v.document_id WHERE d.source_id=:id)")
              .param("id", id)
              .update();
          c.audit(jwt, "SOURCE_REVOKE", id, input.reason());
          return Map.of("id", id, "state", "REVOKED", "version", input.expectedVersion() + 1);
        });
  }

  @GetMapping("/api/v1/admin/content/knowledge/ingestion-jobs")
  @PreAuthorize(ContentController.PUBLISHER)
  List<Map<String, Object>> jobs() {
    return c.rows(
        "SELECT to_jsonb(j)::text FROM ingestion_job j ORDER BY created_at DESC,id LIMIT 100",
        Map.of());
  }

  @PostMapping("/api/v1/admin/content/knowledge/ingestion-jobs/{id}/retry")
  @PreAuthorize(ContentController.PUBLISHER)
  @Transactional
  ResponseEntity<Map<String, Object>> retry(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody ContentController.Command input) {
    return ResponseEntity.accepted()
        .body(
            c.command(
                jwt,
                key,
                "ingest-retry:" + id,
                input,
                () -> {
                  var j =
                      c.one(
                          "SELECT to_jsonb(j)::text FROM ingestion_job j WHERE id=:id FOR UPDATE",
                          Map.of("id", id));
                  c.version(j, "version", input.expectedVersion());
                  if (!Set.of("FAILED", "CANCELLED").contains(j.get("state"))
                      || ((Number) j.get("attempts")).intValue() >= 3)
                    throw error(
                        409,
                        "AI_JOB_STATE_CONFLICT",
                        "Only an eligible failed ingestion may retry up to its attempt limit.");
                  db.sql(
                          "UPDATE ingestion_job SET state='QUEUED',lease_id=NULL,lease_until=NULL,error_code=NULL,version=version+1 WHERE id=:id")
                      .param("id", id)
                      .update();
                  c.audit(jwt, "INGEST_RETRY", id, input.reason());
                  return Map.of("id", id, "state", "QUEUED");
                }));
  }

  @GetMapping("/internal/content/items/{id}")
  Map<String, Object> exact(@PathVariable UUID id, @RequestParam UUID versionId) {
    return c.item(id, versionId);
  }

  record Query(
      @NotEmpty @Size(min = 1536, max = 1536) List<@NotNull Double> vector,
      @NotBlank String model,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 80) String skillId,
      @NotBlank @Size(max = 20) String language,
      @NotNull @Pattern(regexp = "ASSESSMENT|COACH|REVISION|SPEAKING_TEXT") String purpose,
      @NotNull @Pattern(regexp = "GUIDED|INDEPENDENT") String mode,
      @Min(1) @Max(6) int topK) {}

  @PostMapping("/internal/content/retrieval")
  Map<String, Object> retrieve(@Valid @RequestBody Query query) {
    long started = System.nanoTime();
    if (!model.equals(query.model()))
      throw error(
          422, "RAG_MODEL_MISMATCH", "Use the active reviewed embedding model and dimension.");
    if (!query.purpose().equals("ASSESSMENT") && !query.mode().equals("GUIDED"))
      throw error(403, "AI_HINTS_NOT_ALLOWED", "Hints and coaching require guided practice.");
    String vector = vector(query.vector());
    var hits =
        c.rows(
            """
            SELECT jsonb_build_object('chunkId',k.id,'documentVersionId',v.id,'indexRevisionId',r.id,'sourceId',s.id,'label',v.title,'sourceLabel',s.title,'sourceUrl',CASE WHEN s.uri LIKE 'https://%' THEN s.uri ELSE NULL END,'section',k.section,'text',k.text,'attribution',s.attribution)::text
            FROM chunk_embedding e JOIN knowledge_chunk k ON k.id=e.chunk_id JOIN index_revision r ON r.id=e.index_revision_id
            JOIN knowledge_document_version v ON v.id=k.version_id JOIN knowledge_document d ON d.id=v.document_id JOIN source s ON s.id=d.source_id
            """
                + " WHERE "
                + ELIGIBLE
                + " AND r.model=:model AND v.track=:track AND v.skill_id=:skill AND v.language=:language ORDER BY e.embedding <=> CAST(:vector AS vector),k.id LIMIT :limit",
            Map.of(
                "model",
                model,
                "track",
                query.track(),
                "skill",
                query.skillId(),
                "language",
                query.language(),
                "vector",
                vector,
                "limit",
                query.topK()));
    UUID id = UUID.randomUUID();
    var refs =
        hits.stream()
            .map(h ->
                Map.of(
                    "chunkId",
                    h.get("chunkId"),
                    "documentVersionId",
                    h.get("documentVersionId"),
                    "indexRevisionId",
                    h.get("indexRevisionId")))
            .toList();
    String state = hits.isEmpty() ? "NO_CONTEXT" : "FOUND";
    db.sql(
            "INSERT INTO retrieval_log(id,purpose,track,skill_id,model,hits,duration_ms,status) VALUES(:id,:purpose,:track,:skill,:model,CAST(:hits AS jsonb),:duration,:state)")
        .param("id", id)
        .param("purpose", query.purpose())
        .param("track", query.track())
        .param("skill", query.skillId())
        .param("model", model)
        .param("hits", json.writeValueAsString(refs))
        .param("duration", (System.nanoTime() - started) / 1000000)
        .param("state", state)
        .update();
    return Map.of(
        "retrievalId", id, "status", state, "model", model, "dimension", 1536, "hits", hits);
  }

  record Citation(@NotNull UUID chunkId, @NotNull UUID documentVersionId) {}

  record Verification(
      @NotNull UUID retrievalId, @NotEmpty @Size(max = 6) List<@Valid Citation> citations) {}

  @PostMapping("/internal/content/retrieval/verify")
  Map<String, Object> verify(@Valid @RequestBody Verification request) {
    var log =
        c.one(
            "SELECT to_jsonb(l)::text FROM retrieval_log l WHERE id=:id",
            Map.of("id", request.retrievalId()));
    var recorded = json.valueToTree(log.get("hits"));
    for (var citation : request.citations()) {
      boolean selected = false;
      for (var ref : recorded)
        if (citation.chunkId().toString().equals(ref.path("chunkId").asString())
            && citation
                .documentVersionId()
                .toString()
                .equals(ref.path("documentVersionId").asString())) selected = true;
      long eligible =
          db.sql(
                  "SELECT count(*) FROM knowledge_chunk k JOIN knowledge_document_version v ON v.id=k.version_id JOIN knowledge_document d ON d.id=v.document_id JOIN source s ON s.id=d.source_id JOIN index_revision r ON r.id=d.active_index_id WHERE "
                      + ELIGIBLE
                      + " AND k.id=:chunk AND v.id=:version AND r.model=:model")
              .param("chunk", citation.chunkId())
              .param("version", citation.documentVersionId())
              .param("model", model)
              .query(Long.class)
              .single();
      if (!selected || eligible != 1)
        throw error(
            422,
            "RAG_CITATION_INVALID",
            "The cited knowledge is no longer authorized. The response cannot be released as grounded.");
    }
    return Map.of("valid", true, "retrievalId", request.retrievalId());
  }

  record Batch(@NotEmpty @Size(max = 20) List<@Valid Verification> requests) {}

  @PostMapping("/internal/content/retrieval/verify-batch")
  Map<String, Object> batch(@Valid @RequestBody Batch input) {
    var checks = new LinkedHashMap<String, Boolean>();
    for (var request : input.requests()) {
      try {
        verify(request);
        checks.put(request.retrievalId().toString(), true);
      } catch (ContentProblem ex) {
        checks.put(request.retrievalId().toString(), false);
      }
    }
    return Map.of("validations", checks);
  }

  static String vector(List<Double> values) {
    if (values.size() != 1536
        || values.stream().anyMatch(v -> v == null || !Double.isFinite(v))
        || values.stream().allMatch(v -> v == 0))
      throw error(
          422, "RAG_VECTOR_INVALID", "Expected a finite nonzero vector with 1536 dimensions.");
    return values.toString();
  }

  private static ContentProblem error(int status, String code, String detail) {
    return new ContentProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
