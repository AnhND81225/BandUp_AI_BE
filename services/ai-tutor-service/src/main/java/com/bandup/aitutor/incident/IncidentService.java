package com.bandup.aitutor.incident;

import static com.bandup.aitutor.persistence.AiStore.*;

import com.bandup.aitutor.persistence.AiStore;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IncidentService {
  public record Signal(
      UUID eventId, String service, String version, String code, String severity) {}

  private final AiStore s;

  IncidentService(AiStore s) {
    this.s = s;
  }

  private static final Set<String> SERVICES =
      Set.of(
          "gateway",
          "learning-profile-service",
          "content-service",
          "practice-service",
          "assessment-service",
          "ai-tutor-service");
  private static final Set<String> CODES =
      Set.of(
          "SERVICE_UNAVAILABLE",
          "QUEUE_STALLED",
          "BACKUP_FAILED",
          "HIGH_ERROR_RATE",
          "AI_USAGE_UNKNOWN",
          "PRIVACY_STEP_FAILED");
  private static final String SELECT =
      "SELECT jsonb_build_object('id',id,'service',service,'serviceVersion',service_version,'errorCode',error_code,'severity',severity,'state',state,'firstSeen',first_seen,'lastSeen',last_seen,'occurrences',occurrences,'version',version,'acknowledgedAt',acknowledged_at,'resolvedAt',resolved_at)::text FROM operational_incident ";

  @Transactional
  public Map<String, Object> signal(Signal input) {
    if (input.eventId() == null
        || input.service() == null
        || input.code() == null
        || input.severity() == null
        || !SERVICES.contains(input.service())
        || input.version() == null
        || !input.version().matches("(?:[a-f0-9]{40}|local|unversioned)")
        || !CODES.contains(input.code())
        || !Set.of("WARNING", "CRITICAL").contains(input.severity()))
      throw error(
          422,
          "VALIDATION_FAILED",
          "Use an allowlisted operational signal without private payload.");
    String fingerprint = hash(input.service() + ":" + input.version() + ":" + input.code());
    String bodyHash = hash(s.json(input));
    s.db
        .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
        .param("key", fingerprint)
        .query(Object.class)
        .single();
    var old =
        s.rows(
            "SELECT jsonb_build_object('hash',body_hash)::text FROM incident_signal WHERE event_id=:id",
            Map.of("id", input.eventId()));
    if (!old.isEmpty()) {
      if (!old.getFirst().get("hash").equals(bodyHash))
        throw error(
            409,
            "IDEMPOTENCY_CONFLICT",
            "This signal identity was already used for different metadata.");
    } else {
      s.db
          .sql(
              "INSERT INTO incident_signal(event_id,fingerprint,body_hash) VALUES(:event,:fingerprint,:hash)")
          .param("event", input.eventId())
          .param("fingerprint", fingerprint)
          .param("hash", bodyHash)
          .update();
      s.db
          .sql(
              "INSERT INTO operational_incident(id,fingerprint,service,service_version,error_code,severity,state) VALUES(:id,:fp,:service,:version,:code,:severity,'OPEN') ON CONFLICT(fingerprint) DO UPDATE SET last_seen=now(),occurrences=operational_incident.occurrences+1,version=operational_incident.version+1,severity=CASE WHEN operational_incident.severity='CRITICAL' THEN 'CRITICAL' ELSE EXCLUDED.severity END,state=CASE WHEN operational_incident.state='RESOLVED' THEN 'OPEN' ELSE operational_incident.state END,resolved_at=NULL")
          .param("id", UUID.randomUUID())
          .param("fp", fingerprint)
          .param("service", input.service())
          .param("version", input.version())
          .param("code", input.code())
          .param("severity", input.severity())
          .update();
    }
    return s.one(SELECT + " WHERE fingerprint=:fp", Map.of("fp", fingerprint));
  }

  Map<String, Object> list(int limit, UUID cursor, String state) {
    if (limit < 1
        || limit > 50
        || state != null && !Set.of("OPEN", "ACKNOWLEDGED", "RESOLVED").contains(state))
      throw error(422, "VALIDATION_FAILED", "Check incident filters and limit1–50.");
    var args = new HashMap<String, Object>();
    args.put("limit", limit + 1);
    String where = " WHERE true";
    if (cursor != null) {
      where += " AND id>:cursor";
      args.put("cursor", cursor);
    }
    if (state != null) {
      where += " AND state=:state";
      args.put("state", state);
    }
    var rows = s.rows(SELECT + where + " ORDER BY id LIMIT :limit", args);
    boolean more = rows.size() > limit;
    var items = rows.subList(0, Math.min(limit, rows.size()));
    var result = new LinkedHashMap<String, Object>();
    result.put("items", items);
    result.put("nextCursor", more ? items.getLast().get("id") : null);
    return result;
  }

  Map<String, Object> transition(
      String actor, UUID id, UUID key, long version, String reason, String target) {
    if (reason == null || reason.strip().length() < 8 || reason.length() > 1000)
      throw error(
          422,
          "VALIDATION_FAILED",
          "Provide an operational reason of8–1000 characters without private data.");
    return s.command(
        actor,
        key,
        "incident:" + id + ":" + target,
        Map.of("version", version, "reason", reason),
        () -> {
          var current = s.one(SELECT + " WHERE id=:id FOR UPDATE", Map.of("id", id));
          if (((Number) current.get("version")).longValue() != version)
            throw error(
                409,
                "INCIDENT_VERSION_CONFLICT",
                "Incident changed. Refresh its saved state before operating again.");
          if (current.get("state").equals("RESOLVED")
              || target.equals("ACKNOWLEDGED") && !current.get("state").equals("OPEN"))
            throw error(
                409,
                "INCIDENT_STATE_CONFLICT",
                "This incident transition is not available. Refresh its saved state.");
          String timestamp = target.equals("RESOLVED") ? "resolved_at" : "acknowledged_at";
          s.db
              .sql(
                  "UPDATE operational_incident SET state=:state,version=version+1,"
                      + timestamp
                      + "=now() WHERE id=:id")
              .param("state", target)
              .param("id", id)
              .update();
          s.audit(
              actor,
              "INCIDENT_" + target,
              id,
              reason,
              Map.of("previousState", current.get("state"), "version", version + 1));
          return s.one(SELECT + " WHERE id=:id", Map.of("id", id));
        });
  }
}
