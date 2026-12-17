package com.bandup.practice.attempt;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class ExamFinalizer {
  private final JdbcClient db;
  private final ObjectMapper mapper;

  ExamFinalizer(JdbcClient db, ObjectMapper mapper) {
    this.db = db;
    this.mapper = mapper;
  }

  // Caller holds the simulation lock. Both sections become visible in the same transaction.
  void finish(UUID id, boolean expired) {
    db.sql(
            "UPDATE exam_simulation SET state=:state,finished_at=CASE WHEN :expired THEN expires_at ELSE clock_timestamp() END WHERE id=:id AND state='ACTIVE'")
        .param("state", expired ? "EXPIRED" : "SUBMITTED")
        .param("expired", expired)
        .param("id", id)
        .update();
    db.sql(
            "UPDATE exam_section_attempt SET locked_at=(SELECT finished_at FROM exam_simulation WHERE id=:id) WHERE exam_id=:id AND locked_at IS NULL")
        .param("id", id)
        .update();
    db.sql(
            "UPDATE voice_session SET state='COMPLETED',completed_at=now() WHERE id=:id AND cue->>'exam'='true' AND state='OPEN'")
        .param("id", id)
        .update();
    // Only choice responses have a reviewed answer key. Other responses remain locked in the exam.
    db.sql(
            """
            INSERT INTO attempt(id,session_id,owner_id,content_id,content_version_id,content_version,skill_id,track,content_type,content_snapshot,state,revision,started_at,submitted_at)
            SELECT attempt_id,e.id,owner_id,(snapshot->>'id')::uuid,(snapshot->>'versionId')::uuid,(snapshot->>'revision')::bigint,snapshot->>'skillId',track,snapshot->>'type',snapshot,'SUBMITTED',revision+1,e.started_at,s.locked_at
            FROM exam_section_attempt s JOIN exam_simulation e ON e.id=s.exam_id WHERE e.id=:id AND s.position<=2
            """)
        .param("id", id)
        .update();
    db.sql(
            "INSERT INTO response(attempt_id,text) SELECT attempt_id,jsonb_build_object('answers',answers,'assisted',false,'writing','')::text FROM exam_section_attempt WHERE exam_id=:id AND position<=2")
        .param("id", id)
        .update();
    db.sql(
            "INSERT INTO diagnostic_attempt(attempt_id,blueprint_version_id) SELECT id,content_version_id FROM attempt WHERE session_id=:id")
        .param("id", id)
        .update();
    db.sql(
            "INSERT INTO diagnostic_answer SELECT attempt_id,q->>'id',(answers->>(q->>'id'))::integer FROM exam_section_attempt CROSS JOIN LATERAL jsonb_array_elements(snapshot->'questions') q WHERE exam_id=:id")
        .param("id", id)
        .update();
    for (var row :
        db.sql("SELECT a.*,'INDEPENDENT' AS mode FROM attempt a WHERE session_id=:id")
            .param("id", id)
            .query()
            .listOfRows())
      SubmissionEvents.enqueue(
          db,
          mapper,
          row.get("owner_id").toString(),
          (UUID) row.get("id"),
          row,
          ((Number) row.get("revision")).longValue(),
          id.toString());
  }
}
