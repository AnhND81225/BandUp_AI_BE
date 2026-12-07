-- Explicit operator-only offline erasure. Application roles cannot invoke this maintenance function.
-- Old immutable evidence triggers remain untouched. Bypass is transaction-local, superuser-only,
-- and used only while the coordinator verifies approved request + disabled identity + quiesced writers.
CREATE TABLE privacy_tombstone(owner_hash char(64) PRIMARY KEY,request_id uuid NOT NULL,created_at timestamptz NOT NULL DEFAULT now());
CREATE FUNCTION block_erased_subject() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE subject text;
BEGIN
 subject=to_jsonb(NEW)->>TG_ARGV[0];
 IF EXISTS(SELECT FROM privacy_tombstone WHERE owner_hash=encode(sha256(convert_to(subject,'UTF8')),'hex')) THEN
  RAISE EXCEPTION 'Account data access is unavailable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER privacy_guard_practice_session BEFORE INSERT OR UPDATE ON practice_session FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_attempt BEFORE INSERT OR UPDATE ON attempt FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_idempotency_record BEFORE INSERT OR UPDATE ON idempotency_record FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_session_step_attempt BEFORE INSERT OR UPDATE ON session_step_attempt FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_speaking_text_session BEFORE INSERT OR UPDATE ON speaking_text_session FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_practice_ai_command BEFORE INSERT OR UPDATE ON practice_ai_command FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE FUNCTION erase_privacy_subject(p_request uuid,p_owner text) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE p_hash text;previous_role text;
BEGIN
 IF NOT (SELECT rolsuper FROM pg_roles WHERE rolname=session_user) THEN RAISE EXCEPTION 'Cluster operator required' USING ERRCODE='42501'; END IF;
 IF p_owner IS NULL OR length(p_owner)=0 OR length(p_owner)>255 THEN RAISE EXCEPTION 'Invalid subject' USING ERRCODE='22023'; END IF;
 p_hash=encode(sha256(convert_to(p_owner,'UTF8')),'hex');
 PERFORM pg_advisory_xact_lock(hashtextextended(p_hash,19));
 IF EXISTS(SELECT FROM privacy_tombstone WHERE owner_hash=p_hash AND request_id<>p_request) THEN RAISE EXCEPTION 'Use original privacy receipt' USING ERRCODE='23514'; END IF;
 INSERT INTO privacy_tombstone(owner_hash,request_id) VALUES(p_hash,p_request) ON CONFLICT DO NOTHING;
 previous_role=current_setting('session_replication_role');
 PERFORM set_config('session_replication_role','replica',true);

 IF EXISTS(SELECT FROM attempt a JOIN attempt p ON p.id=a.previous_attempt_id WHERE p.owner_id=p_owner AND a.owner_id<>p_owner)
 OR EXISTS(SELECT FROM attempt a JOIN practice_session s ON s.id=a.session_id WHERE s.owner_id=p_owner AND a.owner_id<>p_owner)
 OR EXISTS(SELECT FROM session_step_attempt c JOIN attempt a ON a.id=c.attempt_id WHERE a.owner_id=p_owner AND c.owner_id<>p_owner)
 OR EXISTS(SELECT FROM speaking_text_session t JOIN attempt a ON a.id=t.context_attempt_id WHERE a.owner_id=p_owner AND t.owner_id<>p_owner) OR EXISTS(SELECT FROM diagnostic_attempt d JOIN attempt a ON a.id=d.attempt_id JOIN attempt w ON w.id=d.writing_attempt_id WHERE w.owner_id=p_owner AND a.owner_id<>p_owner)
 THEN RAISE EXCEPTION 'Privacy relationship review required' USING ERRCODE='23514'; END IF;
 DELETE FROM diagnostic_answer WHERE attempt_id IN(SELECT id FROM attempt WHERE owner_id=p_owner);
 DELETE FROM diagnostic_attempt WHERE attempt_id IN(SELECT id FROM attempt WHERE owner_id=p_owner);
 DELETE FROM session_step_attempt WHERE owner_id=p_owner;
 DELETE FROM speaking_text_session WHERE owner_id=p_owner;
 DELETE FROM practice_ai_command WHERE owner_id=p_owner;
 DELETE FROM idempotency_record WHERE owner_id=p_owner;
 DELETE FROM outbox_event WHERE aggregate_id IN(SELECT id FROM attempt WHERE owner_id=p_owner);
 DELETE FROM response WHERE attempt_id IN(SELECT id FROM attempt WHERE owner_id=p_owner);
 DELETE FROM attempt WHERE owner_id=p_owner;
 DELETE FROM practice_session WHERE owner_id=p_owner;
 PERFORM set_config('session_replication_role',previous_role,true);
 RETURN jsonb_build_object('state','ERASED','retention','Minimal anti-replay, security/financial audit and retained copies remain under explicit review');
EXCEPTION WHEN OTHERS THEN
 IF previous_role IS NOT NULL THEN PERFORM set_config('session_replication_role',previous_role,true); END IF;
 RAISE;
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;
