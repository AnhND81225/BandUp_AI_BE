package com.bandup.aitutor;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class AiEngine {
  private final AiStore s;
  private final ServiceHttp http;
  private final AiProvider provider;
  private final UsageLedger ledger;
  private final String practice, content, assessment, profile, textModel, embeddingModel;
  private final boolean enabled;

  AiEngine(
      AiStore s,
      ServiceHttp http,
      AiProvider provider,
      UsageLedger ledger,
      @Value("${PRACTICE_URL:http://practice-service:8083}") String practice,
      @Value("${CONTENT_URL:http://content-service:8082}") String content,
      @Value("${ASSESSMENT_URL:http://assessment-service:8084}") String assessment,
      @Value("${PROFILE_URL:http://learning-profile-service:8085}") String profile,
      @Value("${OPENAI_TEXT_MODEL:unconfigured}") String textModel,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String embeddingModel,
      @Value("${bandup.ai.worker.enabled:true}") boolean enabled) {
    this.s = s;
    this.http = http;
    this.provider = provider;
    this.ledger = ledger;
    this.practice = practice;
    this.content = content;
    this.assessment = assessment;
    this.profile = profile;
    this.textModel = textModel;
    this.embeddingModel = embeddingModel;
    this.enabled = enabled;
  }

  Map<String, Object> snapshot(String owner, UUID attempt, String purpose, Long revision) {
    var value =
        http.get(
            practice
                + "/internal/practice/attempts/"
                + attempt
                + "?purpose="
                + purpose
                + "&ownerId="
                + ServiceHttp.encode(owner)
                + (revision == null ? "" : "&revision=" + revision));
    if (!owner.equals(value.get("ownerId")) || !attempt.toString().equals(value.get("id")))
      throw AiStore.error(403, "ACCESS_DENIED", "The practice relationship could not be verified.");
    return value;
  }

  @Scheduled(fixedDelayString = "${bandup.ai.delay-ms:1000}")
  void tick() {
    if (!enabled) return;
    try {
      runOne();
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(AiEngine.class)
          .warn("AI storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  boolean runOne() {
    UUID lease = UUID.randomUUID();
    var job =
        s.tx.execute(status -> {
          s.db
              .sql(
                  "UPDATE ai_quota_reservation SET state='UNKNOWN' WHERE state='RESERVED' AND expires_at<now()")
              .update();
          s.db
              .sql(
                  "UPDATE ai_call_usage SET status='AI_CALL_OUTCOME_UNKNOWN' WHERE status='STARTED' AND call_id IN(SELECT id FROM ai_quota_reservation WHERE state='UNKNOWN')")
              .update();
          // A crashed call can have unknown provider billing. Never automatically reissue it.
          s.db
              .sql(
                  "UPDATE ai_job SET state='REVIEW_NEEDED',error_code='AI_CALL_OUTCOME_UNKNOWN',lease_id=NULL,lease_until=NULL,revision=revision+1 WHERE state IN ('RUNNING','CANCEL_REQUESTED') AND lease_until<now()")
              .update();
          var jobs =
              s.rows(
                  "SELECT to_jsonb(j)::text FROM ai_job j WHERE state='QUEUED' ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED",
                  Map.of());
          if (jobs.isEmpty()) return null;
          var j = jobs.getFirst();
          s.db
              .sql(
                  "UPDATE ai_job SET state='RUNNING',lease_id=:lease,lease_until=now()+interval '90 seconds',attempts=attempts+1,revision=revision+1 WHERE id=:id")
              .param("lease", lease)
              .param("id", UUID.fromString(j.get("id").toString()))
              .update();
          return j;
        });
    if (job == null) return false;
    UUID id = UUID.fromString(job.get("id").toString());
    String state = "COMPLETED", code = null;
    Map<String, Object> result = null;
    try {
      result = execute(job);
    } catch (Exception ex) {
      code = safeCode(ex);
      state =
          Set.of(
                      "AI_OUTPUT_INVALID",
                      "AI_EVIDENCE_INVALID",
                      "AI_REFUSED",
                      "AI_OUTPUT_INCOMPLETE",
                      "RAG_CITATION_INVALID",
                      "AI_CALL_OUTCOME_UNKNOWN")
                  .contains(code)
              ? "REVIEW_NEEDED"
              : "FAILED";
      org.slf4j.LoggerFactory.getLogger(AiEngine.class)
          .warn("AI job retained: code={}, type={}", code, ex.getClass().getSimpleName());
    }
    final String outcome = state, error = code;
    final Map<String, Object> value = result;
    s.tx.executeWithoutResult(status -> {
      var current =
          s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id FOR UPDATE", Map.of("id", id));
      if (!lease.toString().equals(current.get("lease_id"))) return;
      boolean cancelled = current.get("state").equals("CANCEL_REQUESTED");
      String next = cancelled ? "CANCELLED" : outcome;
      s.db
          .sql(
              "UPDATE ai_job SET state=:state,result=CAST(:result AS jsonb),error_code=:error,finished_at=now(),lease_id=NULL,lease_until=NULL,revision=revision+1 WHERE id=:id")
          .param("id", id)
          .param("state", next)
          .param("result", cancelled || value == null ? null : s.json(value))
          .param("error", cancelled ? "AI_JOB_CANCELLED" : error)
          .update();
      if (!cancelled && value != null && job.get("thread_id") != null)
        s.db
            .sql(
                "INSERT INTO coach_message(id,thread_id,job_id,role,text) VALUES(:id,:thread,:job,'ASSISTANT',:text) ON CONFLICT(job_id,role) DO NOTHING")
            .param("id", UUID.randomUUID())
            .param("thread", UUID.fromString(job.get("thread_id").toString()))
            .param("job", id)
            .param("text", value.get("reply"))
            .update();
    });
    return true;
  }

  private Map<String, Object> execute(Map<String, Object> job) {
    if (provider instanceof DisabledProvider)
      throw AiStore.error(
          503,
          "AI_PROVIDER_NOT_CONFIGURED",
          "AI provider is disabled. Your work is retained; configure approved runtime access before retrying.");
    UUID id = UUID.fromString(job.get("id").toString()),
        attempt = UUID.fromString(job.get("attempt_id").toString());
    String owner = job.get("owner_id").toString(), feature = job.get("feature").toString();
    var payload = s.parse(s.json(job.get("payload")));
    Long revision = payload.get("submittedRevision") instanceof Number n ? n.longValue() : null;
    var snapshot =
        snapshot(
            owner,
            attempt,
            feature.equals("ASSESSMENT")
                ? "ASSESSMENT"
                : feature.equals("REVISION")
                    ? "REVISION"
                    : feature.equals("SPEAKING_TEXT") ? "SPEAKING_TEXT" : "COACH",
            revision);
    var task =
        http.get(
            content
                + "/internal/content/items/"
                + snapshot.get("contentId")
                + "?versionId="
                + snapshot.get("contentVersionId"));
    if (!snapshot.get("contentVersionId").equals(task.get("versionId"))
        || !snapshot.get("skillId").equals(task.get("skillId")))
      throw AiStore.error(
          422,
          "CONTENT_NOT_AVAILABLE",
          "The original task is no longer eligible; the submitted work is retained.");
    String type = snapshot.get("contentType").toString(),
        rubricVersion = type.equals("WRITING_TASK_1") ? "writing-task1-v1" : "writing-task2-v1";
    if (feature.equals("ASSESSMENT") && !rubricVersion.equals(payload.get("rubricVersion")))
      throw AiStore.error(
          422,
          "ASSESSMENT_RUBRIC_MISMATCH",
          "The task requires its exact reviewed rubric revision.");
    List<String> rubric =
        List.of(
            type.equals("WRITING_TASK_1") ? "TASK_ACHIEVEMENT" : "TASK_RESPONSE",
            "COHERENCE_COHESION",
            "LEXICAL_RESOURCE",
            "GRAMMATICAL_RANGE_ACCURACY");
    var learnerContext = new LinkedHashMap<String, Object>();
    String contextNotice = "NOT_REQUESTED";
    if (!feature.equals("ASSESSMENT")) {
      try {
        var context =
            http.get(
                profile
                    + "/internal/profile/learner-context?ownerId="
                    + ServiceHttp.encode(owner)
                    + "&attemptId="
                    + attempt
                    + "&jobId="
                    + id
                    + "&purpose="
                    + feature);
        if (context == null)
          throw AiStore.error(
              503, "PROFILE_CONTEXT_UNAVAILABLE", "Learner projection is unavailable.");
        if (!id.toString().equals(Objects.toString(context.get("jobId")))
            || !attempt.toString().equals(Objects.toString(context.get("attemptId")))
            || !snapshot.get("skillId").equals(context.get("selectedSkillId")))
          throw AiStore.error(
              403, "ACCESS_DENIED", "The learner projection does not match the verified job.");
        if (s.json(context).length() > 12000)
          throw AiStore.error(
              503, "PROFILE_CONTEXT_UNAVAILABLE", "Learner projection exceeds the context budget.");
        learnerContext.putAll(context);
        contextNotice = "CURRENT_AS_OF";
        if (!s.json
            .valueToTree(context.get("projection"))
            .path("status")
            .asString()
            .equals("CURRENT_AS_OF")) contextNotice = "PROJECTION_INCOMPLETE";
      } catch (DomainProblem ex) {
        if (ex.getStatusCode().value() == 403) throw ex;
        contextNotice = "PROFILE_CONTEXT_UNAVAILABLE";
      }
    }
    String query = Objects.toString(task.get("objective"), "") + " " + task.get("skillId");
    // Shared query gets bounded taxonomy terms only. Private context stays in the owned job input.
    for (var m : s.json.valueToTree(learnerContext.get("mistakes"))) {
      String skill = m.path("skillId").asString(), pattern = m.path("patternKey").asString();
      if (skill.matches("[a-z0-9_.-]{1,80}") && pattern.matches("[a-z0-9_.-]{1,80}"))
        query += " " + skill + " " + pattern;
    }

    int queryEnd = Math.min(query.length(), 1000);
    if (queryEnd < query.length()
        && queryEnd > 0
        && Character.isHighSurrogate(query.charAt(queryEnd - 1))) queryEnd--;
    String queryText = query.substring(0, queryEnd);
    var vector = embedMetered(id, owner, "QUERY_EMBEDDING", query);
    var retrieval =
        http.call(
            "POST",
            content + "/internal/content/retrieval",
            Map.of(
                "vector",
                vector.values(),
                "model",
                embeddingModel,
                "track",
                snapshot.get("track"),
                "skillId",
                snapshot.get("skillId"),
                "language",
                task.get("language"),
                "purpose",
                feature,
                "mode",
                snapshot.get("mode"),
                "topK",
                3,
                "queryText",
                queryText));
    if (!"FOUND".equals(retrieval.get("status")))
      throw AiStore.error(
          422,
          "RAG_NO_CONTEXT",
          "No eligible reviewed knowledge was found. Your work is saved; ask for reviewed material before retrying AI feedback.");
    var hits = s.json.valueToTree(retrieval.get("hits"));
    int contextBytes = 0;
    var selected = new ArrayList<Map<String, Object>>();
    for (var hit : hits) {
      int bytes = hit.path("text").asString().getBytes(StandardCharsets.UTF_8).length;
      if (contextBytes + bytes > 12000) continue;
      selected.add(s.parse(hit.toString()));
      contextBytes += bytes;
    }
    if (selected.isEmpty())
      throw AiStore.error(
          422,
          "RAG_CONTEXT_TOO_LARGE",
          "Required evidence does not fit the approved context budget.");
    var input = new LinkedHashMap<String, Object>();
    input.put("feature", feature);
    input.put("task", task.get("prompt"));
    input.put("rubric", rubric);
    input.put("rubricVersion", rubricVersion);
    input.put("skillId", snapshot.get("skillId"));
    input.put("essay", snapshot.get("text"));
    input.put("hits", selected);
    input.put("learnerContext", learnerContext);
    input.put("learnerContextNotice", contextNotice);
    if (payload.get("question") != null) input.put("question", payload.get("question"));
    if (job.get("thread_id") != null)
      input.put(
          "history",
          s.rows(
              "SELECT jsonb_build_object('role',role,'text',text)::text FROM (SELECT role,text,created_at,id FROM coach_message WHERE thread_id=:id ORDER BY created_at DESC,id DESC LIMIT 8) m ORDER BY created_at,id",
              Map.of("id", UUID.fromString(job.get("thread_id").toString()))));
    if (feature.equals("REVISION")) {
      var finding =
          http.get(
              assessment
                  + "/internal/assessments/"
                  + payload.get("assessmentId")
                  + "/findings/"
                  + payload.get("findingId")
                  + "?ownerId="
                  + ServiceHttp.encode(owner)
                  + "&attemptId="
                  + attempt);
      if (!snapshot.get("revision").equals(finding.get("submittedRevision")))
        throw AiStore.error(
            409,
            "ASSESSMENT_REVISION_MISMATCH",
            "The finding belongs to another submitted revision.");
      input.put("targetFinding", finding.get("finding"));
      input.put("revision", payload.get("revision"));
    }
    String instructions =
        s.db
                .sql("SELECT instructions FROM prompt_version WHERE id='grounded-writing-v1'")
                .query(String.class)
                .single()
            + " Return exactly four task-specific criteria. Quotes in findings must match UTF-16 offsets in essay. Cite only selected chunk/version IDs with exact source excerpts. A correction check is assisted, never mastery. For speaking text do not claim pronunciation, WPM or audio analysis. Scores remain null until a qualified benchmark is accepted.";
    String data = s.json(input);
    var reservation =
        ledger.reserve(
            id,
            owner,
            feature,
            textModel,
            data.getBytes(StandardCharsets.UTF_8).length
                + instructions.getBytes(StandardCharsets.UTF_8).length
                + 1024,
            2048,
            "TEXT");
    long start = System.nanoTime();
    AiProvider.Text answer;
    try {
      answer = provider.generate(instructions, data, textModel, reservation.maxOutput());
      ledger.settle(
          reservation.id(), answer.usage(), "COMPLETED", (System.nanoTime() - start) / 1000000);
    } catch (Exception ex) {
      ledger.settle(
          reservation.id(),
          ex instanceof ProviderFailure failure ? failure.usage : null,
          safeCode(ex),
          (System.nanoTime() - start) / 1000000);
      throw ex;
    }
    if (feature.equals("REVISION") && Boolean.TRUE.equals(answer.body().passed)) {
      String revisionText = Objects.toString(payload.get("revision"), "").trim();
      if (revisionText.equals(snapshot.get("text").toString().trim()))
        throw new ProviderFailure("AI_EVIDENCE_INVALID", answer.usage());
    }
    var result = validate(answer.body(), snapshot, rubric, selected);
    verify(retrieval.get("retrievalId"), result.get("citations"));
    result.put("learnerContextNotice", contextNotice);
    result.put("learnerProjection", learnerContext.get("projection"));
    result.put("retrievalId", retrieval.get("retrievalId"));
    result.put("promptVersion", "grounded-writing-v1");
    result.put("rubricVersion", rubricVersion);
    result.put("scorerVersion", "grounded-writing-v1");
    result.put("model", textModel);
    result.put("resolvedModel", answer.usage().resolvedModel());
    result.put("callId", reservation.id());
    result.put("providerMode", answer.usage().simulated() ? "SIMULATED" : "OPENAI");
    result.put("isOfficial", false);
    return result;
  }

  AiProvider.Vector embedMetered(UUID job, String owner, String feature, String text) {
    if (provider instanceof DisabledProvider)
      throw AiStore.error(
          503,
          "AI_PROVIDER_NOT_CONFIGURED",
          "Embedding provider is disabled; no provider call was made.");
    var reservation =
        ledger.reserve(
            job,
            owner,
            feature,
            embeddingModel,
            text.getBytes(StandardCharsets.UTF_8).length,
            0,
            "EMBEDDING");
    long start = System.nanoTime();
    try {
      var value = provider.embed(text, embeddingModel);
      ledger.settle(
          reservation.id(), value.usage(), "COMPLETED", (System.nanoTime() - start) / 1000000);
      if (value.values().size() != 1536
          || value.values().stream().anyMatch(v -> v == null || !Double.isFinite(v))
          || value.values().stream().allMatch(v -> v == 0))
        throw new ProviderFailure("AI_VECTOR_INVALID", value.usage());
      return value;
    } catch (Exception ex) {
      ledger.settle(
          reservation.id(),
          ex instanceof ProviderFailure failure ? failure.usage : null,
          safeCode(ex),
          (System.nanoTime() - start) / 1000000);
      throw ex;
    }
  }

  void verify(Object retrievalId, Object citations) {
    http.call(
        "POST",
        content + "/internal/content/retrieval/verify",
        Map.of(
            "retrievalId",
            retrievalId,
            "citations",
            s.json
                .valueToTree(citations)
                .valueStream()
                .map(c ->
                    Map.of(
                        "chunkId",
                        c.path("chunkId").asString(),
                        "documentVersionId",
                        c.path("documentVersionId").asString()))
                .toList()));
  }

  Map<String, Boolean> verifyBatch(List<Map<String, Object>> results) {
    if (results.isEmpty()) return Map.of();
    var requests =
        results.stream()
            .map(r ->
                Map.of(
                    "retrievalId",
                    r.get("retrievalId"),
                    "citations",
                    s.json
                        .valueToTree(r.get("citations"))
                        .valueStream()
                        .map(c ->
                            Map.of(
                                "chunkId",
                                c.path("chunkId").asString(),
                                "documentVersionId",
                                c.path("documentVersionId").asString()))
                        .toList()))
            .toList();
    var value =
        http.call(
            "POST",
            content + "/internal/content/retrieval/verify-batch",
            Map.of("requests", requests));
    var allowed = new HashMap<String, Boolean>();
    s.json
        .valueToTree(value.get("validations"))
        .properties()
        .forEach(e -> allowed.put(e.getKey(), e.getValue().asBoolean()));
    return allowed;
  }

  static String safeCode(Exception ex) {
    if (ex instanceof ProviderFailure failure) return failure.code;
    if (ex instanceof DomainProblem p) return p.code;
    if (ex instanceof com.openai.errors.RateLimitException) return "AI_PROVIDER_RATE_LIMITED";
    if (ex instanceof com.openai.errors.OpenAIServiceException service)
      return service.statusCode() >= 500 ? "AI_PROVIDER_UNAVAILABLE" : "AI_PROVIDER_REJECTED";
    if (ex instanceof com.openai.errors.OpenAIIoException) return "AI_CALL_OUTCOME_UNKNOWN";
    return "AI_OUTPUT_INVALID";
  }

  static Map<String, Object> validate(
      Feedback body,
      Map<String, Object> snapshot,
      List<String> rubric,
      List<Map<String, Object>> hits) {
    if (body == null
        || blank(body.summary)
        || blank(body.reply)
        || blank(body.nextAction)
        || blank(body.uncertainty)
        || body.passed == null
        || body.criteria == null
        || body.criteria.size() != 4
        || body.findings == null
        || body.findings.size() > 30
        || body.citations == null
        || body.citations.isEmpty()
        || body.citations.size() > 6) throw new ProviderFailure("AI_OUTPUT_INVALID", null);
    var criteria = new ArrayList<Map<String, Object>>();
    var names = new HashSet<>(rubric);
    for (var criterion : body.criteria) {
      if (!names.remove(criterion.criterion) || blank(criterion.why) || blank(criterion.how))
        throw new ProviderFailure("AI_OUTPUT_INVALID", null);
      band(criterion.score);
      var value = new LinkedHashMap<String, Object>();
      value.put("criterion", criterion.criterion);
      value.put("score", null);
      value.put("why", criterion.why);
      value.put("how", criterion.how);
      criteria.add(value);
    }
    band(body.scoreEstimate);
    String essay = snapshot.get("text").toString();
    var findings = new ArrayList<Map<String, Object>>();
    for (var f : body.findings) {
      if (!rubric.contains(f.criterion)
          || !snapshot.get("skillId").equals(f.skillId)
          || f.start < 0
          || f.end <= f.start
          || f.end > essay.length()
          || !essay.substring(f.start, f.end).equals(f.quote)
          || blank(f.explanation)
          || blank(f.hint1)
          || blank(f.hint2)
          || !Double.isFinite(f.confidence)
          || f.confidence < 0
          || f.confidence > 1
          || blank(f.category)) throw new ProviderFailure("AI_EVIDENCE_INVALID", null);
      var value = new LinkedHashMap<String, Object>();
      value.put("id", UUID.randomUUID());
      value.put("criterion", f.criterion);
      value.put("skillId", f.skillId);
      value.put("start", f.start);
      value.put("end", f.end);
      value.put("quote", f.quote);
      value.put("explanation", f.explanation);
      value.put("hint1", f.hint1);
      value.put("hint2", f.hint2);
      value.put("category", f.category);
      value.put("confidence", f.confidence);
      findings.add(value);
    }
    var citations = new ArrayList<Map<String, Object>>();
    for (var citation : body.citations) {
      var hit =
          hits.stream()
              .filter(h ->
                  Objects.toString(h.get("chunkId")).equals(Objects.toString(citation.chunkId))
                      && Objects.toString(h.get("documentVersionId"))
                          .equals(Objects.toString(citation.documentVersionId)))
              .findFirst()
              .orElseThrow(() -> new ProviderFailure("RAG_CITATION_INVALID", null));
      if (blank(citation.quote) || !hit.get("text").toString().contains(citation.quote))
        throw new ProviderFailure("RAG_CITATION_INVALID", null);
      var c = new LinkedHashMap<String, Object>();
      c.put("chunkId", citation.chunkId);
      c.put("documentVersionId", citation.documentVersionId);
      c.put("quote", citation.quote);
      c.put("label", hit.get("label"));
      c.put("url", hit.get("sourceUrl"));
      c.put("attribution", hit.get("attribution"));
      citations.add(c);
    }
    var result = new LinkedHashMap<String, Object>();
    result.put("summary", body.summary);
    result.put("reply", body.reply);
    result.put("nextAction", body.nextAction);
    result.put("uncertainty", body.uncertainty);
    result.put("passed", body.passed);
    result.put("scoreEstimate", null);
    result.put("scoreStatus", "CALIBRATION_REQUIRED");
    result.put("criteria", criteria);
    result.put("findings", findings);
    result.put("citations", citations);
    result.put("groundingStatus", "GROUNDED");
    return result;
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank() || value.length() > 8000;
  }

  private static void band(Optional<Double> value) {
    if (value != null && value.isPresent()) {
      double band = value.get();
      if (!Double.isFinite(band) || band < 0 || band > 9 || band * 2 != Math.rint(band * 2))
        throw new ProviderFailure("AI_OUTPUT_INVALID", null);
    }
  }
}
