package com.bandup.assessment.evaluation;

import com.bandup.assessment.client.ServiceHttp;
import com.bandup.assessment.persistence.AssessmentStore;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
class ProjectionController {
  private final AssessmentStore s;
  private final ServiceHttp http;
  private final String practice, ai, content;

  ProjectionController(
      AssessmentStore s,
      ServiceHttp http,
      @Value("${PRACTICE_URL:http://practice-service:8083}") String practice,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai,
      @Value("${CONTENT_URL:http://content-service:8082}") String content) {
    this.content = content;
    this.s = s;
    this.http = http;
    this.practice = practice;
    this.ai = ai;
  }

  @GetMapping("/internal/assessments/{id}/projection")
  Map<String, Object> get(@PathVariable UUID id, @RequestParam String ownerId) {
    var e =
        s.one(
            "SELECT (to_jsonb(e)||jsonb_build_object('jobId',j.ai_job_id,'latestAcceptedRevision',(SELECT max(revision) FROM evaluation WHERE attempt_id=e.attempt_id AND status='COMPLETED')))::text FROM evaluation e JOIN assessment_job j ON j.evaluation_id=e.id WHERE e.id=:id AND e.owner_id=:owner",
            Map.of("id", id, "owner", ownerId));
    var out = new LinkedHashMap<String, Object>();
    for (String k :
        List.of(
            "id",
            "owner_id",
            "attempt_id",
            "revision",
            "submitted_revision",
            "status",
            "evaluated_at",
            "latestAcceptedRevision",
            "rubric_version")) out.put(k, e.get(k));
    if (!"COMPLETED".equals(e.get("status"))) return out;
    boolean objective = "exact-choice-v1".equals(e.get("rubric_version"));
    if (!objective) http.get(ai + "/internal/ai/jobs/" + e.get("jobId"));
    var context =
        s.rows(
            "SELECT body::text FROM evaluation_context WHERE evaluation_id=:id", Map.of("id", id));
    var bound =
        context.isEmpty()
            ? AssessmentWorker.context(
                http.get(
                    practice
                        + "/internal/practice/attempts/"
                        + e.get("attempt_id")
                        + "?purpose=ASSESSMENT&ownerId="
                        + ServiceHttp.encode(ownerId)
                        + "&revision="
                        + e.get("submitted_revision")))
            : context.getFirst();
    if (objective)
      http.get(content + "/internal/content/bank/" + bound.get("contentVersionId") + "/key");
    out.put("context", bound);
    out.put("feedback", e.get("feedback"));
    out.put("measurement", objective ? "REVIEWED_OBJECTIVE" : "PROVISIONAL_AI");
    return out;
  }
}
