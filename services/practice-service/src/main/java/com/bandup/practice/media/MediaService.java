package com.bandup.practice.media;

import com.bandup.practice.client.AiClient;
import com.bandup.practice.exception.PracticeProblem;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class MediaService {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final MediaStorage storage;
  private final MediaLinks links;
  private final TransactionTemplate tx;
  private final AiClient ai;

  MediaService(
      JdbcClient db,
      ObjectMapper json,
      MediaStorage storage,
      MediaLinks links,
      AiClient ai,
      org.springframework.transaction.PlatformTransactionManager manager) {
    this.db = db;
    this.json = json;
    this.storage = storage;
    this.links = links;
    this.ai = ai;
    tx = new TransactionTemplate(manager);
  }

  public Map<String, Object> owned(String owner, UUID id) {
    String value =
        db.sql(
                "SELECT (to_jsonb(m)||jsonb_build_object('expired',expires_at<=now()))::text FROM media_upload m WHERE id=:id AND owner_id=:owner")
            .param("id", id)
            .param("owner", owner)
            .query(String.class)
            .optional()
            .orElseThrow(() -> problem(404, "RESOURCE_NOT_FOUND", "Recording unavailable."));
    return json.readValue(
        value, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  Map<String, Object> processable(String owner, UUID id) {
    var media = owned(owner, id);
    if (db.sql("SELECT EXISTS(SELECT FROM exam_simulation WHERE id=:id)")
        .param("id", UUID.fromString(media.get("session_id").toString()))
        .query(Boolean.class)
        .single())
      throw problem(404, "RESOURCE_NOT_FOUND", "Exam recordings cannot be used for coaching.");
    return media;
  }

  public Map<String, Object> view(String owner, UUID id) {
    var m = owned(owner, id);
    var out = new LinkedHashMap<String, Object>();
    for (String k :
        List.of(
            "id", "session_id", "bytes", "sha256", "duration_seconds", "state", "consent_version"))
      out.put(k, m.get(k));
    if (m.get("state").equals("CREATED") && !Boolean.TRUE.equals(m.get("expired")))
      out.put("uploadUrl", links.link(id, owner, "UPLOAD"));
    if (m.get("state").equals("READY")) out.put("playbackUrl", links.link(id, owner, "PLAYBACK"));
    return out;
  }

  public Map<String, Object> initiate(
      String owner, UUID session, UUID id, int bytes, String sha, String consent) {
    storage.require();
    if (!"voice-consent-v1".equals(consent))
      throw problem(
          422,
          "MEDIA_CONSENT_REQUIRED",
          "Explicit audio storage and provider-processing consent is required.");
    if (bytes < 44 || bytes > WaveAudio.MAX_BYTES || sha == null || !sha.matches("[a-f0-9]{64}"))
      throw problem(422, "VALIDATION_FAILED", "Check the bounded recording size and SHA-256.");
    return tx.execute(status -> {
      db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:owner,41))")
          .param("owner", owner)
          .query(Object.class)
          .single();
      var old =
          db.sql("SELECT id FROM media_upload WHERE id=:id AND owner_id=:owner")
              .param("id", id)
              .param("owner", owner)
              .query(UUID.class)
              .optional();
      if (old.isPresent()) {
        var m = owned(owner, id);
        if (!sha.equals(m.get("sha256"))
            || !session.toString().equals(m.get("session_id"))
            || ((Number) m.get("bytes")).intValue() != bytes)
          throw problem(
              409,
              "IDEMPOTENCY_CONFLICT",
              "This recording key already identifies different audio.");
        return view(owner, id);
      }
      var valid =
          db.sql(
                  "SELECT id FROM voice_session WHERE id=:id AND owner_id=:owner AND state='OPEN' FOR UPDATE")
              .param("id", session)
              .param("owner", owner)
              .query(UUID.class)
              .optional();
      if (valid.isEmpty())
        throw problem(404, "RESOURCE_NOT_FOUND", "An owned open voice session is required.");
      long count =
          db.sql("SELECT count(*) FROM media_upload WHERE owner_id=:owner AND state<>'DELETED'")
              .param("owner", owner)
              .query(Long.class)
              .single();
      if (count >= 20)
        throw problem(
            429,
            "MEDIA_STORAGE_LIMIT",
            "Delete an unneeded recording before adding more; the local storage cap is20 recordings.");
      int inserted =
          db.sql(
                  "INSERT INTO media_upload(id,owner_id,session_id,object_key,bytes,sha256,consent_version) VALUES(:id,:owner,:session,:object,:bytes,:sha,:consent) ON CONFLICT(id) DO NOTHING")
              .param("id", id)
              .param("owner", owner)
              .param("session", session)
              .param("object", "recordings/" + id + ".wav")
              .param("bytes", bytes)
              .param("sha", sha)
              .param("consent", consent)
              .update();
      if (inserted != 1) throw problem(404, "RESOURCE_NOT_FOUND", "Recording unavailable.");
      return view(owner, id);
    });
  }

  public Map<String, Object> upload(
      String owner, UUID id, long expires, String signature, byte[] bytes) {
    owned(owner, id);
    links.verify(id, owner, "UPLOAD", expires, signature);
    double seconds = WaveAudio.duration(bytes);
    String sha = hash(bytes);
    return tx.execute(status -> {
      lock(owner, id);
      var m = owned(owner, id);
      if (!sha.equals(m.get("sha256")) || bytes.length != ((Number) m.get("bytes")).intValue())
        throw problem(
            422, "MEDIA_HASH_MISMATCH", "The recording does not match its initiated upload.");
      if (Set.of("UPLOADED", "READY").contains(m.get("state"))) return view(owner, id);
      if (Boolean.TRUE.equals(m.get("expired")))
        throw problem(
            410,
            "MEDIA_UPLOAD_EXPIRED",
            "Start a new recording upload; this reservation has expired.");
      if (!m.get("state").equals("CREATED"))
        throw problem(409, "MEDIA_STATE_CONFLICT", "This recording cannot be overwritten.");
      storage.put(m.get("object_key").toString(), bytes);
      db.sql(
              "UPDATE media_upload SET state='UPLOADED',duration_seconds=:seconds WHERE id=:id AND expires_at>now()")
          .param("id", id)
          .param("seconds", seconds)
          .update();
      return view(owner, id);
    });
  }

  public Map<String, Object> complete(String owner, UUID id) {
    return tx.execute(status -> {
      lock(owner, id);
      var m = owned(owner, id);
      if (m.get("state").equals("READY")) return view(owner, id);
      if (!Set.of("CREATED", "UPLOADED").contains(m.get("state")))
        throw problem(
            409, "MEDIA_STATE_CONFLICT", "Upload the validated recording before completion.");
      byte[] bytes = storage.read(m.get("object_key").toString());
      if (!hash(bytes).equals(m.get("sha256")))
        throw problem(
            409, "MEDIA_HASH_MISMATCH", "Stored recording integrity could not be confirmed.");
      double seconds = WaveAudio.duration(bytes);
      db.sql("UPDATE media_upload SET state='READY',duration_seconds=:seconds WHERE id=:id")
          .param("seconds", seconds)
          .param("id", id)
          .update();
      return view(owner, id);
    });
  }

  /** Called inside the voice aggregate transaction so deletion cannot resurrect confirmed text. */
  public Map<String, Object> readyForTurn(String owner, UUID id) {
    lock(owner, id);
    var value = owned(owner, id);
    if (!value.get("state").equals("READY"))
      throw problem(410, "MEDIA_UNAVAILABLE", "This recording is unavailable.");
    return value;
  }

  public byte[] playback(String owner, UUID id, long expires, String signature) {
    owned(owner, id);
    links.verify(id, owner, "PLAYBACK", expires, signature);
    return bytes(owner, id);
  }

  public byte[] bytes(String owner, UUID id) {
    var m = owned(owner, id);
    if (!m.get("state").equals("READY"))
      throw problem(
          410, "MEDIA_UNAVAILABLE", "This recording is not available for processing or playback.");
    byte[] bytes = storage.read(m.get("object_key").toString());
    if (!hash(bytes).equals(m.get("sha256")))
      throw problem(409, "MEDIA_HASH_MISMATCH", "The recording integrity check failed.");
    return bytes;
  }

  public Map<String, Object> relations(String owner, UUID id) {
    owned(owner, id);
    var snapshots =
        db.sql(
                "SELECT id::text FROM voice_snapshot WHERE owner_id=:owner AND body->'mediaIds' @> CAST(:media AS jsonb)")
            .param("owner", owner)
            .param("media", "[\"" + id + "\"]")
            .query(String.class)
            .list();
    return Map.of("mediaId", id, "ownerId", owner, "snapshotIds", snapshots);
  }

  public void delete(Jwt jwt, UUID id) {
    String owner = jwt.getSubject();
    var m = owned(owner, id);
    if (m.get("state").equals("DELETED")) return;
    tx.executeWithoutResult(status -> {
      lock(owner, id);
      db.sql("UPDATE media_upload SET state='DELETING' WHERE id=:id").param("id", id).update();
    });
    // Fail closed if the derived-provider data cannot yet be erased; same deletion can resume.
    ai.call(jwt, "DELETE", "/api/v1/ai/speaking/media/" + id, null, null);
    storage.delete(m.get("object_key").toString());
    tx.executeWithoutResult(status -> {
      lock(owner, id);
      db.sql(
              "DELETE FROM voice_snapshot WHERE owner_id=:owner AND body->'mediaIds' @> CAST(:media AS jsonb)")
          .param("owner", owner)
          .param("media", "[\"" + id + "\"]")
          .update();
      db.sql("DELETE FROM voice_turn WHERE id=:id AND owner_id=:owner")
          .param("id", id)
          .param("owner", owner)
          .update();
      db.sql("UPDATE media_upload SET state='DELETED' WHERE id=:id").param("id", id).update();
    });
  }

  private void lock(String owner, UUID id) {
    db.sql("SELECT id FROM media_upload WHERE id=:id AND owner_id=:owner FOR UPDATE")
        .param("id", id)
        .param("owner", owner)
        .query(UUID.class)
        .optional()
        .orElseThrow(() -> problem(404, "RESOURCE_NOT_FOUND", "Recording unavailable."));
  }

  static String hash(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  public static PracticeProblem problem(int status, String code, String message) {
    return new PracticeProblem(HttpStatus.valueOf(status), code, message, null);
  }
}
