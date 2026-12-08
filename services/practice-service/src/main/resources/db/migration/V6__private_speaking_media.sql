CREATE TABLE voice_session (
 id uuid PRIMARY KEY, owner_id varchar(255) NOT NULL, context_attempt_id uuid,
 cue jsonb NOT NULL, state varchar(20) NOT NULL DEFAULT 'OPEN' CHECK(state IN ('OPEN','COMPLETED','DELETED')),
 version bigint NOT NULL DEFAULT 0, created_at timestamptz NOT NULL DEFAULT now(), completed_at timestamptz,
 UNIQUE(id,owner_id)
);
CREATE INDEX owned_voice_sessions ON voice_session(owner_id,created_at DESC);
CREATE TABLE media_upload (
 id uuid PRIMARY KEY, owner_id varchar(255) NOT NULL, session_id uuid NOT NULL,
 object_key varchar(200) NOT NULL UNIQUE, bytes integer NOT NULL CHECK(bytes BETWEEN 44 AND 15728640),
 sha256 char(64) NOT NULL, duration_seconds numeric(12,4), consent_version varchar(60) NOT NULL,
 state varchar(20) NOT NULL DEFAULT 'CREATED' CHECK(state IN ('CREATED','UPLOADED','READY','DELETING','DELETED')),
 expires_at timestamptz NOT NULL DEFAULT now()+interval '15 minutes', created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(id,owner_id), FOREIGN KEY(session_id,owner_id) REFERENCES voice_session(id,owner_id)
);
CREATE INDEX owned_media_upload ON media_upload(owner_id,created_at DESC);
CREATE TABLE voice_turn (
 id uuid PRIMARY KEY REFERENCES media_upload(id), session_id uuid NOT NULL, owner_id varchar(255) NOT NULL,
 raw_transcript text NOT NULL, transcript text NOT NULL, words jsonb NOT NULL, confidence double precision NOT NULL,
 duration_seconds numeric(12,4) NOT NULL, edited boolean NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(id,owner_id) REFERENCES media_upload(id,owner_id), FOREIGN KEY(session_id,owner_id) REFERENCES voice_session(id,owner_id)
);
CREATE TABLE voice_snapshot (
 id uuid PRIMARY KEY, session_id uuid NOT NULL, owner_id varchar(255) NOT NULL,
 phase varchar(20) NOT NULL CHECK(phase IN ('FOLLOW_UP','FINAL')), version bigint NOT NULL,
 body jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(session_id,phase,version), FOREIGN KEY(session_id,owner_id) REFERENCES voice_session(id,owner_id)
);
CREATE TABLE voice_command(owner_id varchar(255) NOT NULL,key uuid NOT NULL,fingerprint char(64) NOT NULL,result jsonb NOT NULL,PRIMARY KEY(owner_id,key));
CREATE TABLE media_erasure_queue(object_key varchar(200) PRIMARY KEY,request_id uuid NOT NULL,state varchar(20) NOT NULL DEFAULT 'PENDING',updated_at timestamptz NOT NULL DEFAULT now());
CREATE TRIGGER privacy_guard_voice_session BEFORE INSERT OR UPDATE ON voice_session FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_media_upload BEFORE INSERT OR UPDATE ON media_upload FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_voice_turn BEFORE INSERT OR UPDATE ON voice_turn FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_voice_snapshot BEFORE INSERT OR UPDATE ON voice_snapshot FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
CREATE TRIGGER privacy_guard_voice_command BEFORE INSERT OR UPDATE ON voice_command FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');
ALTER FUNCTION erase_privacy_subject(uuid,text) RENAME TO erase_privacy_subject_before_media;
CREATE FUNCTION erase_privacy_subject(p_request uuid,p_owner text) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE result jsonb;
BEGIN
 IF NOT (SELECT rolsuper FROM pg_roles WHERE rolname=session_user) THEN RAISE EXCEPTION 'Cluster operator required' USING ERRCODE='42501'; END IF;
 INSERT INTO media_erasure_queue(object_key,request_id) SELECT object_key,p_request FROM media_upload WHERE owner_id=p_owner AND state<>'DELETED' ON CONFLICT DO NOTHING;
 DELETE FROM voice_snapshot WHERE owner_id=p_owner;
 DELETE FROM voice_turn WHERE owner_id=p_owner;
 DELETE FROM media_upload WHERE owner_id=p_owner;
 DELETE FROM voice_session WHERE owner_id=p_owner;
 DELETE FROM voice_command WHERE owner_id=p_owner;
 result=erase_privacy_subject_before_media(p_request,p_owner);
 IF EXISTS(SELECT FROM media_erasure_queue WHERE request_id=p_request AND state<>'ERASED') THEN
  RETURN result||jsonb_build_object('state','REVIEW_REQUIRED','mediaObjects','PENDING_PRIVATE_OBJECT_ERASURE');
 END IF;
 RETURN result||jsonb_build_object('mediaObjects','ERASED');
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;

CREATE FUNCTION keep_voice_evidence() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Confirmed voice evidence is immutable; delete through its owned lifecycle' USING ERRCODE='23514'; END $$;
CREATE TRIGGER immutable_voice_turn BEFORE UPDATE ON voice_turn FOR EACH ROW EXECUTE FUNCTION keep_voice_evidence();
CREATE TRIGGER immutable_voice_snapshot BEFORE UPDATE ON voice_snapshot FOR EACH ROW EXECUTE FUNCTION keep_voice_evidence();
