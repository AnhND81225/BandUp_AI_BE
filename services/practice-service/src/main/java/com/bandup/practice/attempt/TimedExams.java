package com.bandup.practice.attempt;

import com.bandup.practice.client.ContentClient;
import com.bandup.practice.exception.PracticeProblem;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.*;

@Service
@Transactional
class TimedExams {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ContentClient content;
  private final ExamFinalizer finalizer;

  TimedExams(JdbcClient db, ObjectMapper json, ContentClient content, ExamFinalizer finalizer) {
    this.db = db;
    this.json = json;
    this.content = content;
    this.finalizer = finalizer;
  }

  private static PracticeProblem conflict(String code, String detail) {
    return new PracticeProblem(HttpStatus.CONFLICT, code, detail, null);
  }

  private static final String SUMMARY =
      "jsonb_build_object('id',id,'mode','EXAM','sectionCount',section_count,'policyVersion',CASE WHEN section_count=4 THEN 'timed-four-v1' ELSE 'timed-choice-v1' END,'blueprintId',blueprint_id,'title',title,'state',state,'track',track,'startedAt',started_at,'expiresAt',expires_at,'finishedAt',finished_at,'serverNow',clock_timestamp())";

  public List<JsonNode> history(String owner) {
    return db
        .sql(
            "SELECT "
                + SUMMARY
                + "::text FROM exam_simulation WHERE owner_id=:owner ORDER BY started_at DESC LIMIT 50")
        .param("owner", owner)
        .query(String.class)
        .list()
        .stream()
        .map(json::readTree)
        .toList();
  }

