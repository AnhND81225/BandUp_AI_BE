package com.bandup.practice.speaking;

import static com.bandup.practice.media.MediaService.problem;

import com.bandup.practice.client.AiClient;
import com.bandup.practice.media.MediaService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
class VoiceService {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final AiClient ai;
  private final MediaService media;
  private final com.bandup.practice.client.ContentClient content;

  VoiceService(
      JdbcClient db,
      ObjectMapper json,
      org.springframework.transaction.PlatformTransactionManager manager,
      AiClient ai,
      MediaService media,
      com.bandup.practice.client.ContentClient content) {
    this.db = db;
    this.json = json;
    this.ai = ai;
    this.media = media;
    this.content = content;
    tx = new TransactionTemplate(manager);
  }

  Map<String, Object> start(Jwt jwt, UUID key, UUID context, String topic, String skillId) {
    var input = new LinkedHashMap<String, Object>();
    input.put("context", context);
    input.put("topic", topic);
    input.put("skillId", skillId);
    return command(
        jwt.getSubject(),
        key,
        "voice-start",
        input,
        () -> {
          if (context == null) {
            if (topic == null || topic.isBlank() || topic.length() > 500 || skillId == null)
              throw problem(
                  422,
                  "VALIDATION_FAILED",
                  "Choose a language skill and enter your personal discussion topic.");
            var skill =
                this.content.skills(jwt).stream()
                    .filter(v -> skillId.equals(v.get("id")))
                    .findFirst()
                    .orElseThrow(() ->
                        problem(422, "VALIDATION_FAILED", "Choose a registered language skill."));
            var cue =
                Map.of(
                    "version",
                    "personal-topic-v1",
                    "part",
                    "GUIDED_TOPIC",
                    "mode",
                    "GUIDED",
                    "title",
                    topic,
                    "prompt",
                    topic,
                    "skillId",
                    skillId,
                    "objective",
                    skill.get("objective"),
                    "track",
                    "Academic",
                    "notice",
                    "Personal topic practice; no published-exam cue, calibrated band or pronunciation score. AI feedback still requires reviewed knowledge.");
            UUID id = UUID.randomUUID();
            db.sql(
                    "INSERT INTO voice_session(id,owner_id,cue) VALUES(:id,:owner,CAST(:cue AS jsonb))")
                .param("id", id)
                .param("owner", jwt.getSubject())
                .param("cue", json.writeValueAsString(cue))
                .update();
            return Map.of("id", id, "state", "OPEN", "version", 0, "cue", cue);
          }
          var attempt =
              one(
                  "SELECT jsonb_build_object('id',a.id,'content',a.content_snapshot,'contentVersionId',a.content_version_id)::text FROM attempt a JOIN practice_session s ON s.id=a.session_id WHERE a.id=:id AND a.owner_id=:owner AND s.mode='GUIDED' AND a.content_type IN ('WRITING_TASK_1','WRITING_TASK_2')",
                  Map.of("id", context, "owner", jwt.getSubject()));
          var content = json.valueToTree(attempt.get("content"));
          var cue =
              Map.of(
                  "version",
                  "context-discussion-v1",
                  "part",
                  "GUIDED_TOPIC",
                  "mode",
                  "GUIDED",
                  "title",
                  content.path("title").asString("Your selected task"),
                  "prompt",
                  "Discuss the topic of your selected task in your own words. Explain your opinion and give one concrete example.",
                  "contextVersionId",
                  attempt.get("contentVersionId"),
                  "notice",
                  "Guided topic discussion, not a full IELTS Speaking exam. No calibrated band or pronunciation score.");
          UUID id = UUID.randomUUID();
          db.sql(
                  "INSERT INTO voice_session(id,owner_id,context_attempt_id,cue) VALUES(:id,:owner,:context,CAST(:cue AS jsonb))")
              .param("id", id)
              .param("owner", jwt.getSubject())
              .param("context", context)
              .param("cue", json.writeValueAsString(cue))
              .update();
          return Map.of("id", id, "state", "OPEN", "version", 0, "cue", cue);
        });
  }

  List<Map<String, Object>> list(String owner) {
    return rows(
        "SELECT jsonb_build_object('id',id,'state',state,'contextAttemptId',context_attempt_id,'version',version,'cue',cue)::text FROM voice_session WHERE owner_id=:owner AND cue->>'exam' IS NULL AND state<>'DELETED' ORDER BY created_at DESC LIMIT 20",
        Map.of("owner", owner));
  }

