ALTER TABLE vocabulary_card
 ADD COLUMN due_at timestamptz NOT NULL DEFAULT now(),
 ADD COLUMN revision bigint NOT NULL DEFAULT 0,
 ADD COLUMN repetitions integer NOT NULL DEFAULT 0,
 ADD COLUMN ease_hundredths integer NOT NULL DEFAULT 250,
 ADD COLUMN interval_days integer NOT NULL DEFAULT 0,
 ADD COLUMN retired_at timestamptz;
CREATE INDEX vocabulary_due ON vocabulary_card(owner_id,due_at,id) WHERE retired_at IS NULL;
CREATE TABLE srs_review_log (
 card_id uuid NOT NULL REFERENCES vocabulary_card(id) ON DELETE CASCADE,
 revision bigint NOT NULL,
 rating text NOT NULL CHECK(rating IN ('AGAIN','GOOD','EASY')),
 scheduler text NOT NULL,
 reviewed_at timestamptz NOT NULL,
 interval_days integer NOT NULL CHECK(interval_days > 0),
 next_review_at timestamptz NOT NULL,
 PRIMARY KEY(card_id,revision)
);

-- Keep previous contexts and review logs when a replacement source is approved.
CREATE UNIQUE INDEX vocabulary_active_sense ON vocabulary_card(owner_id,lemma,sense,language)
 WHERE retired_at IS NULL;
ALTER TABLE vocabulary_card DROP CONSTRAINT vocabulary_card_owner_id_lemma_sense_language_key;