  public JsonNode start(Jwt jwt, UUID key, ExamController.Start input) {
    String owner = jwt.getSubject();
    db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:owner,74))")
        .param("owner", owner)
        .query(Object.class)
        .single();
    var prior =
        db.sql(
                "SELECT "
                    + SUMMARY
                    + "::text FROM exam_simulation WHERE owner_id=:owner AND start_key=:key")
            .param("owner", owner)
            .param("key", key)
            .query(String.class)
            .optional();
    if (prior.isPresent()) {
      var old = json.readTree(prior.get());
      if (!old.path("blueprintId").asString().equals(input.blueprintId().toString())
          || !old.path("track").asString().equals(input.track()))
        throw conflict(
            "PRACTICE_IDEMPOTENCY_CONFLICT", "This start key belongs to a different exam.");
      return resume(jwt, UUID.fromString(old.path("id").asString()));
    }
    if (db.sql(
            "SELECT EXISTS(SELECT FROM exam_simulation WHERE owner_id=:owner AND state='ACTIVE')")
        .param("owner", owner)
        .query(Boolean.class)
        .single()) throw conflict("EXAM_SECTION_OUT_OF_ORDER", "Resume your current exam first.");
    var blueprint = content.exam(jwt, input.track(), input.blueprintId());
    var sections = new ArrayList<Map<String, Object>>();
    int minutes = 0;
    int size = blueprint.path("sections").size();
    if (size != 2 && size != 4) throw unavailable();
    for (String type : List.of("LISTENING", "READING", "WRITING", "SPEAKING").subList(0, size)) {
      var ref = blueprint.path("sections").path(sections.size());
      var item =
          content.current(
              jwt,
              UUID.fromString(ref.path("id").asString()),
              UUID.fromString(ref.path("versionId").asString()));
      boolean production = sections.size() >= 2;
      if (production && !type.equals(ref.path("type").asString())) throw unavailable();
      if (!(production ? "WRITING_TASK_2" : type).equals(item.get("type"))
          || !input.track().equals(item.get("track"))
          || !(item.get("minutes") instanceof Number time)
          || time.intValue() < 1
          || time.intValue() > 60
          || !production
              && (!(item.get("questions") instanceof List<?> questions) || questions.isEmpty()))
        throw unavailable();
      content.readiness(jwt, item);
      if (production) {
        item = new LinkedHashMap<>(item);
        item.put("type", type);
        item.put("questions", List.of());
        if (type.equals("SPEAKING")) item.put("minutes", 4);
      }
      minutes += ((Number) item.get("minutes")).intValue();
      sections.add(item);
    }
    if (minutes != blueprint.path("minutes").asInt()) throw unavailable();
    UUID id = UUID.randomUUID();
    var params =
        Map.of(
            "id",
            id,
            "owner",
            owner,
            "track",
            input.track(),
            "policy",
            size == 4 ? "timed-four-v1" : "timed-choice-v1");
    db.sql(
            "INSERT INTO practice_session(id,owner_id,track,mode,policy_version,started_at) VALUES(:id,:owner,:track,'INDEPENDENT',:policy,clock_timestamp())")
        .params(params)
        .update();
    db.sql(
            "INSERT INTO exam_simulation(id,owner_id,track,blueprint_id,title,started_at,expires_at,state,start_key,section_count) SELECT id,owner_id,track,:blueprint,:title,started_at,started_at+make_interval(mins=>:minutes),'ACTIVE',:key,:size FROM practice_session WHERE id=:id")
        .param("id", id)
        .param("blueprint", input.blueprintId())
        .param("title", blueprint.path("title").asString())
        .param("size", size)
        .param("minutes", minutes)
        .param("key", key)
        .update();
    for (int i = 0; i < sections.size(); i++)
      db.sql(
              "INSERT INTO exam_section_attempt(exam_id,position,snapshot,attempt_id) VALUES(:id,:pos,CAST(:snapshot AS jsonb),:attempt)")
          .param("id", id)
          .param("pos", i + 1)
          .param("snapshot", json.writeValueAsString(sections.get(i)))
          .param("attempt", UUID.randomUUID())
          .update();
    return view(owner, id);
  }

  private static PracticeProblem unavailable() {
    return conflict("CONTENT_NOT_AVAILABLE", "This exam is no longer available.");
  }

  private String lock(String owner, UUID id) {
    return db.sql("SELECT state FROM exam_simulation WHERE id=:id AND owner_id=:owner FOR UPDATE")
        .param("id", id)
        .param("owner", owner)
        .query(String.class)
        .optional()
        .orElseThrow(() ->
            new PracticeProblem(
                HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Exam unavailable.", null));
  }

  private boolean expired(UUID id) {
    return db.sql("SELECT clock_timestamp()>=expires_at FROM exam_simulation WHERE id=:id")
        .param("id", id)
        .query(Boolean.class)
        .single();
  }

  public JsonNode resume(Jwt jwt, UUID id) {
    String owner = jwt.getSubject();
    if (lock(owner, id).equals("ACTIVE")) {
      if (expired(id)) finalizer.finish(id, true);
      else {
        verifyAccess(jwt, current(id));
        if (expired(id)) finalizer.finish(id, true);
      }
    }
    return view(owner, id);
  }

  private void verifyAccess(Jwt jwt, JsonNode section) {
    var snapshot = section.path("content");
    content.current(
        jwt,
        UUID.fromString(snapshot.path("id").asString()),
        UUID.fromString(snapshot.path("versionId").asString()));
  }

  private JsonNode current(UUID id) {
    return json.readTree(
        db.sql(
                "SELECT jsonb_build_object('position',position,'content',snapshot,'answers',answers,'revision',revision)::text FROM exam_section_attempt WHERE exam_id=:id AND locked_at IS NULL ORDER BY position LIMIT 1")
            .param("id", id)
            .query(String.class)
            .single());
  }

  private JsonNode view(String owner, UUID id) {
    var result =
        (tools.jackson.databind.node.ObjectNode)
            json.readTree(
                db.sql(
                        "SELECT "
                            + SUMMARY
                            + "::text FROM exam_simulation WHERE id=:id AND owner_id=:owner")
                    .param("id", id)
                    .param("owner", owner)
                    .query(String.class)
                    .single());
    if (result.path("state").asString().equals("ACTIVE")) result.set("section", current(id));
    else
      result.set(
          "results",
          json.readTree(
              db.sql(
                      "SELECT jsonb_agg(jsonb_build_object('attemptId',attempt_id,'type',snapshot->>'type','total',CASE WHEN position>2 THEN 1 ELSE jsonb_array_length(snapshot->'questions') END,'answered',(SELECT count(*) FROM jsonb_object_keys(answers))) ORDER BY position)::text FROM exam_section_attempt WHERE exam_id=:id")
                  .param("id", id)
                  .query(String.class)
                  .single()));
    return result;
  }

  private String encode(int position, ExamController.Answers input) {
    if ((position > 2 && !input.answers().isEmpty())
        || (position != 3 && input.writing() != null)
        || (position != 4 && input.mediaId() != null))
      throw conflict(
          "EXAM_SECTION_OUT_OF_ORDER", "Use the response format for the current section.");
    if (input.writing() != null && !input.writing().isBlank())
      return json.writeValueAsString(Map.of("writing", input.writing()));
    if (input.mediaId() != null) return json.writeValueAsString(Map.of("mediaId", input.mediaId()));
    return json.writeValueAsString(input.answers());
  }

  public JsonNode answer(Jwt jwt, UUID id, int position, ExamController.Answers input, UUID key) {
    String owner = jwt.getSubject(), state = lock(owner, id);
    String answers = encode(position, input);
    if (key != null) {
      var prior =
          db.sql(
                  "SELECT position=:pos AND revision=:revision+1 AND answers=CAST(:answers AS jsonb) FROM exam_section_attempt WHERE exam_id=:id AND submit_key=:key")
              .param("id", id)
              .param("key", key)
              .param("pos", position)
              .param("revision", input.expectedRevision())
              .param("answers", answers)
              .query(Boolean.class)
              .optional();
      if (prior.isPresent()) {
        if (!prior.get())
          throw conflict(
              "PRACTICE_IDEMPOTENCY_CONFLICT", "This key belongs to another submission.");
        return resume(jwt, id);
      }
    }
    if (state.equals("EXPIRED") || state.equals("ACTIVE") && expired(id))
      throw conflict("EXAM_DEADLINE_EXPIRED", "Time is up. Reload your saved results.");
    if (!state.equals("ACTIVE"))
      throw conflict("EXAM_SECTION_OUT_OF_ORDER", "This section is locked.");
    var section = current(id);
    if (section.path("position").asInt() != position)
      throw conflict("EXAM_SECTION_OUT_OF_ORDER", "This section is locked.");
    if (section.path("revision").asLong() != input.expectedRevision())
      throw conflict(
          "PRACTICE_DRAFT_CONFLICT", "Another tab changed your answers. Resume the saved exam.");
    if (position <= 2) ExamChoices.validateAnswers(section.path("content"), input.answers());
    if (position == 4
        && input.mediaId() != null
        && db.sql(
                "SELECT id FROM media_upload WHERE id=:media AND session_id=:id AND owner_id=:owner AND state='READY' FOR UPDATE")
            .param("media", input.mediaId())
            .param("id", id)
            .param("owner", owner)
            .query(UUID.class)
            .optional()
            .isEmpty())
      throw conflict("MEDIA_UNAVAILABLE", "Save a recording for this exam first.");
    verifyAccess(jwt, section);
    int count =
        db.sql(
                "UPDATE exam_section_attempt SET answers=CAST(:answers AS jsonb),revision=revision+1,locked_at=CASE WHEN :submit THEN clock_timestamp() END,submit_key=:key WHERE exam_id=:id AND position=:pos AND locked_at IS NULL AND clock_timestamp()<(SELECT expires_at FROM exam_simulation WHERE id=:id)")
            .param("answers", answers)
            .param("submit", key != null)
            .param("key", key, java.sql.Types.OTHER)
            .param("id", id)
            .param("pos", position)
            .update();
    if (count != 1)
      throw conflict("EXAM_DEADLINE_EXPIRED", "Time is up. Reload your saved results.");
    if (key != null) {
      if (position == 3)
        db.sql(
                "INSERT INTO voice_session(id,owner_id,cue) VALUES(:id,:owner,jsonb_build_object('exam',true))")
            .param("id", id)
            .param("owner", owner)
            .update();
      if (db.sql("SELECT section_count=:pos FROM exam_simulation WHERE id=:id")
          .param("pos", position)
          .param("id", id)
          .query(Boolean.class)
          .single()) finalizer.finish(id, false);
      else return resume(jwt, id);
    }
    return view(owner, id);
  }

  @Scheduled(fixedDelay = 10000)
  public void expire() {
    for (UUID id :
        db.sql(
                "SELECT id FROM exam_simulation WHERE state='ACTIVE' AND expires_at<=clock_timestamp() ORDER BY expires_at LIMIT 20 FOR UPDATE SKIP LOCKED")
            .query(UUID.class)
            .list()) finalizer.finish(id, true);
  }
}
