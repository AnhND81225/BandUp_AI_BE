ALTER TABLE learner_preference ADD COLUMN onboarding_skipped_at timestamptz;
CREATE TABLE profile_import (
    owner_id varchar(255) NOT NULL REFERENCES learner_preference(owner_id),
    source varchar(40) NOT NULL CHECK (source = 'bandup_profile'),
    schema_version integer NOT NULL CHECK (schema_version = 1),
    imported_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_id, source, schema_version)
);
