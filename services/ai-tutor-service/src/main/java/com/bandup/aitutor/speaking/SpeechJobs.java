package com.bandup.aitutor.speaking;

import com.bandup.aitutor.client.ServiceHttp;
import com.bandup.aitutor.exception.DomainProblem;
import com.bandup.aitutor.persistence.AiStore;
import com.bandup.aitutor.usage.AudioLedger;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class SpeechJobs {
  private final AiStore s;
  private final ServiceHttp http;
  private final SpeechToText provider;
  private final AudioLedger ledger;
  private final String practice;
  private final boolean enabled;

  SpeechJobs(
      AiStore s,
      ServiceHttp http,
      SpeechToText provider,
      AudioLedger ledger,
      @Value("${PRACTICE_URL:http://practice-service:8083}") String practice,
      @Value("${bandup.speech.worker.enabled:true}") boolean enabled) {
    this.s = s;
    this.http = http;
    this.provider = provider;
    this.ledger = ledger;
    this.practice = practice;
    this.enabled = enabled;
  }

  Map<String, Object> capabilities() {
    return Map.of(
        "configured",
        provider.configured(),
        "model",
        provider.model(),
        "transport",
        "RECORDED_FILE",
        "pronunciationSupported",
        false,
        "calibratedBandSupported",
        false);
  }

  private Map<String, Object> metadata(String owner, UUID id) {
    var m =
        http.get(
            practice + "/internal/practice/media/" + id + "?ownerId=" + ServiceHttp.encode(owner));
    if (!id.toString().equals(m.get("id").toString()) || !owner.equals(m.get("ownerId")))
      throw AiStore.error(403, "ACCESS_DENIED", "The recording binding is invalid.");
    return m;
  }

  Map<String, Object> create(String owner, UUID id) {
    metadata(owner, id);
    s.db
        .sql("INSERT INTO speech_job(id,owner_id) VALUES(:id,:owner) ON CONFLICT DO NOTHING")
        .param("id", id)
        .param("owner", owner)
        .update();
    return get(owner, id);
  }

  Map<String, Object> get(String owner, UUID id) {
    var job =
        s.one(
            "SELECT jsonb_build_object('id',id,'state',state,'result',result,'errorCode',error_code,'version',revision,'attempts',attempts)::text FROM speech_job WHERE id=:id AND owner_id=:owner AND state<>'DELETED'",
            Map.of("id", id, "owner", owner));
    metadata(owner, id);
    return job;
  }

  Map<String, Object> retry(String owner, UUID id, UUID key, long version) {
    return s.command(
        owner,
        key,
        "speech-retry:" + id,
        Map.of("version", version),
        () -> {
          var job =
              s.one(
                  "SELECT to_jsonb(j)::text FROM speech_job j WHERE id=:id AND owner_id=:owner FOR UPDATE",
                  Map.of("id", id, "owner", owner));
          long pending =
              s.db
                  .sql(
                      "SELECT count(*) FROM ai_quota_reservation WHERE logical_job_id=:id AND state IN ('RESERVED','UNKNOWN')")
                  .param("id", id)
                  .query(Long.class)
                  .single();
          if (pending != 0
              || !job.get("state").equals("FAILED")
              || ((Number) job.get("attempts")).intValue() >= 2
              || ((Number) job.get("revision")).longValue() != version)
            throw AiStore.error(
                409,
                "SPEECH_RETRY_UNAVAILABLE",
                "Only a known failed transcription can be retried with a fresh budget. Unknown outcomes require reconciliation.");
          s.db
              .sql(
                  "UPDATE speech_job SET state='QUEUED',revision=revision+1,error_code=NULL,call_id=NULL WHERE id=:id")
              .param("id", id)
              .update();
          return Map.of("id", id, "state", "QUEUED", "version", version + 1);
        });
  }

  void delete(String owner, UUID id) {
    var relation =
        http.get(
            practice
                + "/internal/practice/media/"
                + id
                + "/relations?ownerId="
                + ServiceHttp.encode(owner));
    if (!owner.equals(relation.get("ownerId")))
      throw AiStore.error(403, "ACCESS_DENIED", "The recording binding is invalid.");
    var ids = s.json.valueToTree(relation.get("snapshotIds"));
    if (ids.size() > 100)
      throw AiStore.error(422, "VALIDATION_FAILED", "Too many derived snapshots for one deletion.");
    s.tx.executeWithoutResult(status -> {
      s.db
          .sql(
              "UPDATE speech_job SET state='DELETED',result=NULL,lease_id=NULL,error_code='MEDIA_DELETED',revision=revision+1 WHERE id=:id AND owner_id=:owner")
          .param("id", id)
          .param("owner", owner)
          .update();
      for (var snapshot : ids) {
        String sid = UUID.fromString(snapshot.asString()).toString();
        s.db
            .sql(
                "UPDATE ai_job SET state='CANCELLED',result=NULL,payload='{}'::jsonb,lease_id=NULL,error_code='MEDIA_DELETED',revision=revision+1 WHERE owner_id=:owner AND feature='SPEAKING_AUDIO' AND payload->>'voiceSnapshotId'=:snapshot")
            .param("owner", owner)
            .param("snapshot", sid)
            .update();
      }
    });
  }

  @Scheduled(fixedDelay = 2000)
  void poll() {
    if (!enabled) return;
    try {
      runOne();
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(SpeechJobs.class)
          .warn("Speech storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  boolean runOne() {
    UUID lease = UUID.randomUUID();
    var selected =
        s.tx.execute(status -> {
          s.db
              .sql(
                  "UPDATE speech_job SET state=CASE WHEN call_id IS NULL THEN 'FAILED' ELSE 'UNKNOWN' END,error_code='AI_CALL_OUTCOME_UNKNOWN',lease_id=NULL,revision=revision+1 WHERE state='RUNNING' AND lease_until<now()")
              .update();
          var queued =
              s.rows(
                  "SELECT to_jsonb(j)::text FROM speech_job j WHERE state='QUEUED' ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED",
                  Map.of());
          if (queued.isEmpty()) return null;
          var job = queued.getFirst();
          s.db
              .sql(
                  "UPDATE speech_job SET state='RUNNING',lease_id=:lease,lease_until=now()+interval '2 minutes',revision=revision+1 WHERE id=:id")
              .param("lease", lease)
              .param("id", UUID.fromString(job.get("id").toString()))
              .update();
          return job;
        });
    if (selected == null) return false;
    UUID id = UUID.fromString(selected.get("id").toString());
    String owner = selected.get("owner_id").toString();
    UUID call = null;
    boolean invoked = false, settled = false;
    long start = System.nanoTime();
    String state = "COMPLETED", code = null;
    Map<String, Object> result = null;
    try {
      if (!provider.configured())
        throw new SpeechToText.Failure("SPEECH_NOT_CONFIGURED", false, true);
      var m = metadata(owner, id);
      byte[] audio =
          http.audio(
              practice
                  + "/internal/practice/media/"
                  + id
                  + "/content?ownerId="
                  + ServiceHttp.encode(owner));
      if (audio.length != ((Number) m.get("bytes")).intValue())
        throw AiStore.error(422, "MEDIA_HASH_MISMATCH", "The recording size is inconsistent.");
      String sha =
          HexFormat.of()
              .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(audio));
      if (!sha.equals(m.get("sha256")))
        throw AiStore.error(422, "MEDIA_HASH_MISMATCH", "The recording integrity check failed.");
      double seconds = ((Number) m.get("durationSeconds")).doubleValue();
      call = ledger.reserve(id, owner, provider.model(), seconds);
      int admitted =
          s.db
              .sql(
                  "UPDATE speech_job SET call_id=:call,attempts=attempts+1 WHERE id=:id AND state='RUNNING' AND lease_id=:lease")
              .param("call", call)
              .param("id", id)
              .param("lease", lease)
              .update();
      if (admitted != 1) {
        ledger.settle(call, null, null, null, false, "CANCELLED_BEFORE_CALL", elapsed(start), true);
        return true;
      }
      invoked = true;
      var transcript = provider.transcribe(audio, seconds);
      ledger.settle(
          call,
          transcript.durationSeconds(),
          transcript.requestId(),
          transcript.resolvedModel(),
          transcript.simulated(),
          "COMPLETED",
          elapsed(start),
          false);
      settled = true;
      if (transcript.transcript().isBlank())
        throw AiStore.error(
            422, "SPEECH_NO_SPEECH", "No usable speech was detected. Record a new turn.");
      result = new LinkedHashMap<>();
      result.put("transcript", transcript.transcript());
      result.put("words", transcript.words());
      result.put("confidence", transcript.confidence());
      result.put("durationSeconds", transcript.durationSeconds());
      result.put("model", provider.model());
      result.put("resolvedModel", transcript.resolvedModel());
      result.put("providerMode", transcript.simulated() ? "SIMULATED" : "DEEPGRAM");
      result.put(
          "uncertain",
          transcript.confidence() < 0.8
              || transcript.words().stream().anyMatch(w -> w.confidence() < 0.8));
      result.put("reviewRequired", true);
      result.put(
          "notice",
          "Speech-recognition confidence is not pronunciation accuracy. Review the transcript before confirming it.");
      result.put("wordsPerMinute", 60.0 * transcript.words().size() / transcript.durationSeconds());
      result.put(
          "timingNotice",
          "Descriptive raw-transcript word rate only; not a calibrated fluency grade. Silence, recognition errors and corrections affect interpretation.");
    } catch (Exception ex) {
      boolean unknown =
          ex instanceof SpeechToText.Failure failure ? failure.unknownOutcome : invoked && !settled;
      code =
          ex instanceof SpeechToText.Failure failure
              ? failure.code
              : ex instanceof DomainProblem problem ? problem.code : "SPEECH_PROCESSING_FAILED";
      state = unknown ? "UNKNOWN" : "FAILED";
      if (call != null)
        ledger.settle(
            call,
            null,
            null,
            null,
            false,
            code,
            elapsed(start),
            ex instanceof SpeechToText.Failure failure && failure.rejected);
      org.slf4j.LoggerFactory.getLogger(SpeechJobs.class)
          .warn("Speech job retained: code={}, type={}", code, ex.getClass().getSimpleName());
    }
    s.db
        .sql(
            "UPDATE speech_job SET state=:state,result=CAST(:result AS jsonb),error_code=:code,lease_id=NULL,finished_at=now(),revision=revision+1 WHERE id=:id AND state='RUNNING' AND lease_id=:lease")
        .param("state", state)
        .param("result", result == null ? null : s.json(result))
        .param("code", code)
        .param("id", id)
        .param("lease", lease)
        .update();
    return true;
  }

  private long elapsed(long start) {
    return (System.nanoTime() - start) / 1000000;
  }
}
