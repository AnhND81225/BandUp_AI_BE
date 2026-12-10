package com.bandup.content.persistence;

import com.bandup.content.curation.dto.ContentRequests;
import com.bandup.content.exception.ContentProblem;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;

@org.springframework.stereotype.Service
public class ContentStore {
  public static final String RIGHTS =
      "s.rights_status='VERIFIED' AND s.checked_at IS NOT NULL AND (s.expires_at IS NULL OR s.expires_at>now())";

  public static final String KNOWLEDGE_RIGHTS =
      "((s.rights_status='VERIFIED' AND s.checked_at IS NOT NULL) OR s.rights_status='ADMIN_UPLOADED') "
          + "AND (s.expires_at IS NULL OR s.expires_at>now())";

  public static final String ELIGIBLE =
      "v.state='PUBLISHED' AND r.version_id=v.id AND r.state='ACTIVE' AND d.active_index_id=r.id AND "
          + KNOWLEDGE_RIGHTS
          + " AND s.allowed_uses @> '[\"DISPLAY\",\"TEACH\",\"EMBED\"]'::jsonb";

  private final JdbcClient db;
  private final ObjectMapper mapper;

  ContentStore(JdbcClient db, ObjectMapper mapper) {
    this.db = db;
    this.mapper = mapper;
  }

  public Map<String, Object> lockedContent(UUID item, UUID id) {
    return one(
        "SELECT to_jsonb(v)::text FROM content_version v WHERE id=:id AND item_id=:item FOR UPDATE",
        Map.of("id", id, "item", item));
  }

  public Map<String, Object> lockedKnowledge(UUID doc, UUID id) {
    return one(
        "SELECT (to_jsonb(v)||jsonb_build_object('source_id',d.source_id))::text FROM knowledge_document_version v JOIN knowledge_document d ON d.id=v.document_id WHERE v.id=:id AND d.id=:doc FOR UPDATE OF v",
        Map.of("id", id, "doc", doc));
  }

  public void rights(UUID id, String use) {
    checkRights(id, use, false);
  }

  public void knowledgeRights(UUID id, String use) {
    checkRights(id, use, true);
  }

  private void checkRights(UUID id, String use, boolean adminUploadsAllowed) {
    var source =
        one("SELECT to_jsonb(s)::text FROM source s WHERE id=:id FOR UPDATE", Map.of("id", id));
    if (!(("VERIFIED".equals(source.get("rights_status")) && source.get("checked_at") != null)
            || (adminUploadsAllowed && "ADMIN_UPLOADED".equals(source.get("rights_status"))))
        || source.get("expires_at") != null
            && !Instant.parse(source.get("expires_at").toString()).isAfter(Instant.now())
        || !(source.get("allowed_uses") instanceof List<?> uses)
        || !uses.contains(use))
      throw problem(
          422,
          "CONTENT_RIGHTS_NOT_VERIFIED",
          "Independent permission verification for this use is required before publication/review.");
  }

  public void sourceExists(UUID id) {
    one("SELECT to_jsonb(s)::text FROM source s WHERE id=:id", Map.of("id", id));
  }

  public void checkSkill(String id) {
    if (db.sql("SELECT count(*) FROM skill WHERE id=:id").param("id", id).query(Long.class).single()
        != 1) throw problem(422, "VALIDATION_FAILED", "Choose a registered skill ID.");
  }

  public void independent(Jwt jwt, String reviewer) {
    if (jwt.getSubject().equals(reviewer))
      throw problem(
          403,
          "ACCESS_DENIED",
          "Choose an independent reviewer; authors cannot approve their own revision.");
  }

  public void assignedReviewer(Jwt jwt, Map<String, Object> row) {
    if (!jwt.getSubject().equals(row.get("reviewer_id"))
        || jwt.getSubject().equals(row.get("author_id")))
      throw problem(403, "ACCESS_DENIED", "Only the assigned independent reviewer can decide.");
  }

  public boolean publisher(Jwt jwt) {
    return jwt.getClaim("resource_access") instanceof Map<?, ?> resources
        && resources.get("bandup-content") instanceof Map<?, ?> c
        && c.get("roles") instanceof Collection<?> roles
        && roles.contains("KNOWLEDGE_PUBLISHER");
  }

  public void access(Jwt jwt, Map<String, Object> row) {
    if (!jwt.getSubject().equals(row.get("author_id"))
        && !jwt.getSubject().equals(row.get("reviewer_id"))
        && !(publisher(jwt)
            && Set.of("APPROVED", "PUBLISHED", "RETIRED").contains(row.get("state"))))
      throw problem(404, "RESOURCE_NOT_FOUND", "Revision unavailable.");
  }

  public void version(Map<String, Object> row, String field, long expected) {
    if (((Number) row.get(field)).longValue() != expected)
      throw problem(
          409,
          "CONTENT_REVISION_CONFLICT",
          "Content changed; reload its current version before retrying.");
  }

  public void state(Map<String, Object> row, String expected) {
    if (!expected.equals(row.get("state")))
      throw problem(
          409,
          "CONTENT_STATE_CONFLICT",
          "This transition is not available from the current state.");
  }

  public void recordReview(
      Jwt jwt, UUID id, String kind, ContentRequests.Decision input, String hash) {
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

  public void audit(Jwt jwt, String operation, UUID id, String reason) {
    db.sql(
            "INSERT INTO content_audit(id,actor_id,operation,target_id,reason) VALUES(:id,:actor,:operation,:target,:reason)")
        .param("id", UUID.randomUUID())
        .param("actor", jwt.getSubject())
        .param("operation", operation)
        .param("target", id)
        .param("reason", reason)
        .update();
  }

  public Map<String, Object> command(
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

  public List<Map<String, Object>> rows(String sql, Map<String, ?> params) {
    return db.sql(sql).params(params).query(String.class).list().stream().map(this::parse).toList();
  }

  public Map<String, Object> one(String sql, Map<String, ?> params) {
    var found = rows(sql, params);
    if (found.isEmpty()) throw problem(404, "RESOURCE_NOT_FOUND", "Content unavailable.");
    return found.getFirst();
  }

  public Map<String, Object> parse(String value) {
    return mapper.readValue(
        value, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  public String json(Object value) {
    return mapper.writeValueAsString(value);
  }

  public static String hash(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  public static ContentProblem problem(int status, String code, String detail) {
    return new ContentProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