  Map<String, Object> get(String owner, UUID id) {
    var session = owned(owner, id);
    session.remove("owner_id");
    session.put(
        "turns",
        rows(
            "SELECT jsonb_build_object('mediaId',id,'rawTranscript',raw_transcript,'transcript',transcript,'words',words,'confidence',confidence,'durationSeconds',duration_seconds,'edited',edited)::text FROM voice_turn WHERE session_id=:id AND owner_id=:owner ORDER BY created_at,id",
            Map.of("id", id, "owner", owner)));
    session.put(
        "snapshots",
        rows(
            "SELECT jsonb_build_object('id',id,'phase',phase,'version',version)::text FROM voice_snapshot WHERE session_id=:id AND owner_id=:owner ORDER BY created_at DESC",
            Map.of("id", id, "owner", owner)));
    session.put(
        "recordings",
        rows(
            "SELECT jsonb_build_object('id',id,'state',state)::text FROM media_upload WHERE session_id=:id AND owner_id=:owner AND state<>'DELETED' ORDER BY created_at,id",
            Map.of("id", id, "owner", owner)));
    return session;
  }

  Map<String, Object> confirm(
      Jwt jwt, UUID sessionId, UUID key, UUID mediaId, long version, String transcript) {
    var source = ai.call(jwt, "GET", "/api/v1/ai/speech/jobs/" + mediaId, null, null);
    if (!"COMPLETED".equals(source.get("state")))
      throw problem(
          409,
          "SPEECH_NOT_READY",
          "Wait for a completed transcription before confirming its text.");
    var result = json.valueToTree(source.get("result"));
    return command(
        jwt.getSubject(),
        key,
        "voice-confirm:" + sessionId,
        Map.of("media", mediaId, "version", version, "transcript", transcript),
        () -> {
          lock(jwt.getSubject(), sessionId);
          var session = owned(jwt.getSubject(), sessionId);
          checkOpen(session, version);
          var m = media.readyForTurn(jwt.getSubject(), mediaId);
          if (!sessionId.toString().equals(m.get("session_id")) || !"READY".equals(m.get("state")))
            throw problem(
                404, "RESOURCE_NOT_FOUND", "This recording does not belong to the open session.");
          var previous =
              db.sql("SELECT transcript FROM voice_turn WHERE session_id=:id AND owner_id=:owner")
                  .param("id", sessionId)
                  .param("owner", jwt.getSubject())
                  .query(String.class)
                  .list();
          long chars = previous.stream().mapToLong(String::length).sum();
          long turns = previous.size();
          if (chars + turns + transcript.length() > 5000 || turns >= 5)
            throw problem(
                422,
                "SPEAKING_CONTEXT_LIMIT",
                "Complete this session before adding more text; up to5 turns and5000 characters are supported.");
          String raw = result.path("transcript").asString();
          if (raw.isBlank())
            throw problem(
                422, "SPEECH_NO_SPEECH", "No usable speech was transcribed. Record a new turn.");
          db.sql(
                  "INSERT INTO voice_turn(id,session_id,owner_id,raw_transcript,transcript,words,confidence,duration_seconds,edited) VALUES(:id,:session,:owner,:raw,:text,CAST(:words AS jsonb),:confidence,:duration,:edited)")
              .param("id", mediaId)
              .param("session", sessionId)
              .param("owner", jwt.getSubject())
              .param("raw", raw)
              .param("text", transcript)
              .param("words", result.path("words").toString())
              .param("confidence", result.path("confidence").asDouble())
              .param("duration", m.get("duration_seconds"))
              .param("edited", !raw.equals(transcript))
              .update();
          db.sql("UPDATE voice_session SET version=version+1 WHERE id=:id")
              .param("id", sessionId)
              .update();
          return Map.of("id", mediaId, "version", version + 1, "edited", !raw.equals(transcript));
        });
  }

  Map<String, Object> snapshot(String owner, UUID id) {
    return one(
        "SELECT body::text FROM voice_snapshot WHERE id=:id AND owner_id=:owner",
        Map.of("id", id, "owner", owner));
  }

