CREATE TABLE exam_simulation(
 id uuid PRIMARY KEY REFERENCES practice_session(id),owner_id varchar(255) NOT NULL,
 blueprint_id uuid NOT NULL,title text NOT NULL,track text NOT NULL,
 started_at timestamptz NOT NULL,expires_at timestamptz NOT NULL,finished_at timestamptz,
 state text NOT NULL CHECK(state IN ('ACTIVE','SUBMITTED','EXPIRED')),
 start_key uuid NOT NULL, UNIQUE(owner_id,start_key), CHECK (expires_at>started_at)
);
CREATE UNIQUE INDEX one_active_exam ON exam_simulation(owner_id) WHERE state='ACTIVE';
CREATE INDEX exam_expiry ON exam_simulation(expires_at) WHERE state='ACTIVE';
CREATE TABLE exam_section_attempt(
 exam_id uuid REFERENCES exam_simulation(id) ON DELETE CASCADE,position int CHECK(position IN(1,2)),
 snapshot jsonb NOT NULL,answers jsonb NOT NULL DEFAULT '{}',revision bigint NOT NULL DEFAULT 0,
 locked_at timestamptz,attempt_id uuid NOT NULL UNIQUE,submit_key uuid,
 PRIMARY KEY(exam_id,position), UNIQUE(exam_id,submit_key)
);
CREATE FUNCTION lock_exam_section() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.locked_at IS NOT NULL OR (OLD.exam_id,OLD.position,OLD.snapshot,OLD.attempt_id)
 IS DISTINCT FROM (NEW.exam_id,NEW.position,NEW.snapshot,NEW.attempt_id) THEN
 RAISE EXCEPTION 'Immutable exam section' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER preserve_exam_section BEFORE UPDATE ON exam_section_attempt FOR EACH ROW EXECUTE FUNCTION lock_exam_section();
CREATE TRIGGER privacy_guard_exam BEFORE INSERT OR UPDATE ON exam_simulation FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
ALTER FUNCTION erase_privacy_subject(uuid,text) RENAME TO erase_privacy_subject_before_exam;
CREATE FUNCTION erase_privacy_subject(p_request uuid,p_owner text) RETURNS jsonb LANGUAGE plpgsql AS $$
BEGIN
 IF NOT (SELECT rolsuper FROM pg_roles WHERE rolname=session_user) THEN RAISE EXCEPTION 'Cluster operator required' USING ERRCODE='42501'; END IF;
 DELETE FROM exam_simulation WHERE owner_id=p_owner;
 RETURN erase_privacy_subject_before_exam(p_request,p_owner);
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;
