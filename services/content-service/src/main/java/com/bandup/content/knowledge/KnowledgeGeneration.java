package com.bandup.content.knowledge;

import com.bandup.content.client.ServiceHttp;
import com.bandup.content.curation.dto.ContentRequests;
import com.bandup.content.exception.ContentProblem;
import com.bandup.content.persistence.ContentStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class KnowledgeGeneration {
  public record Request(
      @NotNull @Valid KnowledgeDrafts.Metadata metadata,
      @NotEmpty @Size(max = 3) List<@NotNull UUID> chunkIds,
      @com.fasterxml.jackson.annotation.JsonInclude(
              com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          Boolean diagnostic) {
    public Request(KnowledgeDrafts.Metadata metadata, List<UUID> chunkIds) {
      this(metadata, chunkIds, null);
    }
  }

  private final ContentStore store;
  private final KnowledgeDrafts drafts;
  private final KnowledgeParser parser;
  private final JdbcClient db;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final ServiceHttp http;
  private final String ai;
  private final boolean enabled;

  KnowledgeGeneration(
      ContentStore store,
      KnowledgeDrafts drafts,
      KnowledgeParser parser,
      JdbcClient db,
      ObjectMapper json,
      org.springframework.transaction.PlatformTransactionManager manager,
      ServiceHttp http,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai,
      @Value("${bandup.generation.enabled:true}") boolean enabled) {
    this.store = store;
    this.drafts = drafts;
    this.parser = parser;
    this.db = db;
    this.json = json;
    this.tx = new TransactionTemplate(manager);
    this.http = http;
    this.ai = ai;
    this.enabled = enabled;
  }

  Map<String, Object> enqueue(Jwt actor, UUID key, Request input) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "knowledge-generate",
            input,
            () -> {
              drafts.eligible(actor.getSubject(), input.metadata());
              context(input);
              UUID id = UUID.randomUUID();
              db.sql(
                      "INSERT INTO knowledge_generation_job(id,actor_id,reviewer_id,request) VALUES(:id,:actor,:reviewer,CAST(:request AS jsonb))")
                  .param("id", id)
                  .param("actor", actor.getSubject())
                  .param("reviewer", input.metadata().reviewerId())
                  .param("request", store.json(input))
                  .update();
              drafts.audit(
                  actor.getSubject(),
                  "GENERATION_ENQUEUE",
                  id,
                  "Reviewed source evidence; draft-only generation requested");
              return Map.of("id", id, "state", "QUEUED", "version", 0);
            }));
  }

  List<Map<String, Object>> list(Jwt actor) {
    return store.rows(
        """
        SELECT ((to_jsonb(j)-'request'-'lease_id'-'provenance') || CASE WHEN j.request->>'diagnostic'='true'
          THEN jsonb_build_object('diagnostic',true) ELSE jsonb_build_object('provenance',j.provenance) END)::text FROM knowledge_generation_job j
        WHERE actor_id=:actor OR reviewer_id=:actor OR (:publisher AND state='COMPLETED') ORDER BY created_at DESC,id LIMIT 100
        """,
        Map.of("actor", actor.getSubject(), "publisher", store.publisher(actor)));
  }

  Map<String, Object> retry(Jwt actor, UUID id, UUID key, ContentRequests.Command input) {
    return tx.execute(s ->
        store.command(
            actor,
            key,
            "generation-retry:" + id,
            input,
            () -> {
              var job =
                  store.one(
                      "SELECT to_jsonb(j)::text FROM knowledge_generation_job j WHERE id=:id AND actor_id=:actor FOR UPDATE",
                      Map.of("id", id, "actor", actor.getSubject()));
              store.version(job, "version", input.expectedVersion());
              store.state(job, "FAILED");
              if (((Number) job.get("attempts")).intValue() >= 3)
                throw ContentStore.problem(
                    409, "AI_JOB_STATE_CONFLICT", "Generation retry limit reached.");
              db.sql(
                      "UPDATE knowledge_generation_job SET state='QUEUED',error_code=NULL,version=version+1 WHERE id=:id")
                  .param("id", id)
                  .update();
              store.audit(actor, "GENERATION_RETRY", id, input.reason());
              return Map.of("id", id, "state", "QUEUED", "version", input.expectedVersion() + 1);
            }));
  }

  private List<Map<String, Object>> context(Request input) {
    if (Boolean.TRUE.equals(input.diagnostic())
        && (!"en".equals(input.metadata().language())
            || !db.sql("SELECT objective_measurement_eligible FROM skill WHERE id=:skill")
                .param("skill", input.metadata().skillId())
                .query(Boolean.class)
                .optional()
                .orElse(false)))
      throw ContentStore.problem(
          422, "VALIDATION_FAILED", "Choose an eligible English diagnostic skill.");
    store.rights(input.metadata().sourceId(), "GENERATE");
    var hits = new ArrayList<Map<String, Object>>();
    if (new HashSet<>(input.chunkIds()).size() != input.chunkIds().size())
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Duplicate generation evidence.");
    for (UUID id : input.chunkIds()) {
      var chunk =
          store.one(
              """
              SELECT jsonb_build_object('chunkId',k.id,'documentVersionId',v.id,'text',k.text)::text
              FROM knowledge_chunk k JOIN knowledge_document_version v ON v.id=k.version_id
              JOIN knowledge_document d ON d.id=v.document_id JOIN index_revision r ON r.id=d.active_index_id JOIN source s ON s.id=d.source_id
              WHERE %s AND k.id=:id AND d.source_id=:source AND v.track=:track AND v.skill_id=:skill AND v.language=:language
              AND length(k.text)<=4000
              """
                  .formatted(ContentStore.ELIGIBLE),
              Map.of(
                  "id",
                  id,
                  "source",
                  input.metadata().sourceId(),
                  "track",
                  input.metadata().track(),
                  "skill",
                  input.metadata().skillId(),
                  "language",
                  input.metadata().language()));
      hits.add(chunk);
    }
    return hits;
  }

  public Map<String, Object> proposal(String author, UUID id) {
    var row =
        store.one(
            """
            SELECT jsonb_build_object('request',request,'proposal',provenance->'draft','mode',provenance->>'providerMode')::text
            FROM knowledge_generation_job WHERE id=:id AND actor_id=:author AND state='COMPLETED'
            AND request->>'diagnostic'='true' AND provenance->>'promptVersion'='diagnostic-draft-v1'
            """,
            Map.of("id", id, "author", author));
    var request = json.treeToValue(json.valueToTree(row.get("request")), Request.class);
    drafts.eligible(author, request.metadata());
    context(request);
    return Map.of(
        "metadata", request.metadata(), "proposal", row.get("proposal"), "mode", row.get("mode"));
  }

  @Scheduled(fixedDelayString = "${bandup.generation.delay-ms:2500}")
  void tick() {
    if (!enabled) return;
    try {
      runOne();
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(getClass())
          .warn("Generation storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  public boolean runOne() {
    UUID lease = UUID.randomUUID();
    var job =
        tx.execute(s -> {
          var rows =
              store.rows(
                  "SELECT to_jsonb(j)::text FROM knowledge_generation_job j WHERE state='QUEUED' OR (state='RUNNING' AND lease_until<now()) ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED",
                  Map.of());
          if (rows.isEmpty()) return null;
          var row = rows.getFirst();
          db.sql(
                  "UPDATE knowledge_generation_job SET state='RUNNING',lease_id=:lease,lease_until=now()+interval '60 seconds',version=version+1 WHERE id=:id")
              .param("lease", lease)
              .param("id", UUID.fromString(row.get("id").toString()))
              .update();
          return row;
        });
    if (job == null) return false;
    UUID id = UUID.fromString(job.get("id").toString());
    try {
      var request = json.treeToValue(json.valueToTree(job.get("request")), Request.class);
      var sources = tx.execute(s -> context(request));
      boolean diagnostic = Boolean.TRUE.equals(request.diagnostic());
      var payload = new LinkedHashMap<String, Object>();
      payload.put("id", id);
      payload.put("skillId", request.metadata().skillId());
      payload.put("track", request.metadata().track());
      payload.put("objective", request.metadata().objective());
      payload.put("sources", sources);
      if (diagnostic) payload.put("diagnostic", true);
      var response = http.call("POST", ai + "/internal/ai/knowledge-generations", payload);
      if (!Set.of("SIMULATED", "OPENAI").contains(Objects.toString(response.get("providerMode")))
          || !(diagnostic ? "diagnostic-draft-v1" : "knowledge-draft-v1")
              .equals(response.get("promptVersion"))
          || !(response.get("model") instanceof String responseModel)
          || responseModel.isBlank()
          || responseModel.length() > 120)
        throw ContentStore.problem(
            422, "CONTENT_GENERATION_INVALID", "Generation provenance is incomplete.");
      UUID.fromString(Objects.toString(response.get("callId")));
      var output = json.valueToTree(response.get("draft"));
      StringBuilder markdown = new StringBuilder();
      if (!output.path("sections").isArray()
          || output.path("sections").isEmpty()
          || output.path("sections").size() > 6)
        throw ContentStore.problem(
            422, "CONTENT_GENERATION_INVALID", "Generated sections are missing.");
      for (var section : output.path("sections")) {
        String heading = section.path("section").asString("");
        String text = section.path("text").asString("");
        String quote = section.path("quote").asString("");
        boolean supported =
            sources.stream()
                .anyMatch(src ->
                    src.get("chunkId").toString().equals(section.path("chunkId").asString())
                        && src.get("documentVersionId")
                            .toString()
                            .equals(section.path("documentVersionId").asString())
                        && !quote.isBlank()
                        && src.get("text").toString().contains(quote));
        if (heading.isBlank()
            || heading.length() > 200
            || heading.contains("\n")
            || text.isBlank()
            || text.length() > 4000
            || !supported)
          throw ContentStore.problem(
              422, "CONTENT_GENERATION_INVALID", "Generated evidence/section validation failed.");
        markdown
            .append("## ")
            .append(heading)
            .append("\n\n")
            .append(text)
            .append("\n\nSource excerpt: ")
            .append(quote)
            .append("\n\n");
      }
      var parsed =
          parser.parse(markdown.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), "md");
      tx.executeWithoutResult(s -> {
        var current =
            store.one(
                "SELECT to_jsonb(j)::text FROM knowledge_generation_job j WHERE id=:id FOR UPDATE",
                Map.of("id", id));
        if (!lease.toString().equals(current.get("lease_id"))
            || !"RUNNING".equals(current.get("state"))) return;
        context(request); // rights and publication rechecked after paid IO, before immutable draft
        // creation.
        if (diagnostic) {
          db.sql(
                  "UPDATE knowledge_generation_job SET state='COMPLETED',provenance=CAST(:value AS jsonb),lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id")
              .param("id", id)
              .param("value", store.json(response))
              .update();
          return;
        }
        var result =
            drafts.create(
                job.get("actor_id").toString(),
                request.metadata(),
                parsed,
                "AI-generated; exact evidence checked; semantic correctness and publication require independent human review");
        db.sql(
                "UPDATE knowledge_generation_job SET state='COMPLETED',version_id=:draft,provenance=CAST(:provenance AS jsonb),lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id")
            .param("id", id)
            .param("draft", UUID.fromString(result.get("versionId").toString()))
            .param("provenance", store.json(response))
            .update();
      });
    } catch (Exception ex) {
      String code = ex instanceof ContentProblem p ? p.code : "CONTENT_GENERATION_FAILED";
      db.sql(
              "UPDATE knowledge_generation_job SET state='FAILED',error_code=:code,attempts=attempts+1,lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id AND lease_id=:lease")
          .param("id", id)
          .param("lease", lease)
          .param("code", code)
          .update();
      org.slf4j.LoggerFactory.getLogger(getClass())
          .warn("Generation retained: code={}, type={}", code, ex.getClass().getSimpleName());
    }
    return true;
  }
}
