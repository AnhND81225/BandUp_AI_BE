package com.bandup.profile.learning;

import com.bandup.profile.persistence.AdaptiveStore;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class ProfileProjection {
  final AdaptiveStore s;

  ProfileProjection(AdaptiveStore s) {
    this.s = s;
  }

  AdaptiveRules.Policy policy() {
    var b =
        s.json.readTree(
            s.db
                .sql("SELECT body::text FROM learning_policy WHERE id='adaptive-v1'")
                .query(String.class)
                .single());
    return new AdaptiveRules.Policy(
        "adaptive-v1",
        b.path("recurringAttempts").asInt(),
        b.path("resolveTasks").asInt(),
        b.path("masteryTasks").asInt(),
        b.path("minimumStudyDates").asInt(),
        b.path("minimumElapsedHours").asInt(),
        b.path("masteryAccuracy").asDouble());
  }

  public boolean applied(UUID event) {
    return s.db
            .sql("SELECT count(*) FROM processed_events WHERE event_id=:id")
            .param("id", event)
            .query(Long.class)
            .single()
        > 0;
  }

  public boolean assessment(Map<String, Object> event, Map<String, Object> result) {
    String owner = event.get("ownerId").toString();
    UUID eventId = UUID.fromString(event.get("eventId").toString()),
        id = UUID.fromString(event.get("aggregateId").toString());
    long revision = ((Number) event.get("aggregateRevision")).longValue();
    var payload = s.json.valueToTree(event.get("payload"));
    var e = s.json.valueToTree(result);
    if (!owner.equals(e.path("owner_id").asString())
        || !id.toString().equals(e.path("id").asString())
        || revision != e.path("revision").asLong()
        || !payload.path("attemptId").asString().equals(e.path("attempt_id").asString())
        || !payload.path("status").asString().equals(e.path("status").asString())
        || payload.path("submittedRevision").asLong() != e.path("submitted_revision").asLong())
      throw new IllegalArgumentException("PROJECTION_RELATIONSHIP_INVALID");
    return Boolean.TRUE.equals(
        s.tx.execute(tx -> {
          s.lock(owner);
          if (!record(event)) return false;
          if (!e.path("status").asString().equals("COMPLETED")) {
            checkpoint(owner, eventId, "ASSESSMENT_" + e.path("status").asString());
            return true;
          }
          UUID attempt = UUID.fromString(e.path("attempt_id").asString());
          long active =
              s.db
                  .sql(
                      "SELECT COALESCE(max(revision),0) FROM assessment_evidence WHERE owner_id=:owner AND attempt_id=:attempt AND active")
                  .param("owner", owner)
                  .param("attempt", attempt)
                  .query(Long.class)
                  .single();
          if (revision < e.path("latestAcceptedRevision").asLong() || revision <= active)
            return false;
          if (e.path("context").path("contentHash").asString("").isBlank())
            throw new IllegalArgumentException("PROJECTION_CONTEXT_INVALID");
          s.db
              .sql(
                  "UPDATE assessment_evidence SET active=false WHERE owner_id=:owner AND attempt_id=:attempt AND active")
              .param("owner", owner)
              .param("attempt", attempt)
              .update();
          s.db
              .sql(
                  "INSERT INTO assessment_evidence(evaluation_id,owner_id,attempt_id,revision,active,body) VALUES(:id,:owner,:attempt,:revision,true,CAST(:body AS jsonb))")
              .param("id", id)
              .param("owner", owner)
              .param("attempt", attempt)
              .param("revision", revision)
              .param("body", withStudyDate(owner, result))
              .update();
          for (var f : e.path("feedback").path("findings")) {
            String skill = AdaptiveRules.skill(f), pattern = AdaptiveRules.pattern(f);
            if (skill.isBlank() || skill.length() > 80) continue;
            UUID mistake = mistakeId(owner, skill, pattern);
            s.db
                .sql(
                    "INSERT INTO mistake_evidence VALUES(:mistake,:evaluation,:finding,CAST(:body AS jsonb)) ON CONFLICT DO NOTHING")
                .param("mistake", mistake)
                .param("evaluation", id)
                .param("finding", UUID.fromString(f.path("id").asString()))
                .param("body", f.toString())
                .update();
          }
          applyCorrections(owner);
          recompute(owner);
          checkpoint(owner, eventId, null);
          return true;
        }));
  }

  UUID mistakeId(String owner, String skill, String pattern) {
    UUID proposed = UUID.randomUUID();
    s.db
        .sql(
            "INSERT INTO mistake(id,owner_id,skill_id,pattern_key,state,body) VALUES(:id,:owner,:skill,:pattern,'DETECTED','{}') ON CONFLICT(owner_id,skill_id,pattern_key) DO NOTHING")
        .param("id", proposed)
        .param("owner", owner)
        .param("skill", skill)
        .param("pattern", pattern)
        .update();
    return s.db
        .sql(
            "SELECT id FROM mistake WHERE owner_id=:owner AND skill_id=:skill AND pattern_key=:pattern")
        .param("owner", owner)
        .param("skill", skill)
        .param("pattern", pattern)
        .query(UUID.class)
        .single();
  }

  public boolean correction(Map<String, Object> event, Map<String, Object> check) {
    var step = s.json.valueToTree(check);
    String owner = event.get("ownerId").toString();
    UUID eventId = UUID.fromString(event.get("eventId").toString());
    var payload = s.json.valueToTree(event.get("payload"));
    if (!owner.equals(step.path("ownerId").asString())
        || !step.path("id").asString().equals(payload.path("checkId").asString())
        || !step.path("attemptId").asString().equals(event.get("aggregateId"))
        || !step.path("assessmentId").asString().equals(payload.path("assessmentId").asString())
        || !step.path("findingId").asString().equals(payload.path("findingId").asString())
        || !step.path("passed").asBoolean()
        || !step.path("state").asString().equals("COMPLETED"))
      throw new IllegalArgumentException("CORRECTION_EVIDENCE_INVALID");
    return Boolean.TRUE.equals(
        s.tx.execute(tx -> {
          s.lock(owner);
          if (!record(event)) return false;
          s.db
              .sql(
                  "INSERT INTO correction_evidence(check_id,owner_id,body) VALUES(:check,:owner,CAST(:body AS jsonb)) ON CONFLICT DO NOTHING")
              .param("check", UUID.fromString(step.path("id").asString()))
              .param("owner", owner)
              .param("body", step.toString())
              .update();
          applyCorrections(owner);
          recompute(owner);
          checkpoint(owner, eventId, null);
          return true;
        }));
  }

  private void applyCorrections(String owner) {
    var receipts =
        s.rows(
            "SELECT to_jsonb(c)::text FROM correction_evidence c WHERE owner_id=:owner AND state='PENDING' ORDER BY created_at,check_id",
            Map.of("owner", owner));
    for (var receipt : receipts) {
      var step = s.json.valueToTree(receipt.get("body"));
      var m =
          s.rows(
              "SELECT jsonb_build_object('id',m.id,'hash',e.body->'context'->>'contentHash')::text FROM mistake m JOIN grouped_mistake_evidence f ON f.mistake_id=m.id JOIN assessment_evidence e ON e.evaluation_id=f.evaluation_id AND e.active WHERE m.owner_id=:owner AND e.evaluation_id=:assessment AND f.finding_id=:finding AND e.attempt_id=:attempt",
              Map.of(
                  "owner",
                  owner,
                  "assessment",
                  UUID.fromString(step.path("assessmentId").asString()),
                  "finding",
                  UUID.fromString(step.path("findingId").asString()),
                  "attempt",
                  UUID.fromString(step.path("attemptId").asString())));
      for (var row : m) {
        UUID id = UUID.fromString(row.get("id").toString());
        int created =
            s.db
                .sql(
                    "INSERT INTO transfer_request(id,owner_id,mistake_id,check_id,source_attempt_id,source_content_hash,due_at) VALUES(:id,:owner,:mistake,:check,:attempt,:hash,now()+interval '24 hours') ON CONFLICT DO NOTHING")
                .param("id", UUID.randomUUID())
                .param("owner", owner)
                .param("mistake", id)
                .param("check", UUID.fromString(step.path("id").asString()))
                .param("attempt", UUID.fromString(step.path("attemptId").asString()))
                .param("hash", row.get("hash"))
                .update();
        if (created == 1)
          s.db.sql("UPDATE mistake SET repairing_at=now() WHERE id=:id").param("id", id).update();
      }
      if (!m.isEmpty())
        s.db
            .sql("UPDATE correction_evidence SET state='APPLIED' WHERE check_id=:id")
            .param("id", UUID.fromString(step.path("id").asString()))
            .update();
      else if (s.db
          .sql(
              "SELECT EXISTS(SELECT FROM assessment_evidence WHERE owner_id=:owner AND evaluation_id=:assessment) OR EXISTS(SELECT FROM processed_events WHERE owner_id=:owner AND aggregate_id=:assessment)")
          .param("owner", owner)
          .param("assessment", UUID.fromString(step.path("assessmentId").asString()))
          .query(Boolean.class)
          .single())
        s.db
            .sql("UPDATE correction_evidence SET state='SUPERSEDED' WHERE check_id=:id")
            .param("id", UUID.fromString(step.path("id").asString()))
            .update();
    }
  }

  private String withStudyDate(String owner, Map<String, Object> result) {
    var copy = s.json.valueToTree(result).deepCopy();
    var context = (tools.jackson.databind.node.ObjectNode) copy.path("context");
    String zone =
        s.db
            .sql("SELECT timezone FROM learner_preference WHERE owner_id=:owner")
            .param("owner", owner)
            .query(String.class)
            .single();
    context.put("studyTimezone", zone);
    context.put(
        "studyDate",
        Instant.parse(context.path("submittedAt").asString())
            .atZone(ZoneId.of(zone))
            .toLocalDate()
            .toString());
    return copy.toString();
  }

  private boolean record(Map<String, Object> event) {
    return s.db
            .sql(
                "INSERT INTO processed_events(event_id,owner_id,aggregate_id,aggregate_revision) VALUES(:id,:owner,:aggregate,:revision) ON CONFLICT DO NOTHING")
            .param("id", UUID.fromString(event.get("eventId").toString()))
            .param("owner", event.get("ownerId"))
            .param("aggregate", UUID.fromString(event.get("aggregateId").toString()))
            .param("revision", event.get("aggregateRevision"))
            .update()
        == 1;
  }

  private void checkpoint(String owner, UUID event, String error) {
    s.db
        .sql(
            "INSERT INTO projection_checkpoint(owner_id,revision,last_event_id,last_error) VALUES(:owner,1,:event,:error) ON CONFLICT(owner_id) DO UPDATE SET revision=projection_checkpoint.revision+1,as_of=now(),last_event_id=:event,last_error=:error")
        .param("owner", owner)
        .param("event", event)
        .param("error", error)
        .update();
  }

  // ponytail: recompute owned history on supersession; use incremental aggregates only when
  // measured learner-history latency requires them.
  void recompute(String owner) {
    recompute(owner, Set.of());
  }

  void recompute(String owner, Set<UUID> repairIds) {
    var p = policy();
    ZoneId zone =
        ZoneId.of(
            s.db
                .sql("SELECT timezone FROM learner_preference WHERE owner_id=:owner")
                .param("owner", owner)
                .query(String.class)
                .single());
    var evidence =
        s
            .db
            .sql(
                "SELECT body::text FROM assessment_evidence WHERE owner_id=:owner AND active ORDER BY received_at,evaluation_id")
            .param("owner", owner)
            .query(String.class)
            .list()
            .stream()
            .map(s.json::readTree)
            .toList();
    var trials = AdaptiveRules.trials(evidence);
    var mistakes =
        s.rows(
            "SELECT to_jsonb(m)::text FROM mistake m WHERE owner_id=:owner ORDER BY id",
            Map.of("owner", owner));
    for (var mistake : mistakes) {
      UUID id = UUID.fromString(mistake.get("id").toString());
      if (!repairIds.isEmpty() && !repairIds.contains(id)) continue;
      String skill = mistake.get("skill_id").toString(),
          pattern = mistake.get("pattern_key").toString();
      var occurrences =
          s.rows(
              "SELECT jsonb_build_object('evaluationId',e.evaluation_id,'attemptId',e.attempt_id,'findingId',f.finding_id,'finding',f.body,'context',e.body->'context','measurement',e.body->>'measurement')::text FROM grouped_mistake_evidence f JOIN assessment_evidence e ON e.evaluation_id=f.evaluation_id AND e.active WHERE f.mistake_id=:id ORDER BY e.body->'context'->>'submittedAt',f.finding_id",
              Map.of("id", id));
      var independent = new HashSet<String>();
      var failedHashes = new HashSet<String>();
      Instant last = Instant.EPOCH;
      int provisional = 0;
      boolean critical = false;
      for (var occurrence : occurrences) {
        var o = s.json.valueToTree(occurrence);
        var c = o.path("context");
        Instant at = Instant.parse(c.path("submittedAt").asString());
        if (at.isAfter(last)) last = at;
        failedHashes.add(c.path("contentHash").asString());
        if ("REVIEWED_OBJECTIVE".equals(o.path("measurement").asString())
            && c.path("mode").asString().equals("INDEPENDENT")
            && c.path("assisted").isBoolean()
            && !c.path("assisted").asBoolean()) independent.add(o.path("attemptId").asString());
        if (!o.path("measurement").asString().equals("REVIEWED_OBJECTIVE")) provisional++;
        critical |= o.path("finding").path("critical").asBoolean();
      }
      Instant repair =
          mistake.get("repairing_at") == null
              ? Instant.EPOCH
              : Instant.parse(mistake.get("repairing_at").toString());
      Instant since = last.isAfter(repair) ? last : repair;
      var fresh =
          AdaptiveRules.fresh(
              trials.stream()
                  .filter(t ->
                      t.skill().equals(skill)
                          && t.pattern().equals(pattern)
                          && t.expires().isAfter(Instant.now()))
                  .toList(),
              since,
              failedHashes);
      var successes = fresh.stream().filter(AdaptiveRules.Trial::correct).toList();
      // Resolution must be supported within one comparable track/difficulty/measurement group.
      var measuredContexts = new HashSet<String>();
      for (var occurrence : occurrences) {
        var c = s.json.valueToTree(occurrence.get("context"));
        measuredContexts.add(
            c.path("track").asString()
                + "|"
                + c.path("difficulty").asString()
                + "|exact-choice-v1");
      }
      // A reviewed recognition quiz cannot resolve an uncalibrated productive-writing finding.
      boolean resolved =
          provisional == 0
              && !measuredContexts.isEmpty()
              && measuredContexts.stream()
                  .allMatch(group -> {
                    var matching =
                        successes.stream().filter(t -> t.comparison().equals(group)).toList();
                    return matching.size() >= p.resolve()
                        && AdaptiveRules.spaced(matching, zone, p);
                  });
      String previous = mistake.get("state").toString();
      Instant resolvedAt =
          mistake.get("resolved_at") == null
              ? Instant.EPOCH
              : Instant.parse(mistake.get("resolved_at").toString());
      boolean reopened = resolvedAt.isAfter(Instant.EPOCH) && last.isAfter(resolvedAt);
      String state =
          occurrences.isEmpty()
              ? "WITHDRAWN"
              : resolved
                  ? "RESOLVED"
                  : repair.isAfter(last)
                      ? "REPAIRING"
                      : reopened
                          ? "REOPENED"
                          : independent.size() >= p.recurring() ? "RECURRING" : "DETECTED";
      var body = new LinkedHashMap<String, Object>();
      body.put(
          "attemptCount", occurrences.stream().map(o -> o.get("attemptId")).distinct().count());
      body.put("independentAttemptCount", independent.size());
      body.put("provisionalOccurrences", provisional);
      body.put("critical", critical);
      body.put("freshSuccessCount", successes.size());
      body.put("lastSeen", last.equals(Instant.EPOCH) ? null : last.toString());
      body.put("policyVersion", p.id());
      body.put(
          "reasonCode",
          state.equals("RESOLVED")
              ? "FRESH_INDEPENDENT_TRANSFER_VERIFIED"
              : state.equals("REPAIRING")
                  ? "ASSISTED_CORRECTION_ONLY"
                  : state.equals("WITHDRAWN")
                      ? "EVIDENCE_SUPERSEDED"
                      : provisional > 0 ? "PROVISIONAL_CLASSIFICATION" : "REVIEWED_FINDING");
      int relapse =
          ((Number) mistake.get("relapse_count")).intValue()
              + ((state.equals("REOPENED") && !previous.equals("REOPENED")) ? 1 : 0);
      s.db
          .sql(
              "UPDATE mistake SET state=:state,body=CAST(:body AS jsonb),resolved_at=CASE WHEN :resolved AND state<>'RESOLVED' THEN :at ELSE resolved_at END,relapse_count=:relapse WHERE id=:id")
          .param("id", id)
          .param("state", state)
          .param("body", s.json(body))
          .param("resolved", resolved)
          .param(
              "at",
              successes.stream()
                  .map(AdaptiveRules.Trial::at)
                  .max(Comparator.naturalOrder())
                  .orElse(Instant.EPOCH)
                  .atOffset(ZoneOffset.UTC))
          .param("relapse", relapse)
          .update();
      if (!state.equals(previous))
        s.db
            .sql("INSERT INTO mistake_transition VALUES(:id,:mistake,:state,:reason,now())")
            .param("id", UUID.randomUUID())
            .param("mistake", id)
            .param("state", state)
            .param("reason", body.get("reasonCode"))
            .update();
    }
    if (!repairIds.isEmpty()) return;
    var groups = new TreeMap<String, List<AdaptiveRules.Trial>>();
    for (var t : trials)
      groups.computeIfAbsent(t.skill() + ":" + t.comparison(), k -> new ArrayList<>()).add(t);
    s.db.sql("DELETE FROM skill_state WHERE owner_id=:owner").param("owner", owner).update();
    for (var group : groups.values()) {
      var t = group.getFirst();
      boolean critical =
          s.db
              .sql(
                  "SELECT EXISTS(SELECT FROM mistake WHERE owner_id=:owner AND skill_id=:skill AND state NOT IN ('RESOLVED','WITHDRAWN') AND body->>'critical'='true')")
              .param("owner", owner)
              .param("skill", t.skill())
              .query(Boolean.class)
              .single();
      boolean mastered =
          s.db
              .sql(
                  "SELECT EXISTS(SELECT FROM skill_achievement WHERE owner_id=:owner AND skill_id=:skill AND comparison_key=:comparison)")
              .param("owner", owner)
              .param("skill", t.skill())
              .param("comparison", t.comparison())
              .query(Boolean.class)
              .single();
      var body = AdaptiveRules.skillState(group, zone, p, critical, mastered);
      body.put("skillId", t.skill());
      body.put("comparisonKey", t.comparison());
      if (body.get("state").equals("MASTERED"))
        s.db
            .sql(
                "INSERT INTO skill_achievement VALUES(:owner,:skill,:comparison,now(),CAST(:evidence AS jsonb),:policy) ON CONFLICT DO NOTHING")
            .param("owner", owner)
            .param("skill", t.skill())
            .param("comparison", t.comparison())
            .param(
                "evidence",
                s.json(group.stream().map(AdaptiveRules.Trial::evaluation).distinct().toList()))
            .param("policy", p.id())
            .update();
      s.db
          .sql("INSERT INTO skill_state VALUES(:owner,:skill,:comparison,CAST(:body AS jsonb))")
          .param("owner", owner)
          .param("skill", t.skill())
          .param("comparison", t.comparison())
          .param("body", s.json(body))
          .update();
    }
  }
}
