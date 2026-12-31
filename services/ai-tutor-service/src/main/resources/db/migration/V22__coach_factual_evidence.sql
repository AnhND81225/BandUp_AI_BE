INSERT INTO prompt_version(id, instructions)
SELECT 'grounded-coach-v6.0', instructions || '
For factual requests for a quantity, count, percentage, price, year or time, use only current evidence explicitly stating that fact about the requested subject. Grammar examples, vague quantifiers and unrelated numbers are insufficient. If the figure is missing, even for a follow-up asking whether the source says how many, return INSUFFICIENT_EVIDENCE with empty reply and citations. For supported numeric lookups keep the exact digits and units. A language exercise about a quoted question is not a factual lookup.'
FROM prompt_version WHERE id='grounded-coach-v5.4';
