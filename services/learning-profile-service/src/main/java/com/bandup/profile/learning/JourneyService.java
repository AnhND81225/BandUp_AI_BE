package com.bandup.profile.learning;

import com.bandup.profile.persistence.AdaptiveStore;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
final class JourneyService {
  private final AdaptiveStore store;

  JourneyService(AdaptiveStore store) {
    this.store = store;
  }

  record Activity(
      LocalDate today,
      int currentDays,
      int bestDays,
      int studyDays,
      List<LocalDate> recentDates,
      int previousStudyDays) {}

  Optional<Activity> activity(String owner) {
    return store
        .db
        .sql(
            "SELECT (now() AT TIME ZONE timezone)::date FROM learner_preference WHERE owner_id=:owner")
        .param("owner", owner)
        .query(LocalDate.class)
        .optional()
        .map(today -> {
          // Use the original local day, even after a profile timezone change.
          var dates =
              store
                  .db
                  .sql(
                      """
                      SELECT DISTINCT COALESCE((e.body->'context'->>'studyDate')::date,
                        ((e.body->'context'->>'submittedAt')::timestamptz AT TIME ZONE p.timezone)::date) AS day
                      FROM assessment_evidence e JOIN learner_preference p ON p.owner_id=e.owner_id
                      WHERE e.owner_id=:owner AND e.active ORDER BY day
                      """)
                  .param("owner", owner)
                  .query(LocalDate.class)
                  .list();
          return activity(today, dates);
        });
  }

  // Activity includes assisted practice. Only the independent evidence rules award mastery.
  static Activity activity(LocalDate today, List<LocalDate> sortedDays) {
    int run = 0, best = 0, total = 0, previous = 0;
    var recentStart = today.minusDays(6);
    var previousStart = recentStart.minusDays(7);
    LocalDate last = null;
    var recent = new ArrayList<LocalDate>();
    for (var day : sortedDays) {
      if (day == null || day.isAfter(today) || day.equals(last)) continue;
      run = day.minusDays(1).equals(last) ? run + 1 : 1;
      best = Math.max(best, run);
      total++;
      if (!day.isBefore(recentStart)) recent.add(day);
      else if (!day.isBefore(previousStart)) previous++;
      last = day;
    }
    int current = last != null && !last.isBefore(today.minusDays(1)) ? run : 0;
    return new Activity(today, current, best, total, recent, previous);
  }

  // Keep the first independently answered diagnostic per skill. A retake cannot
  // rewrite the starting point, but a superseding evaluation replaces its revision.
  List<Map<String, Object>> startingResults(String owner) {
    return store.rows(
        """
        WITH observations AS (
          SELECT e.attempt_id, e.body->'context'->>'submittedAt' AS submitted,
                 e.body->'context'->>'difficulty' AS difficulty,
                 e.body->'context'->>'contentType' AS kind,
                 CASE WHEN e.body->'context'->>'contentType'='DIAGNOSTIC' THEN q->>'skillId'
                      ELSE lower(e.body->'context'->>'contentType') END AS skill, count(*) AS questions,
                 count(*) FILTER (WHERE q->'answered'='true'::jsonb) AS answered,
                 count(*) FILTER (WHERE q->'answered'='true'::jsonb AND q->'correct'='true'::jsonb) AS correct
          FROM assessment_evidence e
          JOIN learner_preference p ON p.owner_id=e.owner_id
          CROSS JOIN LATERAL jsonb_array_elements(e.body->'feedback'->'coverage') AS q
          WHERE e.owner_id=:owner AND e.active
            AND e.body->>'measurement'='REVIEWED_OBJECTIVE'
            AND e.body->'context'->>'track'=p.exam_track
            AND e.body->'context'->>'contentType' IN ('DIAGNOSTIC','READING','LISTENING')
            AND e.body->'context'->>'mode'='INDEPENDENT'
            AND e.body->'context'->'assisted'='false'::jsonb
            AND q->'reviewed'='true'::jsonb AND q->>'skillId'<>''
          GROUP BY 1,2,3,4,5
        )
        SELECT DISTINCT ON (kind,skill) jsonb_build_object(
          'kind',kind,'skillId',skill,'difficulty',difficulty,'submittedAt',submitted,
          'questions',questions,'answered',answered,'correct',correct)::text
        FROM observations WHERE answered>0 ORDER BY kind,skill, submitted::timestamptz, attempt_id
        """,
        Map.of("owner", owner));
  }

