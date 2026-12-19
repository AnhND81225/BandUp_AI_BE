ALTER TABLE srs_review_log DROP CONSTRAINT srs_review_log_rating_check;
ALTER TABLE srs_review_log ADD CONSTRAINT srs_review_log_rating_check
 CHECK (rating IN ('AGAIN','HARD','GOOD','EASY'));

CREATE TABLE study_clock (
 owner_id varchar(255) PRIMARY KEY REFERENCES learner_preference(owner_id) ON DELETE CASCADE,
 pulse_id uuid NOT NULL,
 observed_at timestamptz NOT NULL
);
CREATE TABLE study_time_day (
 owner_id varchar(255) REFERENCES learner_preference(owner_id) ON DELETE CASCADE,
 study_date date NOT NULL,
 active_ms bigint NOT NULL CHECK (active_ms > 0),
 PRIMARY KEY(owner_id,study_date)
);
CREATE TRIGGER privacy_guard_study_clock BEFORE INSERT OR UPDATE ON study_clock
 FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_study_time BEFORE INSERT OR UPDATE ON study_time_day
 FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');

-- The offline eraser suppresses FK triggers while removing preferences.
CREATE OR REPLACE FUNCTION erase_privacy_subject(p_request uuid,p_owner text) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE receipt jsonb;
BEGIN
 receipt=erase_privacy_subject_v6(p_request,p_owner);
 DELETE FROM vocabulary_card WHERE owner_id=p_owner;
 DELETE FROM study_clock WHERE owner_id=p_owner;
 DELETE FROM study_time_day WHERE owner_id=p_owner;
 RETURN receipt;
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;
