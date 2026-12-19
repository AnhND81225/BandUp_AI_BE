ALTER TABLE learner_preference ADD COLUMN preferred_language text
  CHECK (preferred_language IN ('en', 'vi'));
