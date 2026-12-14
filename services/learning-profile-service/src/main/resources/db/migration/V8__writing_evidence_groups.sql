-- Original finding rows are append-only. Resolve legacy links only after the
-- owner's matching rubric group exists, never across skills or accounts.
ALTER TABLE mistake ADD COLUMN writing_groups_ready boolean NOT NULL DEFAULT false;

CREATE VIEW grouped_mistake_evidence AS
SELECT COALESCE(target.id,f.mistake_id) AS mistake_id,
       f.evaluation_id, f.finding_id, f.body
FROM mistake_evidence f
JOIN mistake original ON original.id=f.mistake_id
JOIN assessment_evidence e ON e.evaluation_id=f.evaluation_id AND e.owner_id=original.owner_id
LEFT JOIN mistake target ON original.writing_groups_ready AND original.pattern_key='unclassified'
 AND original.skill_id IN ('writing.task1','writing.task2')
 AND e.body->>'measurement'='PROVISIONAL_AI'
 AND f.body->>'skillId'=original.skill_id AND f.body->>'patternKey' IS NULL
 AND f.body->>'criterion' IN ('TASK_RESPONSE','TASK_ACHIEVEMENT','COHERENCE_COHESION',
                              'LEXICAL_RESOURCE','GRAMMATICAL_RANGE_ACCURACY')
 AND target.owner_id=original.owner_id AND target.skill_id=original.skill_id
 AND target.pattern_key=lower(f.body->>'criterion');