  Map<String, Object> freeze(String owner, UUID id, UUID key, long version, String phase) {
    return command(
        owner,
        key,
        "voice-freeze:" + id,
        Map.of("phase", phase, "version", version),
        () -> {
          lock(owner, id);
          var session = owned(owner, id);
          checkOpen(session, version);
          var states =
              db.sql(
                      "SELECT state FROM media_upload WHERE id IN (SELECT id FROM voice_turn WHERE session_id=:id AND owner_id=:owner) ORDER BY id FOR UPDATE")
                  .param("id", id)
                  .param("owner", owner)
                  .query(String.class)
                  .list();
          if (states.stream().anyMatch(state -> !state.equals("READY")))
            throw problem(
                409,
                "MEDIA_STATE_CONFLICT",
                "A referenced recording is being deleted. Refresh the voice session.");
          var turns =
              rows(
                  "SELECT jsonb_build_object('mediaId',id,'transcript',transcript,'edited',edited,'durationSeconds',duration_seconds,'confidence',confidence,'words',words)::text FROM voice_turn WHERE session_id=:id AND owner_id=:owner ORDER BY created_at,id",
                  Map.of("id", id, "owner", owner));
          if (turns.isEmpty())
            throw problem(
                409,
                "SPEAKING_EMPTY",
                "Confirm at least one recorded turn before requesting feedback.");
          var old =
              rows(
                  "SELECT jsonb_build_object('id',id,'phase',phase,'version',version)::text FROM voice_snapshot WHERE session_id=:id AND phase=:phase AND version=:version",
                  Map.of("id", id, "phase", phase, "version", version));
          if (!old.isEmpty()) return old.getFirst();
          UUID snapshot = UUID.randomUUID();
          String transcript =
              turns.stream()
                  .map(t -> t.get("transcript").toString())
                  .collect(java.util.stream.Collectors.joining("\n"));
          var body = new LinkedHashMap<String, Object>();
          body.put("id", snapshot);
          body.put("sessionId", id);
          body.put("ownerId", owner);
          body.put("contextAttemptId", session.get("context_attempt_id"));
          body.put("phase", phase);
          body.put("version", version);
          body.put("cue", session.get("cue"));
          body.put("transcript", transcript);
          body.put("turns", turns);
          body.put("mediaIds", turns.stream().map(t -> t.get("mediaId")).toList());
          body.put(
              "evidenceNotice",
              "Transcript-derived language feedback only; edited text is not raw acoustic evidence. No pronunciation score or calibrated IELTS band.");
          db.sql(
                  "INSERT INTO voice_snapshot(id,session_id,owner_id,phase,version,body) VALUES(:snapshot,:id,:owner,:phase,:version,CAST(:body AS jsonb))")
              .param("snapshot", snapshot)
              .param("id", id)
              .param("owner", owner)
              .param("phase", phase)
              .param("version", version)
              .param("body", json.writeValueAsString(body))
              .update();
          if (phase.equals("FINAL"))
            db.sql("UPDATE voice_session SET state='COMPLETED',completed_at=now() WHERE id=:id")
                .param("id", id)
                .update();
          return Map.of("id", snapshot, "phase", phase, "version", version);
        });
  }

  private Map<String, Object> command(
      String owner,
      UUID key,
      String operation,
      Map<String, ?> input,
      Supplier<Map<String, Object>> work) {
    return tx.execute(status -> {
      db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,42))")
          .param("key", owner + ":" + key)
          .query(Object.class)
          .single();
      String hash = fingerprint(json, operation, input);
      var old =
          rows(
              "SELECT to_jsonb(c)::text FROM voice_command c WHERE owner_id=:owner AND key=:key",
              Map.of("owner", owner, "key", key));
      if (!old.isEmpty()) {
        if (!hash.equals(old.getFirst().get("fingerprint")))
          throw problem(
              409, "IDEMPOTENCY_CONFLICT", "This command key identifies a different voice action.");
        return parse(json.writeValueAsString(old.getFirst().get("result")));
      }
      var result = work.get();
      db.sql(
              "INSERT INTO voice_command(owner_id,key,fingerprint,result) VALUES(:owner,:key,:hash,CAST(:result AS jsonb))")
          .param("owner", owner)
          .param("key", key)
          .param("hash", hash)
          .param("result", json.writeValueAsString(result))
          .update();
      return result;
    });
  }

  static String fingerprint(ObjectMapper json, String operation, Map<String, ?> input) {
    try {
      // Flat command fields have a stable order across JVM restarts and client key ordering.
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(
                      (operation + ":" + json.writeValueAsString(new TreeMap<>(input)))
                          .getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  private void checkOpen(Map<String, Object> session, long version) {
    if (!session.get("state").equals("OPEN")
        || ((Number) session.get("version")).longValue() != version)
      throw problem(
          409,
          "SPEAKING_STATE_CONFLICT",
          "The session changed or was completed. Refresh its saved state.");
  }

  private void lock(String owner, UUID id) {
    db.sql(
            "SELECT id FROM voice_session WHERE id=:id AND owner_id=:owner AND cue->>'exam' IS NULL FOR UPDATE")
        .param("id", id)
        .param("owner", owner)
        .query(UUID.class)
        .optional()
        .orElseThrow(() -> problem(404, "RESOURCE_NOT_FOUND", "Voice session unavailable."));
  }

  private Map<String, Object> owned(String owner, UUID id) {
    return one(
        "SELECT to_jsonb(s)::text FROM voice_session s WHERE id=:id AND owner_id=:owner AND cue->>'exam' IS NULL AND state<>'DELETED'",
        Map.of("id", id, "owner", owner));
  }

  private Map<String, Object> one(String sql, Map<String, ?> args) {
    var values = rows(sql, args);
    if (values.isEmpty())
      throw problem(404, "RESOURCE_NOT_FOUND", "Owned voice context unavailable.");
    return values.getFirst();
  }

  private List<Map<String, Object>> rows(String sql, Map<String, ?> args) {
    return db.sql(sql).params(args).query(String.class).list().stream().map(this::parse).toList();
  }

  private Map<String, Object> parse(String data) {
    return json.readValue(
        data, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }
}
