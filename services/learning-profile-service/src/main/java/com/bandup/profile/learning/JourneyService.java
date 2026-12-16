package com.bandup.profile.learning;

import com.bandup.profile.persistence.AdaptiveStore;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
final class JourneyService {
  private final AdaptiveStore store;

  JourneyService(AdaptiveStore store) {
    this.store = store;
  }

  // Keep the first independently answered diagnostic per skill. A retake cannot
  // rewrite the starting point, but a superseding evaluation replaces its revision.
  List<Map<String, Object>> baseline(String owner) {
    return store.rows(
        """
        WITH observations AS (
          SELECT e.attempt_id, e.body->'context'->>'submittedAt' AS submitted,
                 e.body->'context'->>'difficulty' AS difficulty,
                 q->>'skillId' AS skill, count(*) AS questions,
                 count(*) FILTER (WHERE q->'answered'='true'::jsonb) AS answered,
                 count(*) FILTER (WHERE q->'answered'='true'::jsonb AND q->'correct'='true'::jsonb) AS correct
          FROM assessment_evidence e
          JOIN learner_preference p ON p.owner_id=e.owner_id
          CROSS JOIN LATERAL jsonb_array_elements(e.body->'feedback'->'coverage') AS q
          WHERE e.owner_id=:owner AND e.active
            AND e.body->>'measurement'='REVIEWED_OBJECTIVE'
            AND e.body->'context'->>'track'=p.exam_track
            AND e.body->'context'->>'contentType'='DIAGNOSTIC'
            AND e.body->'context'->>'mode'='INDEPENDENT'
            AND e.body->'context'->'assisted'='false'::jsonb
            AND q->'reviewed'='true'::jsonb AND q->>'skillId'<>''
          GROUP BY 1,2,3,4
        )
        SELECT DISTINCT ON (skill) jsonb_build_object(
          'skillId',skill,'difficulty',difficulty,'submittedAt',submitted,
          'questions',questions,'answered',answered,'correct',correct)::text
        FROM observations WHERE answered>0 ORDER BY skill, submitted::timestamptz, attempt_id
        """,
        Map.of("owner", owner));
  }
}
