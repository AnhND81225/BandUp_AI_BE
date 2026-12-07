package com.bandup.assessment.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Aggregate operational state only. Never tag metrics with owners, resource IDs or error text. */
@Component
@Profile("ops")
class OperationalMetrics {
  private static final Map<String, String> QUEUES =
      Map.of("assessment", "assessment_job", "assessment_outbox", "outbox_event");
  private static final List<String> STATES =
      List.of(
          "PENDING",
          "QUEUED",
          "RUNNING",
          "BUILDING",
          "READY",
          "ACTIVE",
          "COMPLETED",
          "DELIVERED",
          "FAILED",
          "REVIEW_NEEDED",
          "CANCELLED",
          "CANCEL_REQUESTED",
          "APPROVED",
          "REJECTED",
          "OTHER");

  private record Value(long count, double age) {}

  private final JdbcClient db;
  private volatile Map<String, Value> snapshot;
  private volatile double rejected = Double.NaN;
  private volatile Instant lastGood = Instant.EPOCH;

  OperationalMetrics(JdbcClient db, MeterRegistry registry) {
    this.db = db;
    Gauge.builder("bandup_operational_snapshot_up", this, m -> m.snapshot == null ? 0 : 1)
        .register(registry);
    Gauge.builder(
            "bandup_operational_snapshot_age_seconds",
            this,
            m -> Math.max(0, Instant.now().getEpochSecond() - m.lastGood.getEpochSecond()))
        .register(registry);
    Gauge.builder("bandup_rejected_events", this, m -> m.rejected).register(registry);
    QUEUES
        .keySet()
        .forEach(queue ->
            STATES.forEach(state -> {
              Gauge.builder("bandup_queue_items", this, m -> m.value(queue, state, false))
                  .tags("queue", queue, "state", state)
                  .register(registry);
              Gauge.builder("bandup_queue_oldest_seconds", this, m -> m.value(queue, state, true))
                  .tags("queue", queue, "state", state)
                  .register(registry);
            }));
  }

  private double value(String queue, String state, boolean age) {
    var current = snapshot;
    if (current == null) return Double.NaN;
    var value = current.getOrDefault(queue + ":" + state, new Value(0, 0));
    return age ? value.age() : value.count();
  }

  @Scheduled(initialDelay = 5000, fixedDelay = 15000)
  void refresh() {
    try {
      var values = new HashMap<String, Value>();
      // Tables come exclusively from the constant allowlist; no HTTP/tool parameter becomes SQL.
      QUEUES.forEach((queue, table) ->
          db.sql(
                  "SELECT state,count(*) n,GREATEST(0,EXTRACT(EPOCH FROM now()-min(created_at))) age FROM "
                      + table
                      + " GROUP BY state")
              .query((r, n) ->
                  Map.entry(r.getString("state"), new Value(r.getLong("n"), r.getDouble("age"))))
              .list()
              .forEach(row -> {
                String state = STATES.contains(row.getKey()) ? row.getKey() : "OTHER";
                values.merge(
                    queue + ":" + state,
                    row.getValue(),
                    (a, b) -> new Value(a.count() + b.count(), Math.max(a.age(), b.age())));
              }));
      rejected = db.sql("SELECT count(*) FROM rejected_events").query(Long.class).single();
      lastGood = Instant.now();
      snapshot = Map.copyOf(values);
    } catch (org.springframework.dao.DataAccessException error) {
      rejected = Double.NaN;
      snapshot = null; // Missing telemetry is not an empty/healthy queue; alert on snapshot_up.
    }
  }
}
