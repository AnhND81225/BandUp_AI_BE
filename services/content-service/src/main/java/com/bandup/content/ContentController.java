package com.bandup.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@Transactional
class ContentController {
  private final JdbcClient db;
  private final ObjectMapper mapper;

  ContentController(JdbcClient db, ObjectMapper mapper) {
    this.db = db;
    this.mapper = mapper;
  }

  static final String AUTHOR =
      "hasRole('CONTENT_AUTHOR') and hasAuthority('PERM_KNOWLEDGE_AUTHOR')";
  static final String REVIEWER =
      "hasRole('CONTENT_REVIEWER') and hasAuthority('PERM_KNOWLEDGE_REVIEWER')";
  static final String PUBLISHER = "hasAuthority('PERM_KNOWLEDGE_PUBLISHER')";
  static final String EDITORS = AUTHOR + " or " + REVIEWER + " or " + PUBLISHER;
  static final String RIGHTS =
      "s.rights_status='VERIFIED' AND s.checked_at IS NOT NULL AND (s.expires_at IS NULL OR s.expires_at>now())";

  record SourceInput(
      @NotBlank @Size(max = 1000) String uri,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 200) String author,
      @NotEmpty @Size(max = 4)
          Set<@Pattern(regexp = "DISPLAY|TEACH|EMBED|GENERATE") String> allowedUses,
      @NotBlank @Size(max = 200) String license,
      @NotBlank @Size(max = 2000) String terms,
      @NotBlank @Size(max = 1000) String permissionRef,
      @NotBlank @Size(max = 1000) String attribution,
      @NotBlank @Size(max = 255) String reviewerId,
      Instant expiresAt) {}

  record Command(
      @NotNull @PositiveOrZero Long expectedVersion, @NotBlank @Size(max = 2000) String reason) {}

  record Decision(
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotNull Boolean approved,
      @NotBlank @Size(max = 2000) String evidence) {}

  record Draft(
      @NotNull UUID sourceId,
      UUID itemId,
      @NotBlank @Size(max = 80) String skillId,
      @Pattern(regexp = "Academic|General Training") @NotNull String track,
      @Pattern(regexp = "WRITING_TASK_1|WRITING_TASK_2") @NotNull String type,
      @NotBlank @Size(max = 20) String language,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 1000) String objective,
      @NotBlank @Size(max = 30) String difficulty,
      @NotBlank @Size(max = 16000) String prompt,
      @Min(1) @Max(120) @NotNull Integer minutes,
      @Min(1) @Max(2000) @NotNull Integer minWords,
      @NotBlank @Size(max = 255) String reviewerId) {}

  record Chunk(
      @NotBlank @Size(max = 200) String section, @NotBlank @Size(max = 8000) String text) {}

  record Knowledge(
      @NotNull UUID sourceId,
      UUID documentId,
      @NotBlank @Size(max = 80) String skillId,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 20) String language,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 1000) String objective,
      @NotBlank @Size(max = 255) String reviewerId,
      @NotEmpty @Size(max = 20) List<@Valid Chunk> chunks) {}

  @GetMapping("/api/v1/content/skills")
  List<Map<String, Object>> skills() {
    return rows("SELECT to_jsonb(t)::text FROM skill t ORDER BY id", Map.of());
  }

  @GetMapping("/api/v1/content/items")
  Map<String, Object> catalog(
      @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) UUID cursor,
      @RequestParam(required = false) String skill,
      @RequestParam(required = false) String type,
      @RequestParam(defaultValue = "Academic") String track) {
    if (limit < 1
        || limit > 50
        || !Set.of("Academic", "General Training").contains(track)
        || type != null
            && !Set.of("WRITING_TASK_1", "WRITING_TASK_2", "DIAGNOSTIC", "TRANSFER").contains(type))
      throw problem(422, "VALIDATION_FAILED", "Check the catalog filters.");
    var params = new HashMap<String, Object>();
    params.put("limit", limit + 1);
    params.put("track", track);
    String filters = type == null ? " AND v.type IN ('WRITING_TASK_1','WRITING_TASK_2')" : "";
    if (cursor != null) {
      filters += " AND v.id>:cursor";
      params.put("cursor", cursor);
    }
    if (skill != null) {
      filters += " AND v.skill_id=:skill";
      params.put("skill", skill);
    }
    if (type != null) {
      filters += " AND v.type=:type";
      params.put("type", type);
    }
    var found =
        rows(
            publicSelect()
                + " WHERE "
                + publicWhere()
                + " AND v.track=:track"
                + filters
                + " ORDER BY v.id LIMIT :limit",
            params);
    found.forEach(this::fingerprinted);
    boolean more = found.size() > limit;
    var items = found.subList(0, Math.min(limit, found.size()));
    var result = new LinkedHashMap<String, Object>();
    result.put("items", items);
    result.put("nextCursor", more ? items.getLast().get("versionId") : null);
    return result;
  }

  @GetMapping("/api/v1/content/items/{id}")
  Map<String, Object> item(@PathVariable UUID id, @RequestParam(required = false) UUID versionId) {
    var params = new HashMap<String, Object>();
    params.put("id", id);
    String exact = "";
    if (versionId != null) {
      exact = " AND v.id=:version";
      params.put("version", versionId);
    }
    return fingerprinted(
        one(publicSelect() + " WHERE " + publicWhere() + " AND i.id=:id" + exact, params));
  }

  Map<String, Object> fingerprinted(Map<String, Object> item) {
    var body = mapper.valueToTree(item);
    var parts = new ArrayList<String>();
    for (var question : body.path("questions")) {
      var choices = new ArrayList<String>();
      question.path("choices").forEach(c -> choices.add(normalize(c.asString())));
      Collections.sort(choices);
      parts.add(normalize(question.path("prompt").asString()) + "|" + String.join("|", choices));
    }
    Collections.sort(parts);
    String fingerprint =
        hash(
            parts.isEmpty() ? normalize(body.path("prompt").asString()) : String.join("\n", parts));
    item.put("taskFingerprint", fingerprint);
    if (Set.of("DIAGNOSTIC", "TRANSFER").contains(item.get("type")))
      item.put("contentHash", fingerprint);
    return item;
  }

  private static String normalize(String text) {
    return text.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
  }

  private String publicSelect() {
    return """
    SELECT jsonb_build_object('id',i.id,'versionId',v.id,'revision',v.revision,'title',v.title,
      'type',v.type,'track',v.track,'language',v.language,'skillId',v.skill_id,'objective',v.objective,
      'prompt',v.body->>'prompt','minutes',v.body->'minutes','minWords',v.body->'minWords',
      'difficulty',v.difficulty,'policyVersion',v.body->>'policyVersion','prerequisites',COALESCE(v.body->'prerequisites','[]'::jsonb),'writingTask',v.body->'writingTask',
      'questions',(SELECT jsonb_agg(q-'answer'-'explanation' ORDER BY q->>'id') FROM jsonb_array_elements(COALESCE(v.body->'questions','[]'::jsonb)) q),
      'source',jsonb_build_object('id',s.id,'label',s.title,'attribution',s.attribution),'contentHash',v.content_hash)::text
    FROM content_item i JOIN content_version v ON v.id=i.active_version_id JOIN source s ON s.id=v.source_id
    """;
  }

  private String publicWhere() {
    return "v.state='PUBLISHED' AND " + RIGHTS + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb";
  }

  @GetMapping("/api/v1/admin/content/knowledge/sources")
  @PreAuthorize(EDITORS)
  List<Map<String, Object>> sources() {
    return rows("SELECT to_jsonb(s)::text FROM source s ORDER BY id LIMIT 200", Map.of());
  }

  @PostMapping("/api/v1/admin/content/knowledge/sources")
  @PreAuthorize(AUTHOR)
  Map<String, Object> source(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody SourceInput input) {
    return command(
        jwt,
        key,
        "source",
        input,
        () -> {
          String scheme;
          try {
            scheme = URI.create(input.uri()).getScheme();
          } catch (IllegalArgumentException ex) {
            scheme = null;
          }
          if (!Set.of("https", "urn").contains(Objects.toString(scheme, "")))
            throw problem(
                422,
                "VALIDATION_FAILED",
                "Use an HTTPS provenance link or original-content URN. URLs are never fetched.");
          independent(jwt, input.reviewerId());
          if (input.expiresAt() != null && !input.expiresAt().isAfter(Instant.now()))
            throw problem(
                422, "CONTENT_RIGHTS_NOT_VERIFIED", "Permission expiry must be in the future.");
          UUID id = UUID.randomUUID();
          db.sql(
                  """
                  INSERT INTO source(id,uri,title,author,rights_status,allowed_uses,license,terms,permission_ref,attribution,reviewer_id,expires_at,created_by)
                  VALUES(:id,:uri,:title,:author,'UNKNOWN',CAST(:uses AS jsonb),:license,:terms,:permission,:attribution,:reviewer,:expires,:actor)
                  """)
              .param("id", id)
              .param("uri", input.uri())
              .param("title", input.title())
              .param("author", input.author())
              .param("uses", json(new TreeSet<>(input.allowedUses())))
              .param("license", input.license())
              .param("terms", input.terms())
              .param("permission", input.permissionRef())
              .param("attribution", input.attribution())
              .param("reviewer", input.reviewerId())
              .param("expires", input.expiresAt())
              .param("actor", jwt.getSubject())
              .update();
          audit(jwt, "SOURCE_REGISTER", id, "Pending independent rights review");
          return Map.of("id", id, "state", "UNKNOWN", "version", 0);
        });
  }

  @PostMapping("/api/v1/admin/content/knowledge/sources/{id}/review")
  @PreAuthorize(REVIEWER)
  Map<String, Object> sourceReview(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Decision input) {
    return command(
        jwt,
        key,
        "source-review:" + id,
        input,
        () -> {
          var row =
              one(
                  "SELECT to_jsonb(s)::text FROM source s WHERE id=:id FOR UPDATE",
                  Map.of("id", id));
          if (!jwt.getSubject().equals(row.get("reviewer_id"))
              || jwt.getSubject().equals(row.get("created_by")))
            throw problem(
                403,
                "ACCESS_DENIED",
                "Only the assigned independent reviewer can verify source rights.");
          version(row, "revision", input.expectedVersion());
          if (!"UNKNOWN".equals(row.get("rights_status")))
            throw problem(
                409, "CONTENT_STATE_CONFLICT", "Source rights review is already complete.");
          db.sql(
                  "UPDATE source SET rights_status=:state,checked_at=now(),revision=revision+1 WHERE id=:id")
              .param("state", input.approved() ? "VERIFIED" : "REVOKED")
              .param("id", id)
              .update();
          audit(jwt, "SOURCE_REVIEW", id, input.evidence());
          return Map.of(
              "id",
              id,
              "state",
              input.approved() ? "VERIFIED" : "REVOKED",
              "version",
              input.expectedVersion() + 1);
        });
  }

  @PostMapping("/api/v1/admin/content/items")
  @PreAuthorize(AUTHOR)
  Map<String, Object> draft(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Draft input) {
    return command(
        jwt,
        key,
        "draft",
        input,
        () -> {
          independent(jwt, input.reviewerId());
          checkSkill(input.skillId());
          sourceExists(input.sourceId());
          UUID item = input.itemId() == null ? UUID.randomUUID() : input.itemId();
          if (input.itemId() == null)
            db.sql("INSERT INTO content_item(id) VALUES(:id)").param("id", item).update();
          else {
            db.sql("SELECT id FROM content_item WHERE id=:id FOR UPDATE")
                .param("id", item)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> problem(404, "RESOURCE_NOT_FOUND", "Item unavailable."));
            var prior =
                one(
                    "SELECT to_jsonb(v)::text FROM content_version v WHERE item_id=:id ORDER BY revision DESC LIMIT 1",
                    Map.of("id", item));
            if (!jwt.getSubject().equals(prior.get("author_id")))
              throw problem(404, "RESOURCE_NOT_FOUND", "Item unavailable.");
          }
          long revision =
              db.sql("SELECT COALESCE(max(revision),0)+1 FROM content_version WHERE item_id=:id")
                  .param("id", item)
                  .query(Long.class)
                  .single();
          UUID id = UUID.randomUUID();
          String body =
              json(
                  Map.of(
                      "prompt",
                      input.prompt(),
                      "minutes",
                      input.minutes(),
                      "minWords",
                      input.minWords()));
          db.sql(
                  """
                  INSERT INTO content_version(id,item_id,revision,source_id,skill_id,type,track,language,title,objective,difficulty,body,content_hash,state,author_id,reviewer_id)
                  VALUES(:id,:item,:revision,:source,:skill,:type,:track,:language,:title,:objective,:difficulty,CAST(:body AS jsonb),:hash,'DRAFT',:author,:reviewer)
                  """)
              .param("id", id)
              .param("item", item)
              .param("revision", revision)
              .param("source", input.sourceId())
              .param("skill", input.skillId())
              .param("type", input.type())
              .param("track", input.track())
              .param("language", input.language())
              .param("title", input.title())
              .param("objective", input.objective())
              .param("difficulty", input.difficulty())
              .param("body", body)
              .param("hash", hash(json(input)))
              .param("author", jwt.getSubject())
              .param("reviewer", input.reviewerId())
              .update();
          db.sql(
                  "INSERT INTO question(id,version_id,ordinal,prompt) VALUES(:id,:version,0,:prompt)")
              .param("id", UUID.randomUUID())
              .param("version", id)
              .param("prompt", input.prompt())
              .update();
          audit(jwt, "CONTENT_DRAFT", id, "New immutable revision");
          return Map.of(
              "id", item, "versionId", id, "revision", revision, "state", "DRAFT", "version", 0);
        });
  }

  @GetMapping("/api/v1/admin/content/items")
  @PreAuthorize(EDITORS)
  List<Map<String, Object>> drafts(@AuthenticationPrincipal Jwt jwt) {
    return rows(
        "SELECT (to_jsonb(v)-'body')::text FROM content_version v WHERE author_id=:actor OR reviewer_id=:actor OR (state IN ('APPROVED','PUBLISHED','RETIRED') AND :publisher) ORDER BY created_at,id LIMIT 200",
        Map.of("actor", jwt.getSubject(), "publisher", publisher(jwt)));
  }

  @GetMapping("/api/v1/admin/content/items/{id}/versions/{versionId}")
  @PreAuthorize(EDITORS)
  Map<String, Object> draftDetail(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID versionId) {
    var v =
        one(
            "SELECT to_jsonb(v)::text FROM content_version v WHERE id=:version AND item_id=:id",
            Map.of("version", versionId, "id", id));
    access(jwt, v);
    return v;
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/submit")
  @PreAuthorize(AUTHOR)
  Map<String, Object> submit(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return contentTransition(jwt, id, versionId, key, input, "DRAFT", "IN_REVIEW", "SUBMIT");
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/review")
  @PreAuthorize(REVIEWER)
  Map<String, Object> review(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Decision input) {
    return command(
        jwt,
        key,
        "review:" + versionId,
        input,
        () -> {
          var v = lockedContent(id, versionId);
          assignedReviewer(jwt, v);
          version(v, "version", input.expectedVersion());
          state(v, "IN_REVIEW");
          rights(UUID.fromString(v.get("source_id").toString()), "DISPLAY");
          recordReview(jwt, versionId, "CONTENT", input, v.get("content_hash").toString());
          return setContent(
              jwt,
              versionId,
              input.expectedVersion(),
              input.approved() ? "APPROVED" : "REJECTED",
              "REVIEW",
              input.evidence());
        });
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/publish")
  @PreAuthorize(PUBLISHER)
  Map<String, Object> publish(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return command(
        jwt,
        key,
        "publish:" + versionId,
        input,
        () -> {
          var v = lockedContent(id, versionId);
          version(v, "version", input.expectedVersion());
          state(v, "APPROVED");
          rights(UUID.fromString(v.get("source_id").toString()), "DISPLAY");
          if (db.sql(
                      "SELECT count(*) FROM review WHERE target_id=:id AND decision='APPROVED' AND content_hash=:hash")
                  .param("id", versionId)
                  .param("hash", v.get("content_hash"))
                  .query(Long.class)
                  .single()
              != 1)
            throw problem(409, "CONTENT_STATE_CONFLICT", "Independent approval is required.");
          // Serialize activation per item. Old immutable revisions remain retained, but aren't
          // offered for new attempts.
          db.sql("SELECT id FROM content_item WHERE id=:id FOR UPDATE")
              .param("id", id)
              .query(UUID.class)
              .single();
          db.sql("UPDATE content_item SET active_version_id=:version WHERE id=:id")
              .param("version", versionId)
              .param("id", id)
              .update();
          return setContent(
              jwt, versionId, input.expectedVersion(), "PUBLISHED", "PUBLISH", input.reason());
        });
  }

  @PostMapping("/api/v1/admin/content/items/{id}/versions/{versionId}/retire")
  @PreAuthorize(PUBLISHER)
  Map<String, Object> retire(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return contentTransition(jwt, id, versionId, key, input, "PUBLISHED", "RETIRED", "RETIRE");
  }

  private Map<String, Object> contentTransition(
      Jwt jwt,
      UUID item,
      UUID id,
      UUID key,
      Command input,
      String from,
      String to,
      String operation) {
    return command(
        jwt,
        key,
        operation + ":" + id,
        input,
        () -> {
          var v = lockedContent(item, id);
          if (operation.equals("SUBMIT") && !jwt.getSubject().equals(v.get("author_id")))
            throw problem(404, "RESOURCE_NOT_FOUND", "Draft unavailable.");
          version(v, "version", input.expectedVersion());
          state(v, from);
          if (operation.equals("SUBMIT"))
            rights(UUID.fromString(v.get("source_id").toString()), "DISPLAY");
          return setContent(jwt, id, input.expectedVersion(), to, operation, input.reason());
        });
  }

  private Map<String, Object> setContent(
      Jwt jwt, UUID id, long expected, String state, String operation, String reason) {
    db.sql("UPDATE content_version SET state=:state,version=version+1 WHERE id=:id")
        .param("state", state)
        .param("id", id)
        .update();
    audit(jwt, operation, id, reason);
    return Map.of("versionId", id, "state", state, "version", expected + 1);
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents")
  @PreAuthorize(AUTHOR)
  Map<String, Object> knowledge(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Knowledge input) {
    return command(
        jwt,
        key,
        "knowledge",
        input,
        () -> {
          independent(jwt, input.reviewerId());
          checkSkill(input.skillId());
          sourceExists(input.sourceId());
          UUID doc = input.documentId() == null ? UUID.randomUUID() : input.documentId();
          if (input.documentId() == null)
            db.sql("INSERT INTO knowledge_document(id,source_id) VALUES(:id,:source)")
                .param("id", doc)
                .param("source", input.sourceId())
                .update();
          else {
            var old =
                one(
                    "SELECT to_jsonb(d)::text FROM knowledge_document d WHERE id=:id FOR UPDATE",
                    Map.of("id", doc));
            if (!old.get("source_id").toString().equals(input.sourceId().toString()))
              throw problem(
                  409, "CONTENT_STATE_CONFLICT", "A knowledge document retains its source.");
            var prior =
                one(
                    "SELECT to_jsonb(v)::text FROM knowledge_document_version v WHERE document_id=:id ORDER BY revision DESC LIMIT 1",
                    Map.of("id", doc));
            if (!jwt.getSubject().equals(prior.get("author_id")))
              throw problem(404, "RESOURCE_NOT_FOUND", "Document unavailable.");
          }
          long revision =
              db.sql(
                      "SELECT COALESCE(max(revision),0)+1 FROM knowledge_document_version WHERE document_id=:id")
                  .param("id", doc)
                  .query(Long.class)
                  .single();
          String markdown =
              input.chunks().stream()
                  .map(c -> "## " + c.section() + "\n\n" + c.text() + "\n")
                  .collect(java.util.stream.Collectors.joining("\n"));
          UUID id = UUID.randomUUID();
          db.sql(
                  """
                  INSERT INTO knowledge_document_version(id,document_id,revision,skill_id,track,language,title,objective,markdown,content_hash,state,author_id,reviewer_id)
                  VALUES(:id,:doc,:revision,:skill,:track,:language,:title,:objective,:markdown,:hash,'DRAFT',:author,:reviewer)
                  """)
              .param("id", id)
              .param("doc", doc)
              .param("revision", revision)
              .param("skill", input.skillId())
              .param("track", input.track())
              .param("language", input.language())
              .param("title", input.title())
              .param("objective", input.objective())
              .param("markdown", markdown)
              .param("hash", hash(json(input)))
              .param("author", jwt.getSubject())
              .param("reviewer", input.reviewerId())
              .update();
          int offset = 0, ordinal = 0;
          for (var chunk : input.chunks()) {
            String segment = "## " + chunk.section() + "\n\n" + chunk.text() + "\n";
            db.sql(
                    "INSERT INTO knowledge_chunk(id,version_id,ordinal,section,text,start_offset,end_offset,text_hash) VALUES(:id,:version,:ordinal,:section,:text,:start,:end,:hash)")
                .param("id", UUID.randomUUID())
                .param("version", id)
                .param("ordinal", ordinal++)
                .param("section", chunk.section())
                .param("text", chunk.text())
                .param("start", offset + chunk.section().length() + 5)
                .param("end", offset + chunk.section().length() + 5 + chunk.text().length())
                .param("hash", hash(chunk.text()))
                .update();
            offset += segment.length() + 1;
          }
          audit(jwt, "KNOWLEDGE_DRAFT", id, "Curated concept chunks; not indexed");
          return Map.of(
              "id", doc, "versionId", id, "revision", revision, "state", "DRAFT", "version", 0);
        });
  }

  @GetMapping("/api/v1/admin/content/knowledge/documents")
  @PreAuthorize(EDITORS)
  List<Map<String, Object>> knowledgeList(@AuthenticationPrincipal Jwt jwt) {
    return rows(
        "SELECT (to_jsonb(v)-'markdown')::text FROM knowledge_document_version v WHERE author_id=:actor OR reviewer_id=:actor OR (state IN ('APPROVED','INDEXING','PUBLISHED') AND :publisher) ORDER BY created_at,id LIMIT 200",
        Map.of("actor", jwt.getSubject(), "publisher", publisher(jwt)));
  }

  @GetMapping(
      value = "/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/markdown",
      produces = "text/markdown")
  @PreAuthorize(EDITORS)
  String markdown(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID versionId) {
    var v = lockedKnowledge(id, versionId);
    access(jwt, v);
    return "---\nsourceId: "
        + v.get("source_id")
        + "\ndocumentId: "
        + id
        + "\nversionId: "
        + versionId
        + "\nskillId: "
        + v.get("skill_id")
        + "\ncontentHash: "
        + v.get("content_hash")
        + "\nstate: "
        + v.get("state")
        + "\n---\n\n"
        + v.get("markdown");
  }

  @GetMapping("/api/v1/admin/content/knowledge/documents/{id}")
  @PreAuthorize(EDITORS)
  Map<String, Object> knowledgeDetail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    var versions =
        rows(
            "SELECT to_jsonb(v)::text FROM knowledge_document_version v WHERE document_id=:id ORDER BY revision DESC",
            Map.of("id", id));
    if (versions.isEmpty()) throw problem(404, "RESOURCE_NOT_FOUND", "Document unavailable.");
    var visible =
        versions.stream()
            .filter(v ->
                jwt.getSubject().equals(v.get("author_id"))
                    || jwt.getSubject().equals(v.get("reviewer_id"))
                    || publisher(jwt)
                        && Set.of("APPROVED", "INDEXING", "PUBLISHED").contains(v.get("state")))
            .toList();
    if (visible.isEmpty()) throw problem(404, "RESOURCE_NOT_FOUND", "Document unavailable.");
    long active =
        db.sql(
                "SELECT count(*) FROM knowledge_document d JOIN index_revision r ON r.id=d.active_index_id JOIN knowledge_document_version v ON v.id=r.version_id JOIN source s ON s.id=d.source_id WHERE d.id=:id AND "
                    + RagController.ELIGIBLE)
            .param("id", id)
            .query(Long.class)
            .single();
    return Map.of("id", id, "versions", visible, "retrievable", active > 0);
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/submit")
  @PreAuthorize(AUTHOR)
  Map<String, Object> knowledgeSubmit(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Command input) {
    return command(
        jwt,
        key,
        "knowledge-submit:" + versionId,
        input,
        () -> {
          var v = lockedKnowledge(id, versionId);
          if (!jwt.getSubject().equals(v.get("author_id")))
            throw problem(404, "RESOURCE_NOT_FOUND", "Document unavailable.");
          version(v, "version", input.expectedVersion());
          state(v, "DRAFT");
          rights(UUID.fromString(v.get("source_id").toString()), "EMBED");
          return setKnowledge(
              jwt,
              versionId,
              input.expectedVersion(),
              "PENDING_REVIEW",
              "KNOWLEDGE_SUBMIT",
              input.reason());
        });
  }

  @PostMapping("/api/v1/admin/content/knowledge/documents/{id}/versions/{versionId}/review")
  @PreAuthorize(REVIEWER)
  Map<String, Object> knowledgeReview(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @PathVariable UUID versionId,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Decision input) {
    return command(
        jwt,
        key,
        "knowledge-review:" + versionId,
        input,
        () -> {
          var v = lockedKnowledge(id, versionId);
          assignedReviewer(jwt, v);
          version(v, "version", input.expectedVersion());
          state(v, "PENDING_REVIEW");
          rights(UUID.fromString(v.get("source_id").toString()), "EMBED");
          recordReview(jwt, versionId, "KNOWLEDGE", input, v.get("content_hash").toString());
          return setKnowledge(
              jwt,
              versionId,
              input.expectedVersion(),
              input.approved() ? "APPROVED" : "REJECTED",
              "KNOWLEDGE_REVIEW",
              input.evidence());
        });
  }

  private Map<String, Object> setKnowledge(
      Jwt jwt, UUID id, long version, String state, String action, String reason) {
    db.sql("UPDATE knowledge_document_version SET state=:state,version=version+1 WHERE id=:id")
        .param("state", state)
        .param("id", id)
        .update();
    audit(jwt, action, id, reason);
    return Map.of("versionId", id, "state", state, "version", version + 1, "retrievable", false);
  }

  @GetMapping("/api/v1/admin/content/audit")
  @PreAuthorize(PUBLISHER)
  List<Map<String, Object>> audit() {
    return rows(
        "SELECT to_jsonb(a)::text FROM content_audit a ORDER BY created_at DESC,id LIMIT 200",
        Map.of());
  }

  private Map<String, Object> lockedContent(UUID item, UUID id) {
    return one(
        "SELECT to_jsonb(v)::text FROM content_version v WHERE id=:id AND item_id=:item FOR UPDATE",
        Map.of("id", id, "item", item));
  }

  Map<String, Object> lockedKnowledge(UUID doc, UUID id) {
    return one(
        "SELECT (to_jsonb(v)||jsonb_build_object('source_id',d.source_id))::text FROM knowledge_document_version v JOIN knowledge_document d ON d.id=v.document_id WHERE v.id=:id AND d.id=:doc FOR UPDATE OF v",
        Map.of("id", id, "doc", doc));
  }

  void rights(UUID id, String use) {
    var source =
        one("SELECT to_jsonb(s)::text FROM source s WHERE id=:id FOR UPDATE", Map.of("id", id));
    if (!"VERIFIED".equals(source.get("rights_status"))
        || source.get("checked_at") == null
        || source.get("expires_at") != null
            && !Instant.parse(source.get("expires_at").toString()).isAfter(Instant.now())
        || !(source.get("allowed_uses") instanceof List<?> uses)
        || !uses.contains(use))
      throw problem(
          422,
          "CONTENT_RIGHTS_NOT_VERIFIED",
          "Independent permission verification for this use is required before publication/review.");
  }

  private void sourceExists(UUID id) {
    one("SELECT to_jsonb(s)::text FROM source s WHERE id=:id", Map.of("id", id));
  }

  private void checkSkill(String id) {
    if (db.sql("SELECT count(*) FROM skill WHERE id=:id").param("id", id).query(Long.class).single()
        != 1) throw problem(422, "VALIDATION_FAILED", "Choose a registered skill ID.");
  }

  private void independent(Jwt jwt, String reviewer) {
    if (jwt.getSubject().equals(reviewer))
      throw problem(
          403,
          "ACCESS_DENIED",
          "Choose an independent reviewer; authors cannot approve their own revision.");
  }

  private void assignedReviewer(Jwt jwt, Map<String, Object> row) {
    if (!jwt.getSubject().equals(row.get("reviewer_id"))
        || jwt.getSubject().equals(row.get("author_id")))
      throw problem(403, "ACCESS_DENIED", "Only the assigned independent reviewer can decide.");
  }

  boolean publisher(Jwt jwt) {
    return jwt.getClaim("resource_access") instanceof Map<?, ?> resources
        && resources.get("bandup-content") instanceof Map<?, ?> c
        && c.get("roles") instanceof Collection<?> roles
        && roles.contains("KNOWLEDGE_PUBLISHER");
  }

  private void access(Jwt jwt, Map<String, Object> row) {
    if (!jwt.getSubject().equals(row.get("author_id"))
        && !jwt.getSubject().equals(row.get("reviewer_id"))
        && !(publisher(jwt)
            && Set.of("APPROVED", "PUBLISHED", "RETIRED").contains(row.get("state"))))
      throw problem(404, "RESOURCE_NOT_FOUND", "Revision unavailable.");
  }

  void version(Map<String, Object> row, String field, long expected) {
    if (((Number) row.get(field)).longValue() != expected)
      throw problem(
          409,
          "CONTENT_REVISION_CONFLICT",
          "Content changed; reload its current version before retrying.");
  }

  void state(Map<String, Object> row, String expected) {
    if (!expected.equals(row.get("state")))
      throw problem(
          409,
          "CONTENT_STATE_CONFLICT",
          "This transition is not available from the current state.");
  }

  private void recordReview(Jwt jwt, UUID id, String kind, Decision input, String hash) {
    db.sql(
            "INSERT INTO review(id,target_id,kind,reviewer_id,decision,evidence,content_hash) VALUES(:id,:target,:kind,:actor,:decision,:evidence,:hash)")
        .param("id", UUID.randomUUID())
        .param("target", id)
        .param("kind", kind)
        .param("actor", jwt.getSubject())
        .param("decision", input.approved() ? "APPROVED" : "REJECTED")
        .param("evidence", input.evidence())
        .param("hash", hash)
        .update();
  }

  void audit(Jwt jwt, String operation, UUID id, String reason) {
    db.sql(
            "INSERT INTO content_audit(id,actor_id,operation,target_id,reason) VALUES(:id,:actor,:operation,:target,:reason)")
        .param("id", UUID.randomUUID())
        .param("actor", jwt.getSubject())
        .param("operation", operation)
        .param("target", id)
        .param("reason", reason)
        .update();
  }

  Map<String, Object> command(
      Jwt jwt, UUID key, String operation, Object body, Supplier<Map<String, Object>> work) {
    String fingerprint = hash(operation + ":" + json(body));
    db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
        .param("key", jwt.getSubject() + ":" + key)
        .query(Object.class)
        .single();
    var old =
        rows(
            "SELECT to_jsonb(c)::text FROM content_command c WHERE actor_id=:actor AND command_key=:key",
            Map.of("actor", jwt.getSubject(), "key", key));
    if (!old.isEmpty()) {
      if (!fingerprint.equals(old.getFirst().get("fingerprint")))
        throw problem(
            409,
            "IDEMPOTENCY_CONFLICT",
            "This command key was used with different content. Check its result before submitting another command.");
      return parse(json(old.getFirst().get("result")));
    }
    var result = work.get();
    db.sql(
            "INSERT INTO content_command(actor_id,command_key,fingerprint,result) VALUES(:actor,:key,:hash,CAST(:result AS jsonb))")
        .param("actor", jwt.getSubject())
        .param("key", key)
        .param("hash", fingerprint)
        .param("result", json(result))
        .update();
    return result;
  }

  List<Map<String, Object>> rows(String sql, Map<String, ?> params) {
    return db.sql(sql).params(params).query(String.class).list().stream().map(this::parse).toList();
  }

  Map<String, Object> one(String sql, Map<String, ?> params) {
    var found = rows(sql, params);
    if (found.isEmpty()) throw problem(404, "RESOURCE_NOT_FOUND", "Content unavailable.");
    return found.getFirst();
  }

  private Map<String, Object> parse(String value) {
    return mapper.readValue(
        value, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  String json(Object value) {
    return mapper.writeValueAsString(value);
  }

  static String hash(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  static ContentProblem problem(int status, String code, String detail) {
    return new ContentProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
