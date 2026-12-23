package com.bandup.profile.learning;

import static com.bandup.profile.persistence.AdaptiveStore.error;

import com.bandup.profile.persistence.AdaptiveStore;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class StudyTime {
  private final AdaptiveStore store;

  StudyTime(AdaptiveStore store) {
    this.store = store;
  }

  private record ClockState(UUID token, Instant last, Instant now, ZoneId zone) {}

  @Transactional
  public UUID pulse(String owner, Map<String, Object> input) {
    UUID previous = null;
    if (!input.isEmpty()) {
      if (input.size() != 1
          || !(input.get("previous") instanceof String id)
          || !id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
        throw error(422, "VALIDATION_FAILED", "Provide only the previous study pulse.");
      previous = UUID.fromString(id);
    }
    store.lock(owner);
    var state =
        store
            .db
            .sql(
                """
                SELECT c.pulse_id,c.observed_at,clock_timestamp() AS observed,p.timezone
                FROM learner_preference p LEFT JOIN study_clock c USING(owner_id)
                WHERE p.owner_id=:owner
                """)
            .param("owner", owner)
            .query((r, n) ->
                new ClockState(
                    r.getObject("pulse_id", UUID.class),
                    r.getTimestamp("observed_at") == null
                        ? null
                        : r.getTimestamp("observed_at").toInstant(),
                    r.getTimestamp("observed").toInstant(),
                    ZoneId.of(r.getString("timezone"))))
            .single();
    if (previous != null) {
      if (!previous.equals(state.token()))
        throw error(409, "PROFILE_VERSION_CONFLICT", "Start a new study interval.");
      for (var part : split(state.last(), state.now(), state.zone()).entrySet()) {
        store
            .db
            .sql(
                """
                INSERT INTO study_time_day(owner_id,study_date,active_ms) VALUES(:owner,:day,:ms)
                ON CONFLICT(owner_id,study_date) DO UPDATE SET active_ms=study_time_day.active_ms+excluded.active_ms
                """)
            .param("owner", owner)
            .param("day", part.getKey())
            .param("ms", part.getValue())
            .update();
      }
    }
    UUID next = UUID.randomUUID();
    store
        .db
        .sql(
            """
            INSERT INTO study_clock(owner_id,pulse_id,observed_at) VALUES(:owner,:id,:now)
            ON CONFLICT(owner_id) DO UPDATE SET pulse_id=excluded.pulse_id, observed_at=excluded.observed_at
            """)
        .param("owner", owner)
        .param("id", next)
        .param("now", state.now().atOffset(ZoneOffset.UTC))
        .update();
    return next;
  }

  static Map<LocalDate, Long> split(Instant start, Instant end, ZoneId zone) {
    var parts = new LinkedHashMap<LocalDate, Long>();
    if (end.isAfter(start.plusSeconds(20))) return parts;
    while (start.isBefore(end)) {
      var day = start.atZone(zone).toLocalDate();
      var boundary = day.plusDays(1).atStartOfDay(zone).toInstant();
      var until = end.isBefore(boundary) ? end : boundary;
      long ms = until.toEpochMilli() - start.toEpochMilli();
      if (ms > 0) parts.put(day, ms);
      start = until;
    }
    return parts;
  }

  record Day(LocalDate studyDate, long seconds) {}

  List<Day> history(String owner, LocalDate today, int days) {
    return store
        .db
        .sql(
            """
            SELECT :today::date-i AS day,coalesce(t.active_ms,0)/1000 AS seconds
            FROM generate_series(:offsetDays,0,-1) i LEFT JOIN study_time_day t
              ON t.owner_id=:owner AND t.study_date=:today::date-i ORDER BY day
            """)
        .param("owner", owner)
        .param("today", today)
        .param("offsetDays", days - 1)
        .query((r, n) -> new Day(r.getObject("day", LocalDate.class), r.getLong("seconds")))
        .list();
  }
}
