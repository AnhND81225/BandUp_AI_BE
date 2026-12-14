package com.bandup.profile.learning;

import com.bandup.profile.persistence.AdaptiveStore;
import java.util.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Reindex legacy writing findings from saved evidence without replaying assessment events. */
@Component
class WritingPatternRepair {
  private final AdaptiveStore store;
  private final ProfileProjection projection;

  WritingPatternRepair(AdaptiveStore store, ProfileProjection projection) {
    this.store = store;
    this.projection = projection;
  }

  @EventListener(ApplicationReadyEvent.class)
  void repair() {
    var owners =
        store
            .db
            .sql(
                """
                SELECT DISTINCT owner_id FROM mistake
                WHERE pattern_key='unclassified' AND NOT writing_groups_ready AND state<>'WITHDRAWN'
                AND skill_id IN ('writing.task1','writing.task2')
                """)
            .query(String.class)
            .list();
    for (String owner : owners) store.tx.executeWithoutResult(tx -> repairOwner(owner));
  }

  private void repairOwner(String owner) {
    store.lock(owner);
    var rows =
        store
            .db
            .sql(
                """
                SELECT m.id, m.skill_id, f.evaluation_id, f.finding_id, f.body::text
                FROM mistake m JOIN mistake_evidence f ON f.mistake_id=m.id
                JOIN assessment_evidence e ON e.evaluation_id=f.evaluation_id AND e.owner_id=m.owner_id
                WHERE m.owner_id=:owner AND m.pattern_key='unclassified' AND NOT m.writing_groups_ready
                AND m.state<>'WITHDRAWN' AND f.body->>'skillId'=m.skill_id
                AND f.body->>'patternKey' IS NULL AND m.skill_id IN ('writing.task1','writing.task2') AND e.active
                AND e.body->>'measurement'='PROVISIONAL_AI'
                """)
            .param("owner", owner)
            .query((rs, n) ->
                new LegacyFinding(
                    rs.getObject(1, UUID.class),
                    rs.getString(2),
                    rs.getObject(3, UUID.class),
                    rs.getObject(4, UUID.class),
                    AdaptiveRules.pattern(store.json.readTree(rs.getString(5)))))
            .list();
    var changed = new HashSet<UUID>();
    for (var row : rows) {
      if (row.pattern.equals("unclassified")) continue;
      UUID target = projection.mistakeId(owner, row.skill, row.pattern);
      // A correction belongs to its exact finding, not every finding in the old bucket.
      store
          .db
          .sql(
              """
              UPDATE transfer_request t SET mistake_id=:target FROM correction_evidence c
              WHERE t.owner_id=:owner AND t.mistake_id=:source AND c.owner_id=t.owner_id
              AND c.check_id=t.check_id AND c.body->>'assessmentId'=:evaluation
              AND c.body->>'findingId'=:finding
              AND NOT EXISTS (SELECT 1 FROM transfer_request existing WHERE existing.owner_id=t.owner_id
                AND existing.mistake_id=:target AND existing.source_attempt_id=t.source_attempt_id)
              """)
          .param("target", target)
          .param("source", row.source)
          .param("owner", owner)
          .param("evaluation", row.evaluation.toString())
          .param("finding", row.finding.toString())
          .update();
      changed.add(row.source);
      changed.add(target);
    }
    if (changed.isEmpty()) return;
    store
        .db
        .sql(
            """
            UPDATE mistake m SET writing_groups_ready=(pattern_key='unclassified'), repairing_at=(SELECT max(t.created_at) FROM transfer_request t
              WHERE t.owner_id=m.owner_id AND t.mistake_id=m.id)
            WHERE m.owner_id=:owner AND m.id IN (:ids)
            """)
        .param("owner", owner)
        .param("ids", changed)
        .update();
    projection.recompute(owner, changed);
    store
        .db
        .sql(
            "UPDATE projection_checkpoint SET revision=revision+1, as_of=now() WHERE owner_id=:owner")
        .param("owner", owner)
        .update();
  }

  private record LegacyFinding(
      UUID source, String skill, UUID evaluation, UUID finding, String pattern) {}
}
