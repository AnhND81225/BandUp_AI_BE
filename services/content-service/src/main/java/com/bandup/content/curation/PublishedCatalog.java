package com.bandup.content.curation;

import static com.bandup.content.persistence.ContentStore.*;

import com.bandup.content.persistence.ContentStore;
import jakarta.validation.constraints.*;
import java.util.*;
import tools.jackson.databind.ObjectMapper;

@org.springframework.stereotype.Service
@org.springframework.transaction.annotation.Transactional(readOnly = true)
public class PublishedCatalog {
  private final ContentStore store;
  private final ObjectMapper mapper;

  PublishedCatalog(ContentStore store, ObjectMapper mapper) {
    this.store = store;
    this.mapper = mapper;
  }

  public List<Map<String, Object>> skills() {
    return store.rows("SELECT to_jsonb(t)::text FROM skill t ORDER BY id", Map.of());
  }

  Map<String, Object> catalog(
      int limit,
      UUID cursor,
      String skill,
      String type,
      String track,
      String q,
      String difficulty,
      boolean includeLevels) {
    if (invalidFilter(q, 100) || invalidFilter(difficulty, 30))
      throw problem(422, "VALIDATION_FAILED", "Check the search and difficulty filters.");
    if (limit < 1
        || limit > 50
        || !Set.of("Academic", "General Training").contains(track)
        || type != null
            && !Set.of(
                    "WRITING_TASK_1",
                    "WRITING_TASK_2",
                    "DIAGNOSTIC",
                    "TRANSFER",
                    "READING",
                    "LISTENING")
                .contains(type))
      throw problem(422, "VALIDATION_FAILED", "Check the catalog filters.");
    var params = new HashMap<String, Object>();
    params.put("limit", limit + 1);
    params.put("track", track);
    String filters = type == null ? " AND v.type IN ('WRITING_TASK_1','WRITING_TASK_2')" : "";
    if (skill != null) {
      filters += " AND v.skill_id=:skill";
      params.put("skill", skill);
    }
    if (type != null) {
      filters += " AND v.type=:type";
      params.put("type", type);
    }
    List<String> levels = null;
    if (includeLevels) {
      String scope =
          " FROM content_item i JOIN content_version v ON v.id=i.active_version_id JOIN source s ON s.id=v.source_id WHERE "
              + publicWhere()
              + " AND v.track=:track"
              + filters;
      levels =
          store
              .rows(
                  "SELECT DISTINCT jsonb_build_object('level',v.difficulty)::text AS level"
                      + scope
                      + " ORDER BY level",
                  params)
              .stream()
              .map(row -> (String) row.get("level"))
              .filter(Objects::nonNull)
              .toList();
    }
    if (q != null) {
      filters +=
          " AND (strpos(lower(v.title),lower(:query))>0 OR strpos(lower(v.objective),lower(:query))>0)";
      params.put("query", q.strip());
    }
    if (difficulty != null) {
      filters += " AND v.difficulty=:difficulty";
      params.put("difficulty", difficulty);
    }
    if (cursor != null) {
      filters += " AND v.id>:cursor";
      params.put("cursor", cursor);
    }
    var found =
        store.rows(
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
    if (levels != null) result.put("levels", levels);
    result.put("nextCursor", more ? items.getLast().get("versionId") : null);
    return result;
  }

  private static boolean invalidFilter(String text, int max) {
    return text != null
        && (text.isBlank()
            || text.length() > max
            || text.codePoints().anyMatch(Character::isISOControl));
  }

  public Map<String, Object> item(UUID id, UUID versionId) {
    var params = new HashMap<String, Object>();
    params.put("id", id);
    String exact = "";
    if (versionId != null) {
      exact = " AND v.id=:version";
      params.put("version", versionId);
    }
    return fingerprinted(
        store.one(publicSelect() + " WHERE " + publicWhere() + " AND i.id=:id" + exact, params));
  }

  public Map<String, Object> fingerprinted(Map<String, Object> item) {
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
    if ("READING".equals(item.get("type")))
      fingerprint = hash(body.path("prompt").asString() + "\n" + fingerprint);
    if ("LISTENING".equals(item.get("type")))
      fingerprint = hash(body.path("audioHash").asString() + "\n" + fingerprint);
    item.put("taskFingerprint", fingerprint);
    if (Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING").contains(item.get("type")))
      item.put("contentHash", fingerprint);
    return item;
  }

  private static String normalize(String text) {
    return text.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
  }

  byte[] audio(UUID id, UUID version) {
    var row =
        store.one(
            "SELECT jsonb_build_object('wave',v.body->>'wave')::text FROM content_item i JOIN content_version v ON v.id=i.active_version_id JOIN source s ON s.id=v.source_id WHERE i.id=:id AND v.id=:version AND v.type='LISTENING' AND v.approval_policy='INDEPENDENT_REVIEW' AND "
                + publicWhere(),
            Map.of("id", id, "version", version));
    return Base64.getDecoder().decode((String) row.get("wave"));
  }

  private String publicSelect() {
    return """
    SELECT (jsonb_build_object('id',i.id,'versionId',v.id,'revision',v.revision,'title',v.title,
      'type',v.type,'track',v.track,'language',v.language,'skillId',v.skill_id,'objective',v.objective,
      'prompt',v.body->>'prompt','minutes',v.body->'minutes','minWords',v.body->'minWords',
      'difficulty',v.difficulty,'approvalPolicy',v.approval_policy,'policyVersion',v.body->>'policyVersion','prerequisites',COALESCE(v.body->'prerequisites','[]'::jsonb),'writingTask',v.body->'writingTask',
      'questions',(SELECT jsonb_agg(CASE WHEN v.type IN ('READING','LISTENING') THEN q-'answer'-'explanation'-'patternKey'-'critical' ELSE q-'answer'-'explanation' END ORDER BY q->>'id') FROM jsonb_array_elements(COALESCE(v.body->'questions','[]'::jsonb)) q),
      'source',jsonb_build_object('id',s.id,'label',s.title,'attribution',s.attribution),'contentHash',v.content_hash) || CASE WHEN v.type='LISTENING' THEN jsonb_build_object('audioHash',v.body->'audioHash','durationMs',v.body->'durationMs') ELSE '{}'::jsonb END)::text
    FROM content_item i JOIN content_version v ON v.id=i.active_version_id JOIN source s ON s.id=v.source_id
    """;
  }

  private String publicWhere() {
    return "v.state='PUBLISHED' AND ((v.approval_policy='INDEPENDENT_REVIEW' AND "
        + RIGHTS
        + ") OR (v.approval_policy='OWNER_APPROVAL' AND s.rights_status='OWNER_CONFIRMED' "
        + "AND s.checked_at IS NOT NULL AND (s.expires_at IS NULL OR s.expires_at>now()))) "
        + "AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb";
  }
}
