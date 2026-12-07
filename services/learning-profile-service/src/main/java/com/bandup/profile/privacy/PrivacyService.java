package com.bandup.profile.privacy;

import static com.bandup.profile.persistence.AdaptiveStore.*;

import com.bandup.profile.persistence.AdaptiveStore;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class PrivacyService {
  private final AdaptiveStore s;

  PrivacyService(AdaptiveStore s) {
    this.s = s;
  }

  private static final String SELECT =
      "SELECT jsonb_build_object('id',id,'kind',kind,'state',state,'version',version,'createdAt',created_at,'updatedAt',updated_at,'errorCode',error_code)::text FROM privacy_request ";

  static void recentAuthentication(Jwt jwt) {
    var value = jwt.getClaim("auth_time");
    if (!(value instanceof Number time)
        || time.longValue() < Instant.now().minusSeconds(300).getEpochSecond()
        || time.longValue() > Instant.now().plusSeconds(30).getEpochSecond())
      throw error(
          403,
          "REAUTHENTICATION_REQUIRED",
          "Sign in again to confirm this sensitive data operation.");
  }

  List<Map<String, Object>> list(String owner) {
    return s.rows(
        SELECT + " WHERE owner_id=:owner ORDER BY created_at DESC,id LIMIT 50",
        Map.of("owner", owner));
  }

  Map<String, Object> owned(String owner, UUID id) {
    var row = s.one(SELECT + " WHERE id=:id AND owner_id=:owner", Map.of("id", id, "owner", owner));
    row.put(
        "steps",
        s.rows(
            "SELECT jsonb_build_object('service',service,'state',state,'evidenceRef',evidence_ref,'updatedAt',updated_at)::text FROM privacy_step WHERE request_id=:id ORDER BY service",
            Map.of("id", id)));
    return row;
  }

  Map<String, Object> create(Jwt jwt, UUID key, String kind, String confirmation) {
    recentAuthentication(jwt);
    if ((kind == null || !Set.of("EXPORT", "DELETE").contains(kind))
        || !Objects.equals(
            confirmation, kind.equals("DELETE") ? "DELETE MY ACCOUNT" : "EXPORT MY DATA"))
      throw error(
          422, "PRIVACY_CONFIRMATION_REQUIRED", "Confirm the exact requested data operation.");
    return command(
        jwt.getSubject(),
        key,
        "create",
        Map.of("kind", kind, "confirmation", confirmation),
        () -> {
          s.db
              .sql("SELECT pg_advisory_xact_lock(hashtextextended(:owner,9))")
              .param("owner", jwt.getSubject())
              .query(Object.class)
              .single();
          if (kind.equals("DELETE")
              && !s.rows(
                      SELECT
                          + " WHERE owner_hash=CAST(:owner AS char(64)) AND kind='DELETE' AND state IN ('REQUESTED','APPROVED','PROCESSING','ACTIVE_DATA_ERASED')",
                      Map.of("owner", hash(jwt.getSubject())))
                  .isEmpty())
            throw error(
                409,
                "PRIVACY_REQUEST_EXISTS",
                "A deletion request already exists. Check its saved state.");
          UUID id = UUID.randomUUID();
          s.db
              .sql(
                  "INSERT INTO privacy_request(id,owner_id,owner_hash,kind) VALUES(:id,:owner,:hash,:kind)")
              .param("id", id)
              .param("owner", jwt.getSubject())
              .param("hash", hash(jwt.getSubject()))
              .param("kind", kind)
              .update();
          if (kind.equals("DELETE"))
            for (String service :
                List.of(
                    "profile",
                    "content",
                    "practice",
                    "assessment",
                    "ai",
                    "identity",
                    "kafka",
                    "backups",
                    "provider",
                    "audit-financial"))
              s.db
                  .sql("INSERT INTO privacy_step(request_id,service) VALUES(:id,:service)")
                  .param("id", id)
                  .param("service", service)
                  .update();
          audit(
              id,
              jwt.getSubject(),
              "REQUESTED",
              "Explicit account-owner confirmation; no automatic deletion scheduled");
          return owned(jwt.getSubject(), id);
        });
  }

  Map<String, Object> cancel(Jwt jwt, UUID id, UUID key, long version) {
    return command(
        jwt.getSubject(),
        key,
        "cancel:" + id,
        Map.of("version", version),
        () -> {
          var current =
              s.one(
                  SELECT + " WHERE id=:id AND owner_id=:owner FOR UPDATE",
                  Map.of("id", id, "owner", jwt.getSubject()));
          if (((Number) current.get("version")).longValue() != version
              || !Set.of("REQUESTED", "APPROVED").contains(current.get("state")))
            throw error(
                409,
                "PRIVACY_VERSION_CONFLICT",
                "Request changed or processing began. Refresh its saved state.");
          s.db
              .sql(
                  "UPDATE privacy_request SET state='CANCELLED',version=version+1,updated_at=now() WHERE id=:id")
              .param("id", id)
              .update();
          audit(id, jwt.getSubject(), "CANCELLED", "Cancelled by account owner before processing");
          return owned(jwt.getSubject(), id);
        });
  }

  List<Map<String, Object>> pending() {
    return s.rows(
        SELECT
            + " WHERE kind='DELETE' AND state IN ('REQUESTED','APPROVED','PROCESSING','FAILED') ORDER BY CASE state WHEN 'REQUESTED' THEN 0 WHEN 'FAILED' THEN 1 ELSE 2 END,created_at,id LIMIT 50",
        Map.of());
  }

  Map<String, Object> approve(Jwt jwt, UUID id, UUID key, long version, String reason) {
    recentAuthentication(jwt);
    if (reason == null || reason.strip().length() < 8 || reason.length() > 1000)
      throw error(
          422, "VALIDATION_FAILED", "Provide a controlled-processing reason without private data.");
    return command(
        jwt.getSubject(),
        key,
        "approve:" + id,
        Map.of("version", version, "reason", reason),
        () -> {
          var current = s.one(SELECT + " WHERE id=:id FOR UPDATE", Map.of("id", id));
          if (!"DELETE".equals(current.get("kind"))
              || !"REQUESTED".equals(current.get("state"))
              || ((Number) current.get("version")).longValue() != version)
            throw error(
                409,
                "PRIVACY_VERSION_CONFLICT",
                "Only the current requested deletion can be approved.");
          s.db
              .sql(
                  "UPDATE privacy_request SET state='APPROVED',version=version+1,updated_at=now() WHERE id=:id")
              .param("id", id)
              .update();
          audit(id, jwt.getSubject(), "APPROVED", reason);
          return s.one(SELECT + " WHERE id=:id", Map.of("id", id));
        });
  }

  UUID beginExport(Jwt jwt, UUID id) {
    recentAuthentication(jwt);
    return s.tx.execute(status -> {
      var row =
          s.one(
              "SELECT jsonb_build_object('kind',kind,'state',state,'busy',export_until>now())::text FROM privacy_request WHERE id=:id AND owner_id=:owner FOR UPDATE",
              Map.of("id", id, "owner", jwt.getSubject()));
      if (!"EXPORT".equals(row.get("kind"))
          || !Set.of("REQUESTED", "COMPLETED").contains(row.get("state")))
        throw error(409, "PRIVACY_STATE_CONFLICT", "This request does not allow an export.");
      if (Boolean.TRUE.equals(row.get("busy")))
        throw error(
            409,
            "PRIVACY_EXPORT_BUSY",
            "An export stream is already running. Check its result before starting another.");
      UUID lease = UUID.randomUUID();
      s.db
          .sql(
              "UPDATE privacy_request SET export_lease_id=:lease,export_until=now()+interval '120 seconds' WHERE id=:id")
          .param("lease", lease)
          .param("id", id)
          .update();
      return lease;
    });
  }

  Map<String, Object> binding(UUID id, UUID leaseId) {
    return s.one(
        "SELECT jsonb_build_object('id',id,'ownerId',owner_id,'kind',kind,'leaseId',export_lease_id)::text FROM privacy_request WHERE id=:id AND kind='EXPORT' AND state IN ('REQUESTED','COMPLETED') AND export_lease_id=:lease AND export_until>now()",
        Map.of("id", id, "lease", leaseId));
  }

  void exportGenerated(String owner, UUID id, UUID lease) {
    s.tx.executeWithoutResult(status -> {
      int changed =
          s.db
              .sql(
                  "UPDATE privacy_request SET state='COMPLETED',updated_at=now(),version=version+1,error_code=NULL,export_until=NULL,export_lease_id=NULL WHERE id=:id AND owner_id=:owner AND export_lease_id=:lease AND export_until>now() AND state IN ('REQUESTED','COMPLETED')")
              .param("id", id)
              .param("owner", owner)
              .param("lease", lease)
              .update();
      if (changed != 1)
        throw error(
            409,
            "PRIVACY_STATE_CONFLICT",
            "Export was cancelled or its lease expired. No completed download was confirmed.");
      audit(
          id,
          owner,
          "EXPORT_GENERATED",
          "Complete learning-data stream generated; client receipt not assumed");
    });
  }

  void releaseExport(UUID id, UUID lease) {
    s.db
        .sql(
            "UPDATE privacy_request SET export_until=NULL,export_lease_id=NULL WHERE id=:id AND export_lease_id=:lease")
        .param("id", id)
        .param("lease", lease)
        .update();
  }

  void audit(UUID id, String actor, String action, String reason) {
    s.db
        .sql(
            "INSERT INTO privacy_audit(id,request_id,actor_hash,action,reason) VALUES(:id,:request,:actor,:action,:reason)")
        .param("id", UUID.randomUUID())
        .param("request", id)
        .param("actor", hash(actor))
        .param("action", action)
        .param("reason", reason)
        .update();
  }

  private Map<String, Object> command(
      String actor, UUID key, String operation, Object body, Supplier<Map<String, Object>> work) {
    return s.tx.execute(status -> {
      s.db
          .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,11))")
          .param("key", actor + ":" + key)
          .query(Object.class)
          .single();
      String fingerprint = hash(operation + ":" + s.json(body));
      var old =
          s.rows(
              "SELECT jsonb_build_object('hash',fingerprint,'result',result)::text FROM privacy_command WHERE actor_id=:actor AND key=:key",
              Map.of("actor", actor, "key", key));
      if (!old.isEmpty()) {
        if (!old.getFirst().get("hash").equals(fingerprint))
          throw error(
              409,
              "PROFILE_IDEMPOTENCY_CONFLICT",
              "This key was used for a different privacy command.");
        return s.parse(s.json(old.getFirst().get("result")));
      }
      var result = work.get();
      s.db
          .sql(
              "INSERT INTO privacy_command(actor_id,key,fingerprint,result) VALUES(:actor,:key,:hash,CAST(:result AS jsonb))")
          .param("actor", actor)
          .param("key", key)
          .param("hash", fingerprint)
          .param("result", s.json(result))
          .update();
      return result;
    });
  }
}
