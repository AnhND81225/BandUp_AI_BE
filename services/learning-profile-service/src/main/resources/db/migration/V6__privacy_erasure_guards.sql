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
CREATE TRIGGER privacy_guard_learner_preference BEFORE INSERT OR UPDATE ON learner_preference FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_profile_import BEFORE INSERT OR UPDATE ON profile_import FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_assessment_evidence BEFORE INSERT OR UPDATE ON assessment_evidence FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_mistake BEFORE INSERT OR UPDATE ON mistake FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_skill_state BEFORE INSERT OR UPDATE ON skill_state FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_projection_checkpoint BEFORE INSERT OR UPDATE ON projection_checkpoint FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_transfer_request BEFORE INSERT OR UPDATE ON transfer_request FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_learning_plan BEFORE INSERT OR UPDATE ON learning_plan FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_adaptive_command BEFORE INSERT OR UPDATE ON adaptive_command FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_skill_achievement BEFORE INSERT OR UPDATE ON skill_achievement FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_correction_evidence BEFORE INSERT OR UPDATE ON correction_evidence FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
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

 IF EXISTS(SELECT FROM plan_task t JOIN learning_plan p ON p.id=t.plan_id JOIN assessment_evidence e ON e.evaluation_id=t.completed_evaluation_id WHERE e.owner_id=p_owner AND p.owner_id<>p_owner)
 OR EXISTS(SELECT FROM mistake_evidence m JOIN mistake p ON p.id=m.mistake_id JOIN assessment_evidence e ON e.evaluation_id=m.evaluation_id WHERE (p.owner_id=p_owner OR e.owner_id=p_owner) AND p.owner_id<>e.owner_id)
 OR EXISTS(SELECT FROM transfer_request t JOIN mistake m ON m.id=t.mistake_id WHERE m.owner_id=p_owner AND t.owner_id<>p_owner)
 THEN RAISE EXCEPTION 'Privacy relationship review required' USING ERRCODE='23514'; END IF;
 DELETE FROM plan_task WHERE plan_id IN(SELECT id FROM learning_plan WHERE owner_id=p_owner);
 DELETE FROM learning_plan WHERE owner_id=p_owner;
 DELETE FROM transfer_request WHERE owner_id=p_owner;
 DELETE FROM mistake_transition WHERE mistake_id IN(SELECT id FROM mistake WHERE owner_id=p_owner);
 DELETE FROM mistake_evidence WHERE mistake_id IN(SELECT id FROM mistake WHERE owner_id=p_owner);
 DELETE FROM mistake WHERE owner_id=p_owner;
 DELETE FROM assessment_evidence WHERE owner_id=p_owner;
 DELETE FROM skill_state WHERE owner_id=p_owner;
 DELETE FROM skill_achievement WHERE owner_id=p_owner;
 DELETE FROM correction_evidence WHERE owner_id=p_owner;
 DELETE FROM projection_checkpoint WHERE owner_id=p_owner;
 DELETE FROM adaptive_command WHERE owner_id=p_owner;
 DELETE FROM profile_import WHERE owner_id=p_owner;
 DELETE FROM learner_preference WHERE owner_id=p_owner;
 DELETE FROM privacy_command WHERE actor_id=p_owner;
 UPDATE processed_events SET owner_id='erased:'||p_hash WHERE owner_id=p_owner;
 UPDATE privacy_request SET export_until=NULL,export_lease_id=NULL WHERE owner_id=p_owner;
 PERFORM set_config('session_replication_role',previous_role,true);
 RETURN jsonb_build_object('state','ERASED','retention','Minimal anti-replay, security/financial audit and retained copies remain under explicit review');
EXCEPTION WHEN OTHERS THEN
 IF previous_role IS NOT NULL THEN PERFORM set_config('session_replication_role',previous_role,true); END IF;
 RAISE;
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;
