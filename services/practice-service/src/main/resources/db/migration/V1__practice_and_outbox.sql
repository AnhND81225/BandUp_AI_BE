CREATE TABLE practice_session (
 id uuid PRIMARY KEY, owner_id varchar(255) NOT NULL, mode varchar(20) NOT NULL CHECK(mode IN ('GUIDED','INDEPENDENT')),
 track varchar(30) NOT NULL CHECK(track IN ('Academic','General Training')), policy_version varchar(80) NOT NULL DEFAULT 'writing-practice-v1', started_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE attempt (
 id uuid PRIMARY KEY, session_id uuid NOT NULL REFERENCES practice_session(id), owner_id varchar(255) NOT NULL,
 content_id uuid NOT NULL, content_version_id uuid NOT NULL, content_version bigint NOT NULL,
 skill_id varchar(80) NOT NULL, track varchar(30) NOT NULL, content_type varchar(30) NOT NULL,
 content_snapshot jsonb NOT NULL, previous_attempt_id uuid REFERENCES attempt(id),
 state varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(state IN ('DRAFT','SUBMITTED')),
 revision bigint NOT NULL DEFAULT 0, started_at timestamptz NOT NULL DEFAULT now(), submitted_at timestamptz,
 CHECK((state='DRAFT' AND submitted_at IS NULL) OR (state='SUBMITTED' AND submitted_at IS NOT NULL))
);
CREATE INDEX owned_attempts ON attempt(owner_id,content_version_id,started_at DESC,id);
CREATE TABLE response (attempt_id uuid PRIMARY KEY REFERENCES attempt(id), text text NOT NULL DEFAULT '', updated_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE idempotency_record (
 owner_id varchar(255) NOT NULL, command_key uuid NOT NULL, fingerprint varchar(64) NOT NULL,
 result jsonb NOT NULL, http_status integer NOT NULL, PRIMARY KEY(owner_id,command_key)
);
CREATE TABLE outbox_event (
 id uuid PRIMARY KEY, aggregate_id uuid NOT NULL REFERENCES attempt(id), event_type varchar(80) NOT NULL,
 envelope jsonb NOT NULL, state varchar(20) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','DELIVERED','FAILED')),
 attempts integer NOT NULL DEFAULT 0, next_attempt_at timestamptz NOT NULL DEFAULT now(),
 lease_id uuid, lease_until timestamptz, error_code varchar(100), created_at timestamptz NOT NULL DEFAULT now(), delivered_at timestamptz,
 UNIQUE(aggregate_id,event_type)
);
CREATE INDEX due_outbox ON outbox_event(state,next_attempt_at,lease_until,created_at);
CREATE FUNCTION preserve_attempt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' OR OLD.state='SUBMITTED' OR (to_jsonb(NEW)-'state'-'revision'-'submitted_at') IS DISTINCT FROM (to_jsonb(OLD)-'state'-'revision'-'submitted_at') THEN
  RAISE EXCEPTION 'Attempt identity and submissions are immutable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER immutable_attempt BEFORE UPDATE OR DELETE ON attempt FOR EACH ROW EXECUTE FUNCTION preserve_attempt();
CREATE FUNCTION protect_submitted_response() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' OR NEW.attempt_id<>OLD.attempt_id OR EXISTS(SELECT FROM attempt WHERE id=OLD.attempt_id AND state='SUBMITTED') THEN
  RAISE EXCEPTION 'Submitted responses are immutable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER immutable_response BEFORE UPDATE OR DELETE ON response FOR EACH ROW EXECUTE FUNCTION protect_submitted_response();
CREATE FUNCTION immutable_session() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Session mode and identity are immutable' USING ERRCODE='23514'; END $$;
CREATE TRIGGER immutable_session BEFORE UPDATE OR DELETE ON practice_session FOR EACH ROW EXECUTE FUNCTION immutable_session();
CREATE FUNCTION keep_event_envelope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.id<>OLD.id OR NEW.aggregate_id<>OLD.aggregate_id OR NEW.event_type<>OLD.event_type OR NEW.envelope<>OLD.envelope THEN
  RAISE EXCEPTION 'Event envelope identity is immutable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER immutable_event_envelope BEFORE UPDATE ON outbox_event FOR EACH ROW EXECUTE FUNCTION keep_event_envelope();
