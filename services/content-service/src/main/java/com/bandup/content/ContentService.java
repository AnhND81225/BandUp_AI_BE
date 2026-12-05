package com.bandup.content;

import static com.bandup.content.ContentStore.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;

@org.springframework.stereotype.Service
@Transactional
class ContentService {
  private final JdbcClient db;
  private final ContentStore store;

  ContentService(JdbcClient db, ContentStore store) {
    this.db = db;
    this.store = store;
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

  @PreAuthorize(EDITORS)
  List<Map<String, Object>> sources() {
    return store.rows("SELECT to_jsonb(s)::text FROM source s ORDER BY id LIMIT 200", Map.of());
  }

  @PreAuthorize(AUTHOR)
  Map<String, Object> source(Jwt jwt, UUID key, @Valid SourceInput input) {
    return store.command(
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
          store.independent(jwt, input.reviewerId());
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
              .param("uses", store.json(new TreeSet<>(input.allowedUses())))
              .param("license", input.license())
              .param("terms", input.terms())
              .param("permission", input.permissionRef())
              .param("attribution", input.attribution())
              .param("reviewer", input.reviewerId())
              .param("expires", input.expiresAt())
              .param("actor", jwt.getSubject())
              .update();
          store.audit(jwt, "SOURCE_REGISTER", id, "Pending independent rights review");
          return Map.of("id", id, "state", "UNKNOWN", "version", 0);
        });
  }

  @PreAuthorize(REVIEWER)
  Map<String, Object> sourceReview(Jwt jwt, UUID id, UUID key, @Valid Decision input) {
    db.sql("SELECT id FROM rag_control FOR UPDATE").query(Boolean.class).single();
    return store.command(
        jwt,
        key,
        "source-review:" + id,
        input,
        () -> {
          var row =
              store.one(
                  "SELECT to_jsonb(s)::text FROM source s WHERE id=:id FOR UPDATE",
                  Map.of("id", id));
          if (!jwt.getSubject().equals(row.get("reviewer_id"))
              || jwt.getSubject().equals(row.get("created_by")))
            throw problem(
                403,
                "ACCESS_DENIED",
                "Only the assigned independent reviewer can verify source rights.");
          store.version(row, "revision", input.expectedVersion());
          if (!"UNKNOWN".equals(row.get("rights_status")))
            throw problem(
                409, "CONTENT_STATE_CONFLICT", "Source rights review is already complete.");
          db.sql(
                  "UPDATE source SET rights_status=:state,checked_at=now(),revision=revision+1 WHERE id=:id")
              .param("state", input.approved() ? "VERIFIED" : "REVOKED")
              .param("id", id)
              .update();
          store.audit(jwt, "SOURCE_REVIEW", id, input.evidence());
          return Map.of(
              "id",
              id,
              "state",
              input.approved() ? "VERIFIED" : "REVOKED",
              "version",
              input.expectedVersion() + 1);
        });
  }

