ALTER TABLE vocabulary_card
 ALTER COLUMN evaluation_id DROP NOT NULL,
 ALTER COLUMN content_version_id DROP NOT NULL,
 ADD COLUMN origin text NOT NULL DEFAULT 'REVIEWED_READING',
 ADD COLUMN topic varchar(80),
 ADD COLUMN ipa varchar(100),
 ADD COLUMN collocation varchar(160),
 ADD CONSTRAINT vocabulary_provenance CHECK (
 (origin='REVIEWED_READING' AND evaluation_id IS NOT NULL AND content_version_id IS NOT NULL)
 OR (origin IN ('READING','LISTENING','SPEAKING','WRITING') AND evaluation_id IS NULL AND content_version_id IS NULL)
 );

-- Keep personal notes independent of the rights lifecycle of reviewed material.
DROP INDEX vocabulary_active_sense;
CREATE UNIQUE INDEX vocabulary_active_sense ON vocabulary_card(owner_id,lemma,sense,language)
 WHERE retired_at IS NULL AND content_version_id IS NOT NULL;
CREATE UNIQUE INDEX vocabulary_note_sense ON vocabulary_card(owner_id,lemma,sense,language)
 WHERE retired_at IS NULL AND content_version_id IS NULL;
