package com.bandup.practice.attempt;

import com.bandup.practice.exception.PracticeProblem;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class RecentAttemptQuery {
  record Summary(
      UUID id,
      String state,
      long revision,
      Instant startedAt,
      Instant submittedAt,
      UUID contentId,
      UUID contentVersionId,
      String contentType,
      String title,
      String mode,
      String track) {}

  private final JdbcClient db;

  RecentAttemptQuery(JdbcClient db) {
    this.db = db;
  }

  List<Summary> list(
      String owner, UUID contentVersion, int limit, UUID cursor, boolean writingOnly) {
    if (limit < 1 || limit > 50)
      throw new PracticeProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "VALIDATION_FAILED",
          "Choose a recent-attempt limit between 1 and 50.",
          "limit");
    var parameters = new HashMap<String, Object>();
    parameters.put("owner", owner);
    parameters.put("limit", limit);
    String filters = "";
    if (contentVersion != null) {
      filters += " AND a.content_version_id=:content";
      parameters.put("content", contentVersion);
    }
    if (writingOnly) filters += " AND a.content_type IN ('WRITING_TASK_1','WRITING_TASK_2')";
    if (cursor != null) {
      Instant started =
          db.sql("SELECT started_at FROM attempt WHERE id=:id AND owner_id=:owner")
              .param("id", cursor)
              .param("owner", owner)
              .query((r, n) -> r.getTimestamp(1).toInstant())
              .optional()
              .orElseThrow(() ->
                  new PracticeProblem(
                      HttpStatus.NOT_FOUND,
                      "RESOURCE_NOT_FOUND",
                      "Saved attempt unavailable.",
                      null));
      filters += " AND (a.started_at,a.id)<(:started,:cursor)";
      parameters.put("started", java.sql.Timestamp.from(started));
      parameters.put("cursor", cursor);
    }
    // ponytail: existing owner index bounds this query; add an owner/time index only after measured
    // sort pressure.
    return db.sql(
            """
            SELECT a.id,a.state,a.revision,a.started_at,a.submitted_at,a.content_id,a.content_version_id,a.content_type,
            a.content_snapshot->>'title' title,s.mode,a.track
            FROM attempt a JOIN practice_session s ON s.id=a.session_id
            WHERE a.owner_id=:owner
            """
                + filters
                + " ORDER BY a.started_at DESC,a.id DESC LIMIT :limit")
        .params(parameters)
        .query((r, n) ->
            new Summary(
                r.getObject("id", UUID.class),
                r.getString("state"),
                r.getLong("revision"),
                r.getTimestamp("started_at").toInstant(),
                r.getTimestamp("submitted_at") == null
                    ? null
                    : r.getTimestamp("submitted_at").toInstant(),
                r.getObject("content_id", UUID.class),
                r.getObject("content_version_id", UUID.class),
                r.getString("content_type"),
                r.getString("title"),
                r.getString("mode"),
                r.getString("track")))
        .list();
  }
}
