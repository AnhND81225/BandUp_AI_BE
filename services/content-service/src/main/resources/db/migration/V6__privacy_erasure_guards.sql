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
-- Shared provenance remains readable for legal review; no new record may attribute an erased actor.
CREATE TRIGGER privacy_new_content_author BEFORE INSERT ON content_version FOR EACH ROW EXECUTE FUNCTION block_erased_subject('author_id');
CREATE TRIGGER privacy_new_knowledge_author BEFORE INSERT ON knowledge_document_version FOR EACH ROW EXECUTE FUNCTION block_erased_subject('author_id');
CREATE TRIGGER privacy_new_source_actor BEFORE INSERT ON source FOR EACH ROW EXECUTE FUNCTION block_erased_subject('created_by');
CREATE TRIGGER privacy_new_generation_actor BEFORE INSERT ON knowledge_generation_job FOR EACH ROW EXECUTE FUNCTION block_erased_subject('actor_id');
CREATE TRIGGER privacy_new_import_actor BEFORE INSERT ON knowledge_import FOR EACH ROW EXECUTE FUNCTION block_erased_subject('actor_id');
CREATE TRIGGER privacy_new_command_actor BEFORE INSERT ON content_command FOR EACH ROW EXECUTE FUNCTION block_erased_subject('actor_id');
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

 IF EXISTS(SELECT FROM content_version WHERE author_id=p_owner OR reviewer_id=p_owner)
 OR EXISTS(SELECT FROM knowledge_document_version WHERE author_id=p_owner OR reviewer_id=p_owner)
 OR EXISTS(SELECT FROM source WHERE created_by=p_owner)
 OR EXISTS(SELECT FROM review WHERE reviewer_id=p_owner)
 OR EXISTS(SELECT FROM content_audit WHERE actor_id=p_owner)
 OR EXISTS(SELECT FROM knowledge_import WHERE actor_id=p_owner)
 OR EXISTS(SELECT FROM rag_report WHERE actor_id=p_owner OR reviewer_id=p_owner)
 OR EXISTS(SELECT FROM knowledge_generation_job WHERE actor_id=p_owner OR reviewer_id=p_owner)
 OR EXISTS(SELECT FROM content_command WHERE actor_id=p_owner)
 THEN
  PERFORM set_config('session_replication_role',previous_role,true);
  RETURN jsonb_build_object('state','REVIEW_REQUIRED','retention','Licensed shared content/provenance requires an independent controlled review');
 END IF;
 PERFORM set_config('session_replication_role',previous_role,true);
 RETURN jsonb_build_object('state','ERASED','retention','Minimal anti-replay, security/financial audit and retained copies remain under explicit review');
EXCEPTION WHEN OTHERS THEN
 IF previous_role IS NOT NULL THEN PERFORM set_config('session_replication_role',previous_role,true); END IF;
 RAISE;
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;
