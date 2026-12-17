package com.bandup.practice.attempt;

import com.bandup.practice.client.ContentClient;
import com.bandup.practice.exception.PracticeProblem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/practice")
@PreAuthorize("hasRole('LEARNER')")
class PracticeController {
  private final TransactionTemplate tx;
  private final JdbcClient db;
  private final ObjectMapper mapper;
  private final ContentClient content;
  private final RecentAttemptQuery recent;

  PracticeController(
      TransactionTemplate tx,
      JdbcClient db,
      ObjectMapper mapper,
      ContentClient content,
      RecentAttemptQuery recent) {
    this.tx = tx;
    this.db = db;
    this.mapper = mapper;
    this.content = content;
    this.recent = recent;
  }

  record SessionInput(
      @NotNull @Pattern(regexp = "GUIDED|INDEPENDENT") String mode,
      @NotNull @Pattern(regexp = "Academic|General Training") String track) {}

  record AttemptInput(
      @NotNull UUID sessionId,
      @NotNull UUID contentId,
      @NotNull UUID contentVersionId,
      UUID previousAttemptId) {}

  record DraftInput(
      @NotNull @Size(max = 100000) String text, @NotNull @PositiveOrZero Long expectedRevision) {}

  record SubmitInput(@NotNull @PositiveOrZero Long expectedRevision) {}

  @PostMapping("/sessions")
  @Transactional
  Map<String, Object> session(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody SessionInput input) {
    return command(
        jwt,
        key,
        "session",
        input,
        () -> {
          UUID id = UUID.randomUUID();
          db.sql(
                  "INSERT INTO practice_session(id,owner_id,mode,track) VALUES(:id,:owner,:mode,:track)")
              .param("id", id)
              .param("owner", jwt.getSubject())
              .param("mode", input.mode())
              .param("track", input.track())
              .update();
          return Map.of("id", id, "mode", input.mode(), "track", input.track());
        });
  }

  @PostMapping("/attempts")
  Map<String, Object> start(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody AttemptInput input) {
    var prior = replay(jwt, key, "attempt", input);
    if (prior.isPresent()) return prior.get();
    ownedSession(jwt, input);
    var snapshot = content.current(jwt, input.contentId(), input.contentVersionId());
    content.readiness(jwt, snapshot);
    return tx.execute(status -> startPrepared(jwt, key, input, snapshot));
  }

  private Map<String, Object> ownedSession(Jwt jwt, AttemptInput input) {
    return one(
        "SELECT to_jsonb(s)::text FROM practice_session s WHERE id=:id AND owner_id=:owner AND policy_version NOT IN ('timed-choice-v1','timed-four-v1')",
        Map.of("id", input.sessionId(), "owner", jwt.getSubject()));
  }

  private Map<String, Object> startPrepared(
      Jwt jwt, UUID key, AttemptInput input, Map<String, Object> snapshot) {
    return command(
        jwt,
        key,
        "attempt",
        input,
        () -> {
          var session = ownedSession(jwt, input);
          if (input.previousAttemptId() != null) {
            var previous = owned(jwt, input.previousAttemptId(), false);
            if (!previous.get("state").equals("SUBMITTED")
                || !previous.get("content_id").toString().equals(input.contentId().toString()))
              throw problem(
                  409,
                  "PRACTICE_STEP_NOT_READY",
                  "A reattempt must reference an owned submitted attempt of this content item.");
          }
          if (!session.get("track").equals(snapshot.get("track")))
            throw problem(422, "VALIDATION_FAILED", "Choose content matching the session track.");
          if (!Set.of(
                  "WRITING_TASK_1",
                  "WRITING_TASK_2",
                  "DIAGNOSTIC",
                  "TRANSFER",
                  "READING",
                  "LISTENING")
              .contains(snapshot.get("type")))
            throw problem(422, "VALIDATION_FAILED", "Unsupported practice type.");
          if (Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING")
                  .contains(snapshot.get("type"))
              && !session.get("mode").equals("INDEPENDENT"))
            throw problem(
                409,
                "PRACTICE_STEP_NOT_READY",
                "Objective tasks require an independent session; reported assistance is recorded separately.");
          UUID id = UUID.randomUUID();
          db.sql(
                  """
                  INSERT INTO attempt(id,session_id,owner_id,content_id,content_version_id,content_version,skill_id,track,content_type,content_snapshot,previous_attempt_id)
                  VALUES(:id,:session,:owner,:content,:version,:revision,:skill,:track,:type,CAST(:snapshot AS jsonb),:previous)
                  """)
              .param("id", id)
              .param("session", input.sessionId())
              .param("owner", jwt.getSubject())
              .param("content", input.contentId())
              .param("version", input.contentVersionId())
              .param("revision", snapshot.get("revision"))
              .param("skill", snapshot.get("skillId"))
              .param("track", snapshot.get("track"))
              .param("type", snapshot.get("type"))
              .param("snapshot", json(snapshot))
              .param("previous", input.previousAttemptId())
              .update();
          db.sql("INSERT INTO response(attempt_id) VALUES(:id)").param("id", id).update();
          return read(jwt, id);
        });
  }

