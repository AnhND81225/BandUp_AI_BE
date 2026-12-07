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
CREATE TRIGGER privacy_guard_ai_job BEFORE INSERT OR UPDATE ON ai_job FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_coach_thread BEFORE INSERT OR UPDATE ON coach_thread FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_ai_command BEFORE INSERT OR UPDATE ON ai_command FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_ai_quota_reservation BEFORE INSERT OR UPDATE ON ai_quota_reservation FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_ai_call_usage BEFORE INSERT OR UPDATE ON ai_call_usage FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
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

 IF EXISTS(SELECT FROM ai_job j JOIN coach_thread t ON t.id=j.thread_id WHERE t.owner_id=p_owner AND j.owner_id<>p_owner)
 OR EXISTS(SELECT FROM coach_message m JOIN coach_thread t ON t.id=m.thread_id JOIN ai_job j ON j.id=m.job_id WHERE (t.owner_id=p_owner OR j.owner_id=p_owner) AND t.owner_id<>j.owner_id)
 THEN RAISE EXCEPTION 'Privacy relationship review required' USING ERRCODE='23514'; END IF;
 DELETE FROM coach_message WHERE thread_id IN(SELECT id FROM coach_thread WHERE owner_id=p_owner) OR job_id IN(SELECT id FROM ai_job WHERE owner_id=p_owner);
 DELETE FROM coach_thread WHERE owner_id=p_owner;
 DELETE FROM embedding_call WHERE call_id IN(SELECT id FROM ai_quota_reservation WHERE owner_id=p_owner);
 DELETE FROM ai_job WHERE owner_id=p_owner;
 DELETE FROM ai_command WHERE owner_id=p_owner;
 -- Financial/unknown-outcome receipts remain available to authorized reconciliation, with pseudonymous owner.
 UPDATE ai_call_usage SET owner_id='erased:'||p_hash WHERE owner_id=p_owner;
 UPDATE ai_quota_reservation SET owner_id='erased:'||p_hash WHERE owner_id=p_owner;
 DELETE FROM ai_quota_policy WHERE scope='USER' AND scope_key=p_owner;
 PERFORM set_config('session_replication_role',previous_role,true);
 RETURN jsonb_build_object('state','ERASED','retention','Minimal anti-replay, security/financial audit and retained copies remain under explicit review');
EXCEPTION WHEN OTHERS THEN
 IF previous_role IS NOT NULL THEN PERFORM set_config('session_replication_role',previous_role,true); END IF;
 RAISE;
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;