  @PreAuthorize(AUTHOR)
  Map<String, Object> draft(Jwt jwt, UUID key, @Valid Draft input) {
    return store.command(
        jwt,
        key,
        "draft",
        input,
        () -> {
          store.independent(jwt, input.reviewerId());
          store.checkSkill(input.skillId());
          store.sourceExists(input.sourceId());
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
                store.one(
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
              store.json(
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
              .param("hash", hash(store.json(input)))
              .param("author", jwt.getSubject())
              .param("reviewer", input.reviewerId())
              .update();
          db.sql(
                  "INSERT INTO question(id,version_id,ordinal,prompt) VALUES(:id,:version,0,:prompt)")
              .param("id", UUID.randomUUID())
              .param("version", id)
              .param("prompt", input.prompt())
              .update();
          store.audit(jwt, "CONTENT_DRAFT", id, "New immutable revision");
          return Map.of(
              "id", item, "versionId", id, "revision", revision, "state", "DRAFT", "version", 0);
        });
  }

  @PreAuthorize(EDITORS)
  List<Map<String, Object>> drafts(Jwt jwt) {
    return store.rows(
        "SELECT (to_jsonb(v)-'body')::text FROM content_version v WHERE author_id=:actor OR reviewer_id=:actor OR (state IN ('APPROVED','PUBLISHED','RETIRED') AND :publisher) ORDER BY created_at,id LIMIT 200",
        Map.of("actor", jwt.getSubject(), "publisher", store.publisher(jwt)));
  }

  @PreAuthorize(EDITORS)
  Map<String, Object> draftDetail(Jwt jwt, UUID id, UUID versionId) {
    var v =
        store.one(
            "SELECT to_jsonb(v)::text FROM content_version v WHERE id=:version AND item_id=:id",
            Map.of("version", versionId, "id", id));
    store.access(jwt, v);
    return v;
  }

  @PreAuthorize(AUTHOR)
  Map<String, Object> submit(Jwt jwt, UUID id, UUID versionId, UUID key, @Valid Command input) {
    return contentTransition(jwt, id, versionId, key, input, "DRAFT", "IN_REVIEW", "SUBMIT");
  }

  @PreAuthorize(REVIEWER)
  Map<String, Object> review(Jwt jwt, UUID id, UUID versionId, UUID key, @Valid Decision input) {
    return store.command(
        jwt,
        key,
        "review:" + versionId,
        input,
        () -> {
          var v = store.lockedContent(id, versionId);
          store.assignedReviewer(jwt, v);
          store.version(v, "version", input.expectedVersion());
          store.state(v, "IN_REVIEW");
          store.rights(UUID.fromString(v.get("source_id").toString()), "DISPLAY");
          store.recordReview(jwt, versionId, "CONTENT", input, v.get("content_hash").toString());
          return setContent(
              jwt,
              versionId,
              input.expectedVersion(),
              input.approved() ? "APPROVED" : "REJECTED",
              "REVIEW",
              input.evidence());
        });
  }

  @PreAuthorize(PUBLISHER)
  Map<String, Object> publish(Jwt jwt, UUID id, UUID versionId, UUID key, @Valid Command input) {
    return store.command(
        jwt,
        key,
        "publish:" + versionId,
        input,
        () -> {
          var v = store.lockedContent(id, versionId);
          store.version(v, "version", input.expectedVersion());
          store.state(v, "APPROVED");
          store.rights(UUID.fromString(v.get("source_id").toString()), "DISPLAY");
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

  @PreAuthorize(PUBLISHER)
  Map<String, Object> retire(Jwt jwt, UUID id, UUID versionId, UUID key, @Valid Command input) {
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
    return store.command(
        jwt,
        key,
        operation + ":" + id,
        input,
        () -> {
          var v = store.lockedContent(item, id);
          if (operation.equals("SUBMIT") && !jwt.getSubject().equals(v.get("author_id")))
            throw problem(404, "RESOURCE_NOT_FOUND", "Draft unavailable.");
          store.version(v, "version", input.expectedVersion());
          store.state(v, from);
          if (operation.equals("SUBMIT"))
            store.rights(UUID.fromString(v.get("source_id").toString()), "DISPLAY");
          return setContent(jwt, id, input.expectedVersion(), to, operation, input.reason());
        });
  }

  private Map<String, Object> setContent(
      Jwt jwt, UUID id, long expected, String state, String operation, String reason) {
    db.sql("UPDATE content_version SET state=:state,version=version+1 WHERE id=:id")
        .param("state", state)
        .param("id", id)
        .update();
    store.audit(jwt, operation, id, reason);
    return Map.of("versionId", id, "state", state, "version", expected + 1);
  }

  @PreAuthorize(AUTHOR)
  Map<String, Object> knowledge(Jwt jwt, UUID key, @Valid Knowledge input) {
    return store.command(
        jwt,
        key,
        "knowledge",
        input,
        () -> {
          store.independent(jwt, input.reviewerId());
          store.checkSkill(input.skillId());
          store.sourceExists(input.sourceId());
          UUID doc = input.documentId() == null ? UUID.randomUUID() : input.documentId();
          if (input.documentId() == null)
            db.sql("INSERT INTO knowledge_document(id,source_id) VALUES(:id,:source)")
                .param("id", doc)
                .param("source", input.sourceId())
                .update();
          else {
            var old =
                store.one(
                    "SELECT to_jsonb(d)::text FROM knowledge_document d WHERE id=:id FOR UPDATE",
                    Map.of("id", doc));
            if (!old.get("source_id").toString().equals(input.sourceId().toString()))
              throw problem(
                  409, "CONTENT_STATE_CONFLICT", "A knowledge document retains its source.");
            var prior =
                store.one(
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
              .param("hash", hash(store.json(input)))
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
          store.audit(jwt, "KNOWLEDGE_DRAFT", id, "Curated concept chunks; not indexed");
          return Map.of(
              "id", doc, "versionId", id, "revision", revision, "state", "DRAFT", "version", 0);
        });
  }

  @PreAuthorize(EDITORS)
  List<Map<String, Object>> knowledgeList(Jwt jwt) {
    return store.rows(
        "SELECT (to_jsonb(v)-'markdown')::text FROM knowledge_document_version v WHERE author_id=:actor OR reviewer_id=:actor OR (state IN ('APPROVED','INDEXING','PUBLISHED') AND :publisher) ORDER BY created_at,id LIMIT 200",
        Map.of("actor", jwt.getSubject(), "publisher", store.publisher(jwt)));
  }

  @PreAuthorize(EDITORS)
  String markdown(Jwt jwt, UUID id, UUID versionId) {
    var v = store.lockedKnowledge(id, versionId);
    store.access(jwt, v);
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

  @PreAuthorize(EDITORS)
  Map<String, Object> knowledgeDetail(Jwt jwt, UUID id) {
    var versions =
        store.rows(
            "SELECT to_jsonb(v)::text FROM knowledge_document_version v WHERE document_id=:id ORDER BY revision DESC",
            Map.of("id", id));
    if (versions.isEmpty()) throw problem(404, "RESOURCE_NOT_FOUND", "Document unavailable.");
    var visible =
        versions.stream()
            .filter(v ->
                jwt.getSubject().equals(v.get("author_id"))
                    || jwt.getSubject().equals(v.get("reviewer_id"))
                    || store.publisher(jwt)
                        && Set.of("APPROVED", "INDEXING", "PUBLISHED").contains(v.get("state")))
            .toList();
    if (visible.isEmpty()) throw problem(404, "RESOURCE_NOT_FOUND", "Document unavailable.");
    long active =
        db.sql(
                "SELECT count(*) FROM knowledge_document d JOIN index_revision r ON r.id=d.active_index_id JOIN knowledge_document_version v ON v.id=r.version_id JOIN source s ON s.id=d.source_id WHERE d.id=:id AND "
                    + RagService.ELIGIBLE)
            .param("id", id)
            .query(Long.class)
            .single();
    return Map.of("id", id, "versions", visible, "retrievable", active > 0);
  }

  @PreAuthorize(AUTHOR)
  Map<String, Object> knowledgeSubmit(
      Jwt jwt, UUID id, UUID versionId, UUID key, @Valid Command input) {
    return store.command(
        jwt,
        key,
        "knowledge-submit:" + versionId,
        input,
        () -> {
          var v = store.lockedKnowledge(id, versionId);
          if (!jwt.getSubject().equals(v.get("author_id")))
            throw problem(404, "RESOURCE_NOT_FOUND", "Document unavailable.");
          store.version(v, "version", input.expectedVersion());
          store.state(v, "DRAFT");
          store.rights(UUID.fromString(v.get("source_id").toString()), "EMBED");
          return setKnowledge(
              jwt,
              versionId,
              input.expectedVersion(),
              "PENDING_REVIEW",
              "KNOWLEDGE_SUBMIT",
              input.reason());
        });
  }

  @PreAuthorize(REVIEWER)
  Map<String, Object> knowledgeReview(
      Jwt jwt, UUID id, UUID versionId, UUID key, @Valid Decision input) {
    return store.command(
        jwt,
        key,
        "knowledge-review:" + versionId,
        input,
        () -> {
          var v = store.lockedKnowledge(id, versionId);
          store.assignedReviewer(jwt, v);
          store.version(v, "version", input.expectedVersion());
          store.state(v, "PENDING_REVIEW");
          store.rights(UUID.fromString(v.get("source_id").toString()), "EMBED");
          store.recordReview(jwt, versionId, "KNOWLEDGE", input, v.get("content_hash").toString());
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
    store.audit(jwt, action, id, reason);
    return Map.of("versionId", id, "state", state, "version", version + 1, "retrievable", false);
  }

  @PreAuthorize(PUBLISHER)
  List<Map<String, Object>> audit() {
    return store.rows(
        "SELECT to_jsonb(a)::text FROM content_audit a ORDER BY created_at DESC,id LIMIT 200",
        Map.of());
  }
}
