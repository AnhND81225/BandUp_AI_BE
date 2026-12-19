package com.bandup.profile.learning;

import com.bandup.profile.client.ServiceHttp;
import com.bandup.profile.persistence.AdaptiveStore;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AdaptivePlanner {
  // Only break ties among already eligible tasks. Preserve prerequisites and active plans.
  private static final List<String> LEVELS = List.of("A1", "A2", "B1", "B2", "C1", "C2");

  static Map<String, String> preferredLevels(
      List<Map<String, Object>> states, String track, Instant now) {
    var result = new HashMap<String, String>();
    var latest = new HashMap<String, Instant>();
    for (var state : states) {
      var key = String.valueOf(state.get("comparisonKey")).split("[|]");
      if (key.length != 3
          || !track.equals(key[0])
          || !"exact-choice-v1".equals(key[2])
          || state.get("freshUntil") == null
          || state.get("lastAssessedAt") == null
          || !Instant.parse(state.get("freshUntil").toString()).isAfter(now)) continue;
      int index = LEVELS.indexOf(key[1]);
      if (index < 0) continue;
      var skill = state.get("skillId").toString();
      var at = Instant.parse(state.get("lastAssessedAt").toString());
      if (!at.isAfter(latest.getOrDefault(skill, Instant.MIN))) continue;
      latest.put(skill, at);
      if ("MASTERED".equals(state.get("state"))) index = Math.min(index + 1, LEVELS.size() - 1);
      result.put(skill, LEVELS.get(index));
    }
    return result;
  }

  private final JourneyService journey;
  private final AdaptiveStore s;
  private final ServiceHttp http;
  private final String content, practice, assessment;
  private final boolean enabled;

  AdaptivePlanner(
      AdaptiveStore s,
      JourneyService journey,
      ServiceHttp http,
      @Value("${CONTENT_URL:http://content-service:8082}") String content,
      @Value("${PRACTICE_URL:http://practice-service:8083}") String practice,
      @Value("${ASSESSMENT_URL:http://assessment-service:8084}") String assessment,
      @Value("${bandup.planner.enabled:true}") boolean enabled) {
    this.enabled = enabled;
    this.journey = journey;
    this.assessment = assessment;
    this.s = s;
    this.http = http;
    this.content = content;
    this.practice = practice;
  }

  @org.springframework.scheduling.annotation.Scheduled(
      fixedDelayString = "${bandup.planner.delay-ms:500}")
  void tick() {
    if (enabled) refresh();
  }

  void refresh() {
    try {
      var pending =
          s.rows(
              """
              SELECT jsonb_build_object('id',p.id,'owner',p.owner_id,'duration',p.duration,
                'requested',p.refresh_after)::text
              FROM learning_plan p JOIN learner_preference u ON u.owner_id=p.owner_id
              WHERE p.needs_refresh AND p.refresh_after<=now()
                AND p.study_date=(now() AT TIME ZONE u.timezone)::date
              ORDER BY p.refresh_after,p.id LIMIT 12
              """,
              Map.of());
      // Share scheduler time with assessment ingestion. Never interrupt a plan in progress.
      long started = System.nanoTime();
      for (var p : pending) {
        if (System.nanoTime() - started >= 500_000_000L) break;
        UUID id = UUID.fromString(p.get("id").toString());
        try {
          create(
              p.get("owner").toString(),
              UUID.randomUUID(),
              ((Number) p.get("duration")).intValue(),
              id,
              null);
        } catch (RuntimeException ex) {
          s.db
              .sql(
                  "UPDATE learning_plan SET refresh_after=now()+interval '30 seconds' WHERE id=:id AND needs_refresh AND refresh_after=CAST(:requested AS timestamptz)")
              .param("id", id)
              .param("requested", p.get("requested").toString())
              .update();
          org.slf4j.LoggerFactory.getLogger(AdaptivePlanner.class)
              .warn("Future plan refresh retained: type={}", ex.getClass().getSimpleName());
        }
      }
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(AdaptivePlanner.class)
          .warn("Future plan storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  static void validateDuration(int minutes) {
    if (!Set.of(5, 15, 30, 60).contains(minutes))
      throw AdaptiveStore.error(422, "VALIDATION_FAILED", "Choose 5, 15, 30 or 60 minutes.");
  }

  Map<String, Object> create(String owner, UUID key, int minutes) {
    return create(owner, key, minutes, null, null);
  }

  Map<String, Object> create(String owner, UUID key, int minutes, Long setupRevision) {
    return create(owner, key, minutes, null, setupRevision);
  }

  private void syncSkills(Object skills) {
    // Filter unchanged rows before ON CONFLICT, which otherwise locks even skipped updates.
    s.db
        .sql(
            """
            INSERT INTO skill_definition AS current_skill (id,parent_id,label,objective)
            SELECT incoming.id,incoming.parent_id,incoming.label,incoming.objective
            FROM jsonb_to_recordset(CAST(:skills AS jsonb))
              AS incoming(id text,parent_id text,label text,objective text)
            LEFT JOIN skill_definition old ON old.id=incoming.id
            WHERE old.id IS NULL OR (old.parent_id,old.label,old.objective)
              IS DISTINCT FROM (incoming.parent_id,incoming.label,incoming.objective)
            ORDER BY incoming.id
            ON CONFLICT(id) DO UPDATE SET parent_id=excluded.parent_id,
              label=excluded.label,objective=excluded.objective
            WHERE (current_skill.parent_id,current_skill.label,current_skill.objective)
              IS DISTINCT FROM (excluded.parent_id,excluded.label,excluded.objective)
            """)
        .param("skills", s.json(skills))
        .update();
  }

  private Map<String, Object> create(
      String owner, UUID key, int minutes, UUID refreshId, Long setupRevision) {
    validateDuration(minutes);
    // Recheck the track under the command lock after the remote call.
    String track =
        s.db
            .sql("SELECT exam_track FROM learner_preference WHERE owner_id=:owner")
            .param("owner", owner)
            .query(String.class)
            .optional()
            .orElseGet(() ->
                s.tx.execute(tx -> {
                  s.lock(owner);
                  return s.db
                      .sql("SELECT exam_track FROM learner_preference WHERE owner_id=:owner")
                      .param("owner", owner)
                      .query(String.class)
                      .single();
                }));
    var bank = http.get(content + "/internal/content/plan-bank?track=" + ServiceHttp.encode(track));
    return s.command(
        owner,
        key,
        "plan",
        setupRevision == null
            ? Map.of("minutes", minutes)
            : Map.of("minutes", minutes, "setupRevision", setupRevision),
        () -> {
          var p =
              s.one(
                  "SELECT to_jsonb(p)::text FROM learner_preference p WHERE owner_id=:owner FOR UPDATE",
                  Map.of("owner", owner));
          if (!p.get("exam_track").equals(track))
            throw AdaptiveStore.error(
                409, "PROFILE_REVISION_CONFLICT", "Your track changed. Reload before planning.");
          if (setupRevision != null
              && (p.get("onboarding_completed_at") == null
                  || ((Number) p.get("revision")).longValue() != setupRevision
                  || ((Number) p.get("daily_minutes")).intValue() != minutes))
            throw AdaptiveStore.error(
                409,
                "PROFILE_REVISION_CONFLICT",
                "Reload your saved study preferences before planning.");
          ZoneId zone = ZoneId.of(p.get("timezone").toString());
          LocalDate date = LocalDate.now(zone);
          var existing =
              s.rows(
                  "SELECT to_jsonb(p)::text FROM learning_plan p WHERE owner_id=:owner AND study_date=:date AND duration=:duration FOR UPDATE",
                  Map.of("owner", owner, "date", date, "duration", minutes));
          // Finishing setup in another tab must never replace existing assignments.
          if (setupRevision != null && !existing.isEmpty())
            return read(owner, UUID.fromString(existing.getFirst().get("id").toString()));
          syncSkills(bank.get("skills"));
          // A manual refresh, a different worker or a new local day can supersede queued work.
          if (refreshId != null
              && (existing.isEmpty()
                  || !refreshId.toString().equals(existing.getFirst().get("id"))
                  || !Boolean.TRUE.equals(existing.getFirst().get("needs_refresh"))))
            return Map.of();
          var checkpoint =
              s.rows(
                  "SELECT to_jsonb(c)::text FROM projection_checkpoint c WHERE owner_id=:owner",
                  Map.of("owner", owner));
          String focus = journey.focus(owner, p.get("exam_track").toString());
          var skipped =
              s.db
                  .sql(
                      """
                      SELECT t.id FROM plan_task t JOIN learning_plan p ON p.id=t.plan_id
                      WHERE p.owner_id=:owner AND p.study_date=:date AND p.duration=:duration
                      AND t.state='SKIPPED' ORDER BY t.id
                      """)
                  .param("owner", owner)
                  .param("date", date)
                  .param("duration", minutes)
                  .query(UUID.class)
                  .list();
          var due = dueMistakes(owner, p.get("exam_track").toString());
          var carry =
              new HashSet<>(
                  s.db
                      .sql(
                          """
                          SELECT DISTINCT t.content_version_id FROM plan_task t
                          JOIN learning_plan p ON p.id=t.plan_id
                          WHERE p.owner_id=:owner AND p.study_date=:yesterday AND t.state='READY'
                            AND NOT EXISTS (SELECT FROM plan_task other JOIN learning_plan op ON op.id=other.plan_id
                              WHERE op.owner_id=p.owner_id AND op.study_date=p.study_date
                                AND other.content_version_id=t.content_version_id AND other.state IN ('ACTIVE','COMPLETED','SKIPPED'))
                          """)
                      .param("owner", owner)
                      .param("yesterday", date.minusDays(1))
                      .query(UUID.class)
                      .list());
          String fingerprint =
              AdaptiveStore.hash(
                  s.json(p)
                      + ":"
                      + s.json(checkpoint)
                      + ":"
                      + s.json(bank)
                      + ":adaptive-v1:journey-v2:"
                      + s.json(due)
                      + new TreeSet<>(carry)
                      + ":"
                      + focus
                      + ":"
                      + skipped);
          UUID id =
              existing.isEmpty()
                  ? UUID.randomUUID()
                  : UUID.fromString(existing.getFirst().get("id").toString());
          if (!existing.isEmpty() && existing.getFirst().get("input_hash").equals(fingerprint)) {
            s.db
                .sql("UPDATE learning_plan SET needs_refresh=false WHERE id=:id")
                .param("id", id)
                .update();
            return read(owner, id);
          }
          if (existing.isEmpty())
            s.db
                .sql(
                    "INSERT INTO learning_plan(id,owner_id,study_date,timezone,duration,input_hash,policy_version,availability) VALUES(:id,:owner,:date,:zone,:duration,:hash,'adaptive-v1','AVAILABLE')")
                .param("id", id)
                .param("owner", owner)
                .param("date", date)
                .param("zone", zone.getId())
                .param("duration", minutes)
                .param("hash", fingerprint)
                .update();
          else {
            s.db
                .sql(
                    "UPDATE learning_plan SET version=version+CASE WHEN EXISTS(SELECT FROM plan_task WHERE plan_id=:id AND state='READY') OR (SELECT COALESCE(sum(minutes),0) FROM plan_task WHERE plan_id=:id AND state IN ('ACTIVE','COMPLETED'))<duration THEN 1 ELSE 0 END,input_hash=:hash,updated_at=now() WHERE id=:id")
                .param("id", id)
                .param("hash", fingerprint)
                .update();
            s.db
                .sql("UPDATE plan_task SET state='REPLACED' WHERE plan_id=:id AND state='READY'")
                .param("id", id)
                .update();
          }
          int spent =
              s.db
                  .sql(
                      "SELECT COALESCE(sum(minutes),0) FROM plan_task WHERE plan_id=:id AND state IN ('ACTIVE','COMPLETED')")
                  .param("id", id)
                  .query(Integer.class)
                  .single();
          int remaining = Math.max(0, minutes - spent);
          var used =
              new HashSet<>(
                  s.db
                      .sql(
                          "SELECT DISTINCT body->>'contentHash' FROM plan_task WHERE plan_id=:id AND state IN ('ACTIVE','COMPLETED','SKIPPED')")
                      .param("id", id)
                      .query(String.class)
                      .list());
          used.addAll(
              s.db
                  .sql(
                      "SELECT DISTINCT body->'context'->>'contentHash' FROM assessment_evidence WHERE owner_id=:owner AND active")
                  .param("owner", owner)
                  .query(String.class)
                  .list());
          var states =
              s.rows(
                  "SELECT body::text FROM skill_state WHERE owner_id=:owner ORDER BY skill_id,comparison_key",
                  Map.of("owner", owner));
          var mastered = new HashSet<String>();
          var weak = new HashSet<String>();
          for (var state : states)
            if (state.get("comparisonKey").toString().startsWith(p.get("exam_track") + "|")) {
              if (state.get("state").equals("MASTERED")
                  && state.get("freshUntil") != null
                  && Instant.parse(state.get("freshUntil").toString()).isAfter(Instant.now()))
                mastered.add(state.get("skillId").toString());
              else weak.add(state.get("skillId").toString());
            }
          boolean baseline =
              states.stream()
                  .anyMatch(state ->
                      ((Number) state.get("evidenceCount")).intValue() > 0
                          && state
                              .get("comparisonKey")
                              .toString()
                              .startsWith(p.get("exam_track") + "|"));
          var candidates = new ArrayList<Map<String, Object>>();
          for (var item : s.json.valueToTree(bank.get("items"))) {
            var candidate = s.parse(item.toString());
            if (used.contains(
                candidate.getOrDefault("taskFingerprint", candidate.get("contentHash")))) continue;
            boolean allowed = true;
            for (var required : item.path("prerequisites"))
              allowed &= mastered.contains(required.asString());
            if (!allowed) continue;
            String skill = item.path("skillId").asString(), type = item.path("type").asString();
            if (baseline && type.equals("DIAGNOSTIC")) continue;
            var related = due.stream().filter(m -> m.get("skillId").equals(skill)).findFirst();
            String reason =
                !baseline && type.equals("DIAGNOSTIC")
                    ? "BASELINE_REQUIRED"
                    : type.equals("TRANSFER") && related.isPresent()
                        ? "INDEPENDENT_TRANSFER_DUE"
                        : !item.path("prerequisites").isEmpty()
                            ? "PREREQUISITE_MASTERY_UNLOCKED"
                            : weak.contains(skill) ? "SUPPORTED_SKILL_GAP" : "COVERAGE_PRACTICE";
            candidate.put("reasonCode", reason);
            if (carry.contains(UUID.fromString(candidate.get("versionId").toString())))
              candidate.put("continuedFromYesterday", true);
            if (related.filter(m -> Boolean.TRUE.equals(m.get("repeated"))).isPresent())
              candidate.put("repeatedMistake", true);
            candidate.put(
                "priority",
                reason.equals("BASELINE_REQUIRED")
                    ? 0
                    : reason.equals("INDEPENDENT_TRANSFER_DUE")
                        ? 1
                        : reason.equals("PREREQUISITE_MASTERY_UNLOCKED")
                            ? 2
                            : reason.equals("SUPPORTED_SKILL_GAP") ? 3 : 4);
            candidate.put("evidenceIds", related.map(m -> List.of(m.get("id"))).orElse(List.of()));
            candidates.add(candidate);
          }
          var levels = preferredLevels(states, p.get("exam_track").toString(), Instant.now());
          candidates.sort(
              Comparator.<Map<String, Object>>comparingInt(
                      c -> ((Number) c.get("priority")).intValue())
                  .thenComparingInt(c -> Boolean.TRUE.equals(c.get("repeatedMistake")) ? 0 : 1)
                  .thenComparingInt(c -> Objects.equals(c.get("skillId"), focus) ? 0 : 1)
                  .thenComparingInt(c ->
                      levels.containsKey(c.get("skillId"))
                              && levels.get(c.get("skillId")).equals(c.get("difficulty"))
                          ? 0
                          : 1)
                  .thenComparingInt(
                      c -> Boolean.TRUE.equals(c.get("continuedFromYesterday")) ? 0 : 1)
                  .thenComparingInt(c -> -((Number) c.get("minutes")).intValue())
                  .thenComparing(c -> c.get("versionId").toString()));
          int selected = 0;
          for (var candidate : candidates) {
            int duration = ((Number) candidate.get("minutes")).intValue();
            if (duration > remaining || duration <= 0) continue;
            // A baseline takes precedence over measuring an arbitrary weak skill; no invented
            // difficulty formula.
            if (!baseline && spent > 0) break;
            if (!baseline && !candidate.get("type").equals("DIAGNOSTIC")) continue;
            if (!used.add(
                (String) candidate.getOrDefault("taskFingerprint", candidate.get("contentHash"))))
              continue;

            candidate.remove("priority");
            candidate.put("planPosition", selected);
            candidate.put("planTrack", p.get("exam_track"));
            candidate.put(
                "contentHash",
                candidate.getOrDefault("taskFingerprint", candidate.get("contentHash")));
            s.db
                .sql(
                    "INSERT INTO plan_task(id,plan_id,content_version_id,body,minutes,state) VALUES(:id,:plan,:content,CAST(:body AS jsonb),:minutes,'READY')")
                .param("id", UUID.randomUUID())
                .param("plan", id)
                .param("content", UUID.fromString(candidate.get("versionId").toString()))
                .param("body", s.json(candidate))
                .param("minutes", duration)
                .update();
            remaining -= duration;
            selected++;
            if (!baseline) break;
          }
          String availability =
              selected == 0 && spent == 0 ? "NO_ELIGIBLE_REVIEWED_CONTENT" : "AVAILABLE";
          s.db
              .sql(
                  "UPDATE learning_plan SET availability=:availability,needs_refresh=false WHERE id=:id")
              .param("id", id)
              .param("availability", availability)
              .update();
          return read(owner, id);
        });
  }

  List<Map<String, Object>> dueMistakes(String owner, String track) {
    return s.rows(
        """
        WITH eligible AS (
          SELECT m.id,m.skill_id,
            count(DISTINCT e.attempt_id) FILTER (WHERE e.body->>'measurement'='REVIEWED_OBJECTIVE' AND e.body->'context'->>'mode'='INDEPENDENT'
              AND e.body->'context'->'assisted'='false'::jsonb) >= (SELECT (body->>'recurringAttempts')::int FROM learning_policy WHERE id='adaptive-v1') AS repeated
          FROM mistake m JOIN grouped_mistake_evidence f ON f.mistake_id=m.id
          JOIN assessment_evidence e ON e.evaluation_id=f.evaluation_id AND e.owner_id=m.owner_id
          WHERE m.owner_id=:owner AND e.active AND e.body->'context'->>'track'=:track
            AND m.state IN ('DETECTED','RECURRING','REOPENED','REPAIRING')
            AND NOT EXISTS(SELECT FROM transfer_request t WHERE t.mistake_id=m.id AND t.due_at>now())
          GROUP BY m.id,m.skill_id
        )
        SELECT jsonb_build_object('id',id,'skillId',skill_id,'repeated',repeated)::text
        FROM eligible ORDER BY repeated DESC,id
        """,
        Map.of("owner", owner, "track", track));
  }

  // Keep plan metadata and tasks on the same snapshot without blocking a refresh.
  @org.springframework.transaction.annotation.Transactional(
      readOnly = true,
      isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  Map<String, Object> today(String owner, int duration) {
    validateDuration(duration);
    return snapshot(owner, duration);
  }

  Map<String, Object> snapshot(String owner, int duration) {
    var plans =
        s.db
            .sql(
                """
                SELECT l.id FROM learning_plan l JOIN learner_preference p ON p.owner_id=l.owner_id
                WHERE l.owner_id=:owner AND l.study_date=(now() AT TIME ZONE p.timezone)::date AND l.duration=:duration
                """)
            .param("owner", owner)
            .param("duration", duration)
            .query(UUID.class)
            .list();
    return plans.isEmpty()
        ? Map.of("availability", "NOT_GENERATED", "tasks", List.of(), "duration", duration)
        : read(owner, plans.getFirst());
  }

  Map<String, Object> read(String owner, UUID id) {
    var p =
        s.one(
            "SELECT jsonb_build_object('id',id,'studyDate',study_date,'timezone',timezone,'duration',duration,'version',version,'policyVersion',policy_version,'availability',availability,'refreshPending',needs_refresh OR EXISTS(SELECT FROM plan_task t JOIN learner_preference pref ON pref.owner_id=:owner WHERE t.plan_id=:id AND t.state='READY' AND t.body->>'planTrack'<>pref.exam_track),'updatedAt',updated_at)::text FROM learning_plan WHERE id=:id AND owner_id=:owner",
            Map.of("id", id, "owner", owner));
    var tasks =
        s.rows(
            "SELECT jsonb_build_object('id',id,'content',body-'planPosition'-'planTrack','minutes',minutes,'state',state,'attemptId',attempt_id,'evaluationId',completed_evaluation_id,'completedAt',completed_at)::text FROM plan_task WHERE plan_id=:id AND state<>'REPLACED' ORDER BY created_at,(body->>'planPosition')::int,id",
            Map.of("id", id));
    p.put("tasks", tasks);
    p.put("completedTasks", tasks.stream().filter(t -> t.get("state").equals("COMPLETED")).count());
    p.put("mission", mission(tasks));
    return p;
  }

  static Map<String, Object> mission(List<Map<String, Object>> tasks) {
    int planned = 0, completed = 0, skipped = 0;
    Object next = null;
    for (var task : tasks) {
      String state = task.get("state").toString();
      if (state.equals("SKIPPED")) {
        skipped++;
        continue;
      }
      int minutes = ((Number) task.get("minutes")).intValue();
      planned += minutes;
      if (state.equals("COMPLETED")) completed += minutes;
      else if (next == null) next = task.get("id");
    }
    for (var task : tasks) {
      if ("ACTIVE".equals(task.get("state"))) {
        next = task.get("id");
        break;
      }
    }
    var summary = new LinkedHashMap<String, Object>();
    summary.put("nextTaskId", next);
    summary.put("plannedMinutes", planned);
    summary.put("completedMinutes", completed);
    summary.put("skippedTasks", skipped);
    return summary;
  }

  Map<String, Object> task(String owner, UUID plan, UUID task) {
    return s.one(
        "SELECT (to_jsonb(t)||jsonb_build_object('owner_id',p.owner_id,'plan_created_at',p.created_at,'track_changed',coalesce(t.body->>'planTrack'<>(SELECT exam_track FROM learner_preference WHERE owner_id=p.owner_id),false)))::text FROM plan_task t JOIN learning_plan p ON p.id=t.plan_id WHERE t.id=:task AND p.id=:plan AND p.owner_id=:owner FOR UPDATE OF t",
        Map.of("task", task, "plan", plan, "owner", owner));
  }

  Map<String, Object> start(
      String owner, UUID key, UUID plan, UUID task, UUID attempt, long version) {
    var relationship =
        http.get(
            practice
                + "/internal/practice/relationships/"
                + attempt
                + "?ownerId="
                + ServiceHttp.encode(owner));
    return s.command(
        owner,
        key,
        "task-start:" + task,
        Map.of("attemptId", attempt, "expectedVersion", version),
        () -> {
          var t = task(owner, plan, task);
          checkVersion(owner, plan, version);
          if (!t.get("state").equals("READY")
              || Boolean.TRUE.equals(t.get("track_changed"))
              || !t.get("content_version_id").equals(relationship.get("contentVersionId"))
              || !"INDEPENDENT".equals(relationship.get("mode"))
              || !owner.equals(relationship.get("ownerId"))
              || !attempt.toString().equals(relationship.get("id"))
              || Instant.parse(relationship.get("startedAt").toString())
                  .isBefore(Instant.parse(t.get("plan_created_at").toString())))
            throw AdaptiveStore.error(
                409,
                "PRACTICE_STEP_NOT_READY",
                "Start a fresh independent attempt for this exact assigned task.");
          s.db
              .sql("UPDATE plan_task SET state='ACTIVE',attempt_id=:attempt WHERE id=:id")
              .param("id", task)
              .param("attempt", attempt)
              .update();
          bump(plan);
          return read(owner, plan);
        });
  }

  Map<String, Object> action(
      String owner, UUID key, UUID plan, UUID task, long version, boolean complete) {
    UUID verified = null;
    if (complete) {
      var acceptedRows =
          s.rows(
              "SELECT jsonb_build_object('id',e.evaluation_id)::text FROM plan_task t JOIN learning_plan p ON p.id=t.plan_id JOIN assessment_evidence e ON e.attempt_id=t.attempt_id AND e.active AND e.owner_id=p.owner_id WHERE t.id=:task AND p.id=:plan AND p.owner_id=:owner",
              Map.of("task", task, "plan", plan, "owner", owner));
      if (acceptedRows.isEmpty())
        throw AdaptiveStore.error(
            409,
            "MASTERY_EVIDENCE_INSUFFICIENT",
            "Wait for this task assessment to be accepted before completing it.");
      var accepted = acceptedRows.getFirst();
      verified = UUID.fromString(accepted.get("id").toString());
      var result =
          http.get(
              assessment
                  + "/internal/assessments/"
                  + verified
                  + "/projection?ownerId="
                  + ServiceHttp.encode(owner));
      if (!verified.toString().equals(result.get("id"))
          || !owner.equals(result.get("owner_id"))
          || !"COMPLETED".equals(result.get("status"))
          || "PARTIAL".equals(s.json.valueToTree(result.get("feedback")).path("status").asString()))
        throw AdaptiveStore.error(
            409,
            "MASTERY_EVIDENCE_INSUFFICIENT",
            "Complete the required assessment items before marking this task complete.");
      var writing = s.json.valueToTree(result.get("context")).path("writingAttemptId");
      if (!writing.isNull() && !writing.isMissingNode()) {
        var linked =
            s.rows(
                "SELECT jsonb_build_object('id',evaluation_id)::text FROM assessment_evidence WHERE owner_id=:owner AND attempt_id=:attempt AND active",
                Map.of("owner", owner, "attempt", UUID.fromString(writing.asString())));
        if (linked.isEmpty())
          throw AdaptiveStore.error(
              409,
              "MASTERY_EVIDENCE_INSUFFICIENT",
              "The submitted writing sample is still awaiting an accepted assessment.");
        http.get(
            assessment
                + "/internal/assessments/"
                + linked.getFirst().get("id")
                + "/projection?ownerId="
                + ServiceHttp.encode(owner));
      }
    }
    final UUID verifiedId = verified;
    return s.command(
        owner,
        key,
        "task:" + task + ":" + complete,
        Map.of("expectedVersion", version),
        () -> {
          var t = task(owner, plan, task);
          checkVersion(owner, plan, version);
          if (!Set.of("READY", "ACTIVE").contains(t.get("state"))
              || complete && !t.get("state").equals("ACTIVE"))
            throw AdaptiveStore.error(
                409,
                "PRACTICE_STEP_NOT_READY",
                "This task cannot be changed in its current state.");
          UUID evaluation = null;
          if (complete) {
            var accepted =
                s.rows(
                    "SELECT jsonb_build_object('id',evaluation_id)::text FROM assessment_evidence WHERE owner_id=:owner AND attempt_id=:attempt AND active AND body->'context'->>'contentVersionId'=:content",
                    Map.of(
                        "owner",
                        owner,
                        "attempt",
                        UUID.fromString(t.get("attempt_id").toString()),
                        "content",
                        t.get("content_version_id").toString()));
            if (accepted.isEmpty())
              throw AdaptiveStore.error(
                  409,
                  "MASTERY_EVIDENCE_INSUFFICIENT",
                  "The server has not received a valid assessment for this task. Your submitted work remains saved.");
            evaluation = UUID.fromString(accepted.getFirst().get("id").toString());
            if (!evaluation.equals(verifiedId))
              throw AdaptiveStore.error(
                  409,
                  "PLAN_REVISION_CONFLICT",
                  "The accepted evaluation changed. Reload before completing this task.");
          }
          s.db
              .sql(
                  "UPDATE plan_task SET state=:state,completed_evaluation_id=:evaluation,completed_at=CASE WHEN :complete THEN now() ELSE NULL END WHERE id=:id")
              .param("id", task)
              .param("state", complete ? "COMPLETED" : "SKIPPED")
              .param("evaluation", evaluation)
              .param("complete", complete)
              .update();
          if (!complete) {
            s.db
                .sql("UPDATE learning_plan SET needs_refresh=true,refresh_after=now() WHERE id=:id")
                .param("id", plan)
                .update();
          }
          bump(plan);
          return read(owner, plan);
        });
  }

  private void checkVersion(String owner, UUID plan, long version) {
    if (s.db
            .sql("SELECT version FROM learning_plan WHERE id=:id AND owner_id=:owner FOR UPDATE")
            .param("id", plan)
            .param("owner", owner)
            .query(Long.class)
            .single()
        != version)
      throw AdaptiveStore.error(
          409, "PLAN_REVISION_CONFLICT", "The plan changed. Reload before updating a task.");
  }

  private void bump(UUID id) {
    s.db
        .sql("UPDATE learning_plan SET version=version+1,updated_at=now() WHERE id=:id")
        .param("id", id)
        .update();
  }
}
