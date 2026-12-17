package com.bandup.content.bank;

import static com.bandup.content.persistence.ContentStore.*;

import com.bandup.content.persistence.ContentStore;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ExamBlueprints {
  private final ContentStore store;
  private final JdbcClient db;

  ExamBlueprints(ContentStore store, JdbcClient db) {
    this.store = store;
    this.db = db;
  }

  private static String eligible(String alias) {
    return alias
        + ".state='PUBLISHED' AND "
        + alias
        + ".approval_policy='INDEPENDENT_REVIEW' AND EXISTS(SELECT FROM content_item i JOIN source s ON s.id="
        + alias
        + ".source_id WHERE i.active_version_id="
        + alias
        + ".id AND "
        + RIGHTS
        + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb)";
  }

  private static final String READY =
      eligible("l")
          + " AND "
          + eligible("r")
          + " AND l.track=r.track AND l.type='LISTENING' AND r.type='READING'";
  private static final String EXTRA =
      " AND w.track=l.track AND d.track=l.track AND w.type='WRITING_TASK_2' AND d.type='WRITING_TASK_2' AND w.id<>d.id AND "
          + eligible("w")
          + " AND "
          + eligible("d");
  private static final String AVAILABLE = READY + " AND (b.writing IS NULL OR (true" + EXTRA + "))";
  private static final String FROM =
      " FROM exam_blueprint b JOIN content_version l ON l.id=b.listening JOIN content_version r ON r.id=b.reading LEFT JOIN content_version w ON w.id=b.writing LEFT JOIN content_version d ON d.id=b.discussion ";

  List<Map<String, Object>> list(String track) {
    String fields =
        """
        SELECT (jsonb_build_object('id',b.id,'title',b.title,'track',l.track,'state',b.state,
        'minutes',(l.body->>'minutes')::int+(r.body->>'minutes')::int + CASE WHEN w.id IS NULL THEN 0 ELSE (w.body->>'minutes')::int + 4 END,
        'sections',jsonb_build_array(jsonb_build_object('id',l.item_id,'versionId',l.id,'title',l.title,'type',l.type),
        jsonb_build_object('id',r.item_id,'versionId',r.id,'title',r.title,'type',r.type)) ||
        CASE WHEN w.id IS NULL THEN '[]'::jsonb ELSE jsonb_build_array(
          jsonb_build_object('id',w.item_id,'versionId',w.id,'title',w.title,'type','WRITING'),
          jsonb_build_object('id',d.item_id,'versionId',d.id,'title',d.title,'type','SPEAKING')) END)
        """;
    return store.rows(
        fields
            + (track == null ? "||jsonb_build_object('evidence',b.evidence)" : "")
            + ")::text"
            + FROM
            + (track == null
                ? ""
                : " WHERE b.state='PUBLISHED' AND l.track=:track AND " + AVAILABLE)
            + " ORDER BY b.created_at DESC,b.id LIMIT 100",
        track == null ? Map.of() : Map.of("track", track));
  }

  @Transactional
  public Map<String, Object> review(Jwt jwt, UUID key, ExamBlueprintController.Pair p) {
    return store.command(
        jwt,
        key,
        "exam-review",
        p,
        () -> {
          UUID id = UUID.randomUUID();
          boolean full = p.writing() != null;
          if (full != (p.discussion() != null))
            throw problem(
                422, "VALIDATION_FAILED", "Select both Writing and discussion revisions.");
          String extra = full ? EXTRA + " AND :actor NOT IN (w.author_id,d.author_id)" : "";
          int count =
              db.sql(
                      """
                      INSERT INTO exam_blueprint(id,title,listening,reading,writing,discussion,reviewer,evidence,state)
                      SELECT :id,:title,l.id,r.id,w.id,d.id,:actor,:evidence,'REVIEWED'
                      FROM content_version l CROSS JOIN content_version r
                      LEFT JOIN content_version w ON w.id=:writing LEFT JOIN content_version d ON d.id=:discussion
                      WHERE l.id=:l AND r.id=:r AND :actor NOT IN (l.author_id,r.author_id) AND
                      """
                          + READY
                          + extra)
                  .param("writing", p.writing())
                  .param("discussion", p.discussion())
                  .param("id", id)
                  .param("title", p.title().strip())
                  .param("actor", jwt.getSubject())
                  .param("evidence", p.evidence())
                  .param("l", p.listening())
                  .param("r", p.reading())
                  .update();
          if (count != 1)
            throw problem(
                409,
                "CONTENT_REVIEW_CONFLICT",
                "Select independently authored, published section versions on the same track.");
          store.audit(jwt, "EXAM_REVIEW", id, p.evidence());
          return Map.of("id", id, "state", "REVIEWED");
        });
  }

  @Transactional
  public Map<String, Object> change(Jwt jwt, UUID key, UUID id, String action) {
    return store.command(
        jwt,
        key,
        "exam-" + action,
        id,
        () -> {
          boolean publish = action.equals("publish");
          String state = publish ? "PUBLISHED" : "RETIRED";
          String check =
              publish ? " AND id IN (SELECT b.id" + FROM + "WHERE " + AVAILABLE + ")" : "";
          int n =
              db.sql(
                      "UPDATE exam_blueprint SET state=:state WHERE id=:id AND state=:previous"
                          + check)
                  .param("id", id)
                  .param("state", state)
                  .param("previous", publish ? "REVIEWED" : "PUBLISHED")
                  .update();
          if (n != 1)
            throw problem(
                409, "CONTENT_REVIEW_CONFLICT", "Refresh the reviewed exam and its sections.");
          store.audit(jwt, "EXAM_" + state, id, action);
          return Map.of("id", id, "state", state);
        });
  }
}