  List<Map<String, Object>> coverage(String owner) {
    return store.rows(
        """
        WITH results AS (
          SELECT DISTINCT e.attempt_id,
            (SELECT count(*) FILTER (WHERE q->'correct'='false'::jsonb)
             FROM jsonb_array_elements(e.body->'feedback'->'coverage') q
             WHERE q->'answered'='true'::jsonb AND q->'reviewed'='true'::jsonb
             HAVING count(*)>0 AND count(*)=count(*) FILTER (WHERE jsonb_typeof(q->'correct')='boolean')) AS misses,
            (SELECT min((q->>'reviewAfterDays')::int)
               FROM jsonb_array_elements(e.body->'feedback'->'coverage') q
               WHERE q->'answered'='true'::jsonb AND q->'reviewed'='true'::jsonb) AS review_days,
            CASE WHEN e.body->'context'->>'contentType' IN ('READING','LISTENING')
                 THEN e.body->'context'->>'contentType'
                 WHEN e.body->'context'->>'contentType' IN ('WRITING_TASK_1','WRITING_TASK_2') THEN 'WRITING'
                 WHEN e.body->'context'->>'contentType' IN ('SPEAKING_AUDIO','SPEAKING_TEXT') THEN 'SPEAKING'
            END AS skill,
            (e.body->'context'->>'submittedAt')::timestamptz AS submitted,
            e.body->'context'->>'mode'='INDEPENDENT'
              AND e.body->'context'->'assisted'='false'::jsonb
              AND e.body->>'measurement'='REVIEWED_OBJECTIVE'
              AND EXISTS(SELECT FROM jsonb_array_elements(e.body->'feedback'->'coverage') q
                WHERE q->'answered'='true'::jsonb AND q->'reviewed'='true'::jsonb) AS objective
          FROM assessment_evidence e JOIN learner_preference p ON p.owner_id=e.owner_id
          WHERE e.owner_id=:owner AND e.active AND e.body->'context'->>'track'=p.exam_track
        )
        SELECT (jsonb_build_object('skill',skill,'attempts',count(DISTINCT attempt_id),
          'independent',count(DISTINCT attempt_id) FILTER (WHERE objective),
          'freshIndependent',count(DISTINCT attempt_id) FILTER (WHERE objective AND submitted + make_interval(days=>review_days)>now()),
          'lastActivity',max(submitted))::jsonb
          || jsonb_strip_nulls(jsonb_build_object('latestMisses',
            (array_agg(misses ORDER BY submitted DESC,attempt_id)
              FILTER (WHERE objective AND skill IN ('READING','LISTENING')))[1])))::text
        FROM results WHERE skill IS NOT NULL AND submitted IS NOT NULL GROUP BY skill ORDER BY skill
        """,
        Map.of("owner", owner));
  }

  record Phase(String stage, LocalDate start, LocalDate end, long minutes) {}

  record Roadmap(
      double targetBand,
      int dailyMinutes,
      LocalDate examDate,
      String dateStatus,
      String strategy,
      String focusSkill,
      List<Phase> phases) {}

  Optional<Roadmap> roadmap(String owner, boolean needsDiagnostic) {
    record Goal(
        LocalDate today,
        LocalDate since,
        LocalDate exam,
        int minutes,
        double target,
        boolean maintain,
        String track) {}
    return store
        .db
        .sql(
            """
            SELECT target_band,daily_minutes,exam_date,exam_track,official_score,
              (now() AT TIME ZONE timezone)::date AS today, (updated_at AT TIME ZONE timezone)::date AS since
            FROM learner_preference WHERE owner_id=:owner
            """)
        .param("owner", owner)
        .query((r, n) -> {
          double target = r.getDouble("target_band");
          var score = r.getBigDecimal("official_score");
          return new Goal(
              r.getObject("today", LocalDate.class),
              r.getObject("since", LocalDate.class),
              r.getObject("exam_date", LocalDate.class),
              r.getInt("daily_minutes"),
              target,
              score != null && score.doubleValue() >= target,
              r.getString("exam_track"));
        })
        .optional()
        .map(g ->
            schedule(
                g.today(),
                g.since(),
                g.exam(),
                g.minutes(),
                g.target(),
                g.maintain(),
                needsDiagnostic,
                focus(owner, g.track())));
  }

  String focus(String owner, String track) {
    return store
        .db
        .sql(
            """
            SELECT skill_id FROM skill_state
            WHERE owner_id=:owner AND split_part(comparison_key,'|',1)=:track
              AND (body->>'evidenceCount')::int>0
              AND (body->>'state'<>'MASTERED' OR (body->>'freshUntil')::timestamptz<=now())
            ORDER BY (body->>'freshUntil')::timestamptz<=now() DESC NULLS LAST,
              (body->>'correctOpportunities')::int < (body->>'totalOpportunities')::int DESC,
              (body->>'lastAssessedAt')::timestamptz,skill_id LIMIT 1
            """)
        .param("owner", owner)
        .param("track", track)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  // A suggested allocation of available study days, never a score or mastery threshold.
  static Roadmap schedule(
      LocalDate today,
      LocalDate since,
      LocalDate exam,
      int daily,
      double target,
      boolean maintain,
      boolean needsDiagnostic,
      String focus) {
    String status =
        exam == null
            ? "NOT_BOOKED"
            : exam.isBefore(today) ? "EXPIRED" : exam.equals(today) ? "TODAY" : "SCHEDULED";
    // Keep phase boundaries fixed between visits. Undated study runs in seven-day cycles.
    LocalDate start = since.isAfter(today) ? today : since;
    boolean weekly = exam == null || exam.isBefore(today);
    if (weekly) start = start.plusWeeks(ChronoUnit.WEEKS.between(start, today));
    long days = weekly ? 7 : ChronoUnit.DAYS.between(start, exam);
    long entry = needsDiagnostic && days > 0 ? 1 : 0;
    long remaining = days - entry;
    long timed = remaining < 3 ? 0 : Math.max(1, remaining / 5);
    long study = remaining - timed;
    long checks = study < 2 ? 0 : Math.max(1, study / (maintain ? 2 : 3));
    var phases = new ArrayList<Phase>();
    LocalDate cursor = start;
    var allocation = new LinkedHashMap<String, Long>();
    allocation.put("DIAGNOSTIC", entry);
    allocation.put("PRACTICE", study - checks);
    allocation.put("CHECK", checks);
    allocation.put("TIMED", timed);
    for (var part : allocation.entrySet()) {
      if (part.getValue() == 0) continue;
      var next = cursor.plusDays(part.getValue());
      if (next.isAfter(today)) {
        LocalDate from = cursor.isBefore(today) ? today : cursor;
        phases.add(
            new Phase(
                part.getKey(),
                from,
                next.minusDays(1),
                daily * ChronoUnit.DAYS.between(from, next)));
      }
      cursor = next;
    }
    return new Roadmap(target, daily, exam, status, maintain ? "MAINTAIN" : "BUILD", focus, phases);
  }
}
