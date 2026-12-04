CREATE TABLE learning_policy(id varchar(80) PRIMARY KEY,body jsonb NOT NULL);
INSERT INTO learning_policy VALUES('adaptive-v1','{"recurringAttempts":2,"resolveTasks":2,"masteryTasks":3,"minimumStudyDates":2,"minimumElapsedHours":24,"masteryAccuracy":0.8,"approvedAt":"2026-12-04","experimental":true}');
CREATE FUNCTION reject_policy_change() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Learning policy is versioned and append only' USING ERRCODE='23514'; END $$;
CREATE TRIGGER immutable_policy BEFORE UPDATE OR DELETE ON learning_policy FOR EACH ROW EXECUTE FUNCTION reject_policy_change();

CREATE TABLE skill_definition(id varchar(80) PRIMARY KEY,parent_id varchar(80),label varchar(200) NOT NULL,objective varchar(1000) NOT NULL);
CREATE TABLE assessment_evidence(evaluation_id uuid PRIMARY KEY,owner_id varchar(255) NOT NULL,attempt_id uuid NOT NULL,revision bigint NOT NULL,active boolean NOT NULL,body jsonb NOT NULL,received_at timestamptz NOT NULL DEFAULT now());
CREATE UNIQUE INDEX active_attempt_evidence ON assessment_evidence(owner_id,attempt_id) WHERE active;
CREATE INDEX owned_evidence ON assessment_evidence(owner_id,active,received_at);
CREATE TABLE mistake(id uuid PRIMARY KEY,owner_id varchar(255) NOT NULL,skill_id varchar(80) NOT NULL,pattern_key varchar(80) NOT NULL,state varchar(30) NOT NULL,body jsonb NOT NULL,repairing_at timestamptz,resolved_at timestamptz,relapse_count integer NOT NULL DEFAULT 0,UNIQUE(owner_id,skill_id,pattern_key));
CREATE INDEX owned_mistake ON mistake(owner_id,state);
CREATE TABLE mistake_evidence(mistake_id uuid NOT NULL REFERENCES mistake(id),evaluation_id uuid NOT NULL REFERENCES assessment_evidence(evaluation_id),finding_id uuid NOT NULL,body jsonb NOT NULL,PRIMARY KEY(evaluation_id,finding_id));
CREATE TABLE skill_state(owner_id varchar(255) NOT NULL,skill_id varchar(80) NOT NULL,comparison_key varchar(255) NOT NULL,body jsonb NOT NULL,PRIMARY KEY(owner_id,skill_id,comparison_key));
CREATE TABLE processed_events(event_id uuid PRIMARY KEY,owner_id varchar(255) NOT NULL,aggregate_id uuid NOT NULL,aggregate_revision bigint NOT NULL,created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE rejected_events(fingerprint varchar(64) PRIMARY KEY,error_code varchar(100) NOT NULL,created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE projection_checkpoint(owner_id varchar(255) PRIMARY KEY,revision bigint NOT NULL DEFAULT 0,as_of timestamptz NOT NULL DEFAULT now(),last_event_id uuid,last_error varchar(100));
CREATE TABLE mistake_transition(id uuid PRIMARY KEY,mistake_id uuid NOT NULL REFERENCES mistake(id),state varchar(30) NOT NULL,reason varchar(100) NOT NULL,created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE transfer_request(id uuid PRIMARY KEY,owner_id varchar(255) NOT NULL,mistake_id uuid NOT NULL REFERENCES mistake(id),check_id uuid NOT NULL UNIQUE,source_attempt_id uuid NOT NULL,source_content_hash varchar(64) NOT NULL,due_at timestamptz NOT NULL,created_at timestamptz NOT NULL DEFAULT now(),UNIQUE(owner_id,mistake_id,source_attempt_id));
CREATE INDEX owned_due_transfer ON transfer_request(owner_id,due_at);
CREATE TABLE learning_plan(id uuid PRIMARY KEY,owner_id varchar(255) NOT NULL,study_date date NOT NULL,timezone varchar(80) NOT NULL,duration integer NOT NULL CHECK(duration IN (5,15,30,60)),version bigint NOT NULL DEFAULT 1,input_hash varchar(64) NOT NULL,policy_version varchar(80) NOT NULL REFERENCES learning_policy(id),availability varchar(40) NOT NULL,created_at timestamptz NOT NULL DEFAULT now(),updated_at timestamptz NOT NULL DEFAULT now(),UNIQUE(owner_id,study_date,duration));
CREATE TABLE plan_task(id uuid PRIMARY KEY,plan_id uuid NOT NULL REFERENCES learning_plan(id),content_version_id uuid NOT NULL,body jsonb NOT NULL,minutes integer NOT NULL CHECK(minutes>0),state varchar(30) NOT NULL CHECK(state IN ('READY','ACTIVE','COMPLETED','SKIPPED','REPLACED')),attempt_id uuid,completed_evaluation_id uuid REFERENCES assessment_evidence(evaluation_id),created_at timestamptz NOT NULL DEFAULT now(),completed_at timestamptz);
CREATE INDEX owned_plan ON learning_plan(owner_id,study_date);
CREATE INDEX plan_task_state ON plan_task(plan_id,state);
CREATE TABLE adaptive_command(owner_id varchar(255) NOT NULL,key uuid NOT NULL,fingerprint varchar(64) NOT NULL,result jsonb NOT NULL,PRIMARY KEY(owner_id,key));

CREATE TABLE skill_achievement(owner_id varchar(255) NOT NULL,skill_id varchar(80) NOT NULL,comparison_key varchar(255) NOT NULL,achieved_at timestamptz NOT NULL,evidence_ids jsonb NOT NULL,policy_version varchar(80) NOT NULL REFERENCES learning_policy(id),PRIMARY KEY(owner_id,skill_id,comparison_key));
CREATE TRIGGER immutable_achievement BEFORE UPDATE OR DELETE ON skill_achievement FOR EACH ROW EXECUTE FUNCTION reject_policy_change();
CREATE FUNCTION preserve_projection_evidence() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF TG_OP='DELETE' OR (to_jsonb(NEW)-'active') IS DISTINCT FROM (to_jsonb(OLD)-'active') THEN RAISE EXCEPTION 'Projection evidence is append only; supersession changes activation only' USING ERRCODE='23514'; END IF; RETURN NEW; END $$;
CREATE TRIGGER immutable_projection_evidence BEFORE UPDATE OR DELETE ON assessment_evidence FOR EACH ROW EXECUTE FUNCTION preserve_projection_evidence();
CREATE TRIGGER immutable_mistake_evidence BEFORE UPDATE OR DELETE ON mistake_evidence FOR EACH ROW EXECUTE FUNCTION reject_policy_change();
CREATE TRIGGER immutable_mistake_transition BEFORE UPDATE OR DELETE ON mistake_transition FOR EACH ROW EXECUTE FUNCTION reject_policy_change();
CREATE FUNCTION preserve_plan_task() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF TG_OP='DELETE' OR (to_jsonb(NEW)-'state'-'attempt_id'-'completed_evaluation_id'-'completed_at') IS DISTINCT FROM (to_jsonb(OLD)-'state'-'attempt_id'-'completed_evaluation_id'-'completed_at') OR (OLD.state='COMPLETED' AND NEW IS DISTINCT FROM OLD) THEN RAISE EXCEPTION 'Assigned task identity and completed evidence are immutable' USING ERRCODE='23514'; END IF; RETURN NEW; END $$;
CREATE TRIGGER immutable_assigned_task BEFORE UPDATE OR DELETE ON plan_task FOR EACH ROW EXECUTE FUNCTION preserve_plan_task();

CREATE TABLE correction_evidence(check_id uuid PRIMARY KEY,owner_id varchar(255) NOT NULL,body jsonb NOT NULL,state varchar(20) NOT NULL DEFAULT 'PENDING',created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX pending_owned_corrections ON correction_evidence(owner_id,state);

ALTER TABLE learning_plan ADD COLUMN needs_refresh boolean NOT NULL DEFAULT false;
ALTER TABLE learning_plan ADD COLUMN refresh_after timestamptz NOT NULL DEFAULT now();
CREATE FUNCTION request_future_plan_refresh() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN UPDATE learning_plan SET needs_refresh=true,refresh_after=now() WHERE owner_id=NEW.owner_id AND study_date>=(now() AT TIME ZONE timezone)::date; RETURN NEW; END $$;
CREATE TRIGGER replan_after_projection AFTER INSERT OR UPDATE ON projection_checkpoint FOR EACH ROW EXECUTE FUNCTION request_future_plan_refresh();
CREATE TRIGGER replan_after_preferences AFTER UPDATE ON learner_preference FOR EACH ROW EXECUTE FUNCTION request_future_plan_refresh();