  @GetMapping("/attempts/{id}")
  Map<String, Object> get(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, HttpServletRequest request) {
    return read(jwt, id);
  }

  @GetMapping("/attempts")
  List<RecentAttemptQuery.Summary> attempts(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(required = false) UUID contentVersionId,
      @RequestParam(defaultValue = "50") int limit,
      @RequestParam(required = false) UUID cursor,
      @RequestParam(defaultValue = "false") boolean writingOnly) {
    return recent.list(jwt.getSubject(), contentVersionId, limit, cursor, writingOnly);
  }

  @PatchMapping("/attempts/{id}/draft")
  @Transactional
  Map<String, Object> save(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @Valid @RequestBody DraftInput input) {
    var row = owned(jwt, id, true);
    draft(row);
    revision(row, input.expectedRevision());
    if (Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING").contains(row.get("content_type")))
      throw problem(422, "VALIDATION_FAILED", "Use the versioned diagnostic answer form.");
    db.sql("UPDATE response SET text=:text,updated_at=now() WHERE attempt_id=:id")
        .param("text", input.text())
        .param("id", id)
        .update();
    db.sql("UPDATE attempt SET revision=revision+1 WHERE id=:id").param("id", id).update();
    return read(jwt, id);
  }

  @PostMapping("/attempts/{id}/submit")
  ResponseEntity<Map<String, Object>> submit(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody SubmitInput input,
      HttpServletRequest request) {
    var prior = replay(jwt, key, "submit:" + id, input);
    if (prior.isPresent()) return ResponseEntity.accepted().body(prior.get());
    var row =
        one(
            "SELECT jsonb_build_object('content_id',a.content_id,'content_version_id',a.content_version_id,'state',a.state,'revision',a.revision,'text',r.text)::text FROM attempt a JOIN response r ON r.attempt_id=a.id WHERE a.id=:id AND a.owner_id=:owner",
            Map.of("id", id, "owner", jwt.getSubject()));
    if (!"DRAFT".equals(row.get("state"))
        || ((Number) row.get("revision")).longValue() != input.expectedRevision()) {
      var concurrent = replay(jwt, key, "submit:" + id, input);
      if (concurrent.isPresent()) return ResponseEntity.accepted().body(concurrent.get());
      draft(row);
      revision(row, input.expectedRevision());
    }
    if (row.get("text").toString().isBlank())
      throw problem(422, "VALIDATION_FAILED", "Write a response and save it before submitting.");
    var current =
        content.current(
            jwt,
            UUID.fromString(row.get("content_id").toString()),
            UUID.fromString(row.get("content_version_id").toString()));
    var task = linkedWriting(jwt, current, row.get("text").toString());
    return ResponseEntity.accepted()
        .body(tx.execute(status -> submitPrepared(jwt, id, key, input, request, current, task)));
  }

  private Map<String, Object> linkedWriting(Jwt jwt, Map<String, Object> current, String text) {
    if (current.get("writingTask") == null || text.isBlank()) return null;
    String essay = mapper.readTree(text).path("writing").asString("");
    if (essay.isBlank()) return null;
    var writing = mapper.valueToTree(current.get("writingTask"));
    var task =
        content.current(
            jwt,
            UUID.fromString(writing.path("id").asString()),
            UUID.fromString(writing.path("versionId").asString()));
    if (essay.trim().split("\\s+").length < ((Number) task.get("minWords")).intValue()) return null;
    content.readiness(jwt, task);
    return task;
  }

  private Map<String, Object> submitPrepared(
      Jwt jwt,
      UUID id,
      UUID key,
      SubmitInput input,
      HttpServletRequest request,
      Map<String, Object> current,
      Map<String, Object> task) {
    return command(
        jwt,
        key,
        "submit:" + id,
        input,
        () -> {
          var row = owned(jwt, id, true);
          draft(row);
          revision(row, input.expectedRevision());
          String text =
              db.sql("SELECT text FROM response WHERE attempt_id=:id")
                  .param("id", id)
                  .query(String.class)
                  .single();
          if (text.isBlank())
            throw problem(
                422, "VALIDATION_FAILED", "Write a response and save it before submitting.");
          if (!row.get("content_id").equals(current.get("id"))
              || !row.get("content_version_id").equals(current.get("versionId")))
            throw problem(409, "CONTENT_NOT_AVAILABLE", "The task changed. Reload your draft.");
          if (Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING")
              .contains(row.get("content_type")))
            submitAnswers(jwt, id, row, current, task, text, request);
          long next = ((Number) row.get("revision")).longValue() + 1;
          db.sql(
                  "UPDATE attempt SET state='SUBMITTED',submitted_at=now(),revision=revision+1 WHERE id=:id")
              .param("id", id)
              .update();
          UUID eventId =
              SubmissionEvents.enqueue(
                  db,
                  mapper,
                  jwt.getSubject(),
                  id,
                  row,
                  next,
                  Objects.toString(
                      request.getAttribute("requestId"), UUID.randomUUID().toString()));
          return Map.of(
              "id",
              id,
              "state",
              "SUBMITTED",
              "revision",
              next,
              "assessmentStatus",
              "PENDING_ASSESSMENT",
              "eventId",
              eventId);
        });
  }

  record BankDraft(
      @NotNull @Size(max = 30)
          Map<@Pattern(regexp = "[a-zA-Z0-9_-]{1,40}") String, @Min(0) @Max(5) Integer> answers,
      @NotNull Boolean assisted,
      @NotNull @Size(max = 100000) String writing,
      @NotNull @PositiveOrZero Long expectedRevision) {}

  @PatchMapping("/attempts/{id}/answers")
  @Transactional
  Map<String, Object> answers(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @Valid @RequestBody BankDraft input) {
    var row = owned(jwt, id, true);
    draft(row);
    revision(row, input.expectedRevision());
    if (!Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING").contains(row.get("content_type")))
      throw problem(422, "VALIDATION_FAILED", "Choose an objective task.");
    var snapshot = mapper.valueToTree(row.get("content_snapshot"));
    ExamChoices.validateAnswers(snapshot, input.answers());
    if (Set.of("READING", "LISTENING").contains(row.get("content_type"))
        && !input.writing().isEmpty())
      throw problem(422, "VALIDATION_FAILED", "Reading accepts choices only.");
    String old =
        db.sql("SELECT text FROM response WHERE attempt_id=:id")
            .param("id", id)
            .query(String.class)
            .single();
    boolean assisted =
        input.assisted() || (!old.isBlank() && mapper.readTree(old).path("assisted").asBoolean());
    db.sql("UPDATE response SET text=:text,updated_at=now() WHERE attempt_id=:id")
        .param(
            "text",
            json(
                Map.of(
                    "answers", input.answers(), "assisted", assisted, "writing", input.writing())))
        .param("id", id)
        .update();
    db.sql("UPDATE attempt SET revision=revision+1 WHERE id=:id").param("id", id).update();
    return read(jwt, id);
  }

  private void submitAnswers(
      Jwt jwt,
      UUID id,
      Map<String, Object> row,
      Map<String, Object> current,
      Map<String, Object> task,
      String text,
      HttpServletRequest request) {
    var data = mapper.readTree(text);
    if (!data.path("answers").isObject() || !data.path("assisted").isBoolean())
      throw problem(422, "VALIDATION_FAILED", "Save the answer form before submitting.");
    Map<String, Integer> answers =
        mapper.convertValue(
            data.path("answers"),
            new tools.jackson.core.type.TypeReference<Map<String, Integer>>() {});
    ExamChoices.validateAnswers(mapper.valueToTree(current), answers);
    UUID writingId = null;
    var writing = mapper.valueToTree(current.get("writingTask"));
    String essay = data.path("writing").asString("");
    if (task != null) {
      UUID writingSession = UUID.randomUUID();
      db.sql("INSERT INTO practice_session(id,owner_id,mode,track) VALUES(:id,:owner,:mode,:track)")
          .param("id", writingSession)
          .param("owner", jwt.getSubject())
          .param("mode", data.path("assisted").asBoolean() ? "GUIDED" : "INDEPENDENT")
          .param("track", row.get("track"))
          .update();
      var a =
          startPrepared(
              jwt,
              UUID.randomUUID(),
              new AttemptInput(
                  writingSession,
                  UUID.fromString(writing.path("id").asString()),
                  UUID.fromString(writing.path("versionId").asString()),
                  null),
              task);
      writingId = UUID.fromString(a.get("id").toString());
      save(jwt, writingId, new DraftInput(essay, 0L));
      submitPrepared(jwt, writingId, UUID.randomUUID(), new SubmitInput(1L), request, task, null);
    }
    db.sql(
            "INSERT INTO diagnostic_attempt(attempt_id,blueprint_version_id,assisted,writing_attempt_id) VALUES(:id,:version,:assisted,:writing)")
        .param("id", id)
        .param("version", UUID.fromString(row.get("content_version_id").toString()))
        .param("assisted", data.path("assisted").asBoolean())
        .param("writing", writingId)
        .update();
    for (var question : mapper.valueToTree(current.get("questions")))
      db.sql("INSERT INTO diagnostic_answer VALUES(:id,:question,:choice)")
          .param("id", id)
          .param("question", question.path("id").asString())
          .param("choice", answers.get(question.path("id").asString()), java.sql.Types.INTEGER)
          .update();
  }

  @GetMapping("/diagnostics")
  List<Map<String, Object>> diagnostics(@AuthenticationPrincipal Jwt jwt) {
    return rows(
        "SELECT jsonb_build_object('id',id,'title',content_snapshot->>'title','state',state,'startedAt',started_at,'contentVersionId',content_version_id)::text FROM attempt WHERE owner_id=:owner AND content_type IN ('DIAGNOSTIC','TRANSFER') ORDER BY started_at DESC,id LIMIT 50",
        Map.of("owner", jwt.getSubject()));
  }

  private Map<String, Object> owned(Jwt jwt, UUID id, boolean lock) {
    return one(
        "SELECT (to_jsonb(a)||jsonb_build_object('mode',s.mode,'policy_version',s.policy_version))::text FROM attempt a JOIN practice_session s ON s.id=a.session_id WHERE a.id=:id AND a.owner_id=:owner"
            + (lock ? " FOR UPDATE OF a" : ""),
        Map.of("id", id, "owner", jwt.getSubject()));
  }

  private Map<String, Object> read(Jwt jwt, UUID id) {
    // One consistent SELECT snapshot; no row lock or cross-service request for reads.
    return one(
        """
        SELECT jsonb_build_object('id',a.id,'sessionId',a.session_id,'state',a.state,'revision',a.revision,
        'contentId',a.content_id,'contentVersionId',a.content_version_id,'contentVersion',a.content_version,
        'skillId',a.skill_id,'track',a.track,'contentType',a.content_type,'content',a.content_snapshot,
        'mode',s.mode,'policyVersion',CASE WHEN a.content_type IN ('DIAGNOSTIC','TRANSFER','READING','LISTENING') THEN 'exact-choice-v1' ELSE s.policy_version END,'text',r.text,'startedAt',a.started_at,'submittedAt',a.submitted_at,'previousAttemptId',a.previous_attempt_id,
        'assessmentStatus',CASE WHEN a.state='SUBMITTED' THEN 'PENDING_ASSESSMENT' ELSE 'NOT_SUBMITTED' END,
        'publicationStatus',e.state,'eventId',e.id,'writingAttemptId',d.writing_attempt_id,'diagnosticStatus',CASE WHEN a.content_type IN ('DIAGNOSTIC','TRANSFER') THEN CASE WHEN a.state='DRAFT' THEN 'IN_PROGRESS' WHEN d.writing_attempt_id IS NULL THEN 'PENDING_ASSESSMENT' ELSE 'PENDING_ASSESSMENT' END ELSE NULL END)::text
        FROM attempt a JOIN practice_session s ON s.id=a.session_id JOIN response r ON r.attempt_id=a.id
        LEFT JOIN diagnostic_attempt d ON d.attempt_id=a.id
        LEFT JOIN outbox_event e ON e.aggregate_id=a.id AND e.event_type='attempt.submitted'
        WHERE a.id=:id AND a.owner_id=:owner
        """,
        Map.of("id", id, "owner", jwt.getSubject()));
  }

  private void draft(Map<String, Object> row) {
    if (!row.get("state").equals("DRAFT"))
      throw problem(
          409,
          "PRACTICE_ATTEMPT_SUBMITTED",
          "This attempt is submitted and read-only. Start a linked reattempt.");
  }

  private void revision(Map<String, Object> row, long expected) {
    if (((Number) row.get("revision")).longValue() != expected)
      throw problem(
          409,
          "PRACTICE_DRAFT_CONFLICT",
          "A newer draft exists. Keep your unsaved text and load the latest version before deciding which text to save.");
  }

  private Optional<Map<String, Object>> replay(Jwt jwt, UUID key, String operation, Object input) {
    var old =
        rows(
            "SELECT to_jsonb(i)::text FROM idempotency_record i WHERE owner_id=:owner AND command_key=:key",
            Map.of("owner", jwt.getSubject(), "key", key));
    if (!old.isEmpty()) {
      if (!hash(operation + ":" + json(input)).equals(old.getFirst().get("fingerprint")))
        throw problem(
            409,
            "PRACTICE_IDEMPOTENCY_CONFLICT",
            "The same command key was used for different data. Check the existing attempt before retrying.");
      return Optional.of(parse(json(old.getFirst().get("result"))));
    }
    return Optional.empty();
  }

  private Map<String, Object> command(
      Jwt jwt, UUID key, String operation, Object input, Supplier<Map<String, Object>> work) {

    db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
        .param("key", jwt.getSubject() + ":" + key)
        .query(Object.class)
        .single();
    var prior = replay(jwt, key, operation, input);
    if (prior.isPresent()) return prior.get();
    var result = work.get();
    db.sql(
            "INSERT INTO idempotency_record(owner_id,command_key,fingerprint,result,http_status) VALUES(:owner,:key,:hash,CAST(:result AS jsonb),:status)")
        .param("owner", jwt.getSubject())
        .param("key", key)
        .param("hash", hash(operation + ":" + json(input)))
        .param("result", json(result))
        .param("status", operation.startsWith("submit:") ? 202 : 200)
        .update();
    return result;
  }

  private List<Map<String, Object>> rows(String sql, Map<String, ?> parameters) {
    return db.sql(sql).params(parameters).query(String.class).list().stream()
        .map(this::parse)
        .toList();
  }

  private Map<String, Object> one(String sql, Map<String, ?> parameters) {
    var result = rows(sql, parameters);
    if (result.isEmpty())
      throw problem(404, "RESOURCE_NOT_FOUND", "Practice attempt or session unavailable.");
    return result.getFirst();
  }

  private Map<String, Object> parse(String value) {
    return mapper.readValue(
        value, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  private String json(Object value) {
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

  private static PracticeProblem problem(int status, String code, String detail) {
    return new PracticeProblem(HttpStatus.valueOf(status), code, detail, null);
  }
}
