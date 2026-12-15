package com.bandup.practice.attempt;

import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

final class SubmissionEvents {
  private SubmissionEvents() {}

  static UUID enqueue(
      JdbcClient db,
      ObjectMapper mapper,
      String owner,
      UUID id,
      Map<String, Object> row,
      long next,
      String correlation) {
    UUID eventId = UUID.randomUUID();
    var payload =
        Map.of(
            "attemptId",
            id,
            "contentId",
            row.get("content_id"),
            "contentVersionId",
            row.get("content_version_id"),
            "contentVersion",
            row.get("content_version"),
            "skillId",
            row.get("skill_id"),
            "track",
            row.get("track"),
            "contentType",
            row.get("content_type"),
            "mode",
            row.get("mode"),
            "policyVersion",
            Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING")
                    .contains(row.get("content_type"))
                ? "exact-choice-v1"
                : row.get("policy_version"));
    var envelope =
        Map.of(
            "eventId",
            eventId,
            "type",
            "attempt.submitted",
            "schemaVersion",
            "LISTENING".equals(row.get("content_type"))
                ? 4
                : "READING".equals(row.get("content_type"))
                    ? 3
                    : Set.of("DIAGNOSTIC", "TRANSFER").contains(row.get("content_type")) ? 2 : 1,
            "occurredAt",
            Instant.now().toString(),
            "ownerId",
            owner,
            "aggregateId",
            id,
            "aggregateRevision",
            next,
            "correlationId",
            correlation,
            "payload",
            payload);
    db.sql(
            "INSERT INTO outbox_event(id,aggregate_id,event_type,envelope) VALUES(:id,:attempt,'attempt.submitted',CAST(:event AS jsonb))")
        .param("id", eventId)
        .param("attempt", id)
        .param("event", mapper.writeValueAsString(envelope))
        .update();
    return eventId;
  }
}
