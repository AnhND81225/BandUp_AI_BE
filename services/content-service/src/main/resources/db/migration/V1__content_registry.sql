CREATE TABLE source (
 id uuid PRIMARY KEY, uri varchar(1000) NOT NULL, title varchar(200) NOT NULL, author varchar(200) NOT NULL,
 rights_status varchar(20) NOT NULL CHECK (rights_status IN ('UNKNOWN','VERIFIED','REVOKED')),
 license varchar(200) NOT NULL, terms varchar(2000) NOT NULL, allowed_uses jsonb NOT NULL, permission_ref varchar(1000) NOT NULL, attribution varchar(1000) NOT NULL,
 checked_at timestamptz, expires_at timestamptz, reviewer_id varchar(255), revision bigint NOT NULL DEFAULT 0,
 created_by varchar(255) NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE skill (id varchar(80) PRIMARY KEY, parent_id varchar(80) REFERENCES skill(id), label varchar(200) NOT NULL, objective varchar(1000) NOT NULL);
CREATE TABLE content_item (id uuid PRIMARY KEY, active_version_id uuid);
CREATE TABLE content_version (
 id uuid PRIMARY KEY, item_id uuid NOT NULL REFERENCES content_item(id), revision bigint NOT NULL,
 source_id uuid NOT NULL REFERENCES source(id), skill_id varchar(80) NOT NULL REFERENCES skill(id),
 type varchar(30) NOT NULL CHECK (type IN ('WRITING_TASK_1','WRITING_TASK_2')),
 track varchar(30) NOT NULL CHECK (track IN ('Academic','General Training')),
 language varchar(20) NOT NULL, title varchar(200) NOT NULL, objective varchar(1000) NOT NULL, difficulty varchar(30) NOT NULL,
 body jsonb NOT NULL, content_hash varchar(64) NOT NULL,
 state varchar(20) NOT NULL CHECK (state IN ('DRAFT','IN_REVIEW','APPROVED','PUBLISHED','RETIRED','REJECTED')),
 author_id varchar(255) NOT NULL, reviewer_id varchar(255) NOT NULL CHECK (author_id <> reviewer_id),
 version bigint NOT NULL DEFAULT 0, created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(item_id,revision)
);
ALTER TABLE content_item ADD CONSTRAINT active_content_version FOREIGN KEY(active_version_id) REFERENCES content_version(id);
CREATE TABLE question (id uuid PRIMARY KEY, version_id uuid NOT NULL REFERENCES content_version(id), ordinal integer NOT NULL, prompt text NOT NULL, UNIQUE(version_id,ordinal));
CREATE TABLE answer_key (question_id uuid PRIMARY KEY REFERENCES question(id), answer text NOT NULL, explanation text NOT NULL);
CREATE TABLE review (
 id uuid PRIMARY KEY, target_id uuid NOT NULL, kind varchar(20) NOT NULL CHECK(kind IN ('CONTENT','KNOWLEDGE')),
 reviewer_id varchar(255) NOT NULL, decision varchar(20) NOT NULL CHECK(decision IN ('APPROVED','REJECTED')),
 evidence varchar(2000) NOT NULL, content_hash varchar(64) NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE knowledge_document (id uuid PRIMARY KEY, source_id uuid NOT NULL REFERENCES source(id));
CREATE TABLE knowledge_document_version (
 id uuid PRIMARY KEY, document_id uuid NOT NULL REFERENCES knowledge_document(id), revision bigint NOT NULL,
 skill_id varchar(80) NOT NULL REFERENCES skill(id), track varchar(30) NOT NULL CHECK(track IN ('Academic','General Training')),
 language varchar(20) NOT NULL, title varchar(200) NOT NULL, objective varchar(1000) NOT NULL,
 markdown text NOT NULL, content_hash varchar(64) NOT NULL, chunker_version varchar(30) NOT NULL DEFAULT 'curated-v1',
 state varchar(30) NOT NULL CHECK(state IN ('DRAFT','PENDING_REVIEW','APPROVED','REJECTED','ARCHIVED')),
 author_id varchar(255) NOT NULL, reviewer_id varchar(255) NOT NULL CHECK(author_id<>reviewer_id),
 version bigint NOT NULL DEFAULT 0, created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(document_id,revision)
);
CREATE TABLE knowledge_chunk (
 id uuid PRIMARY KEY, version_id uuid NOT NULL REFERENCES knowledge_document_version(id), ordinal integer NOT NULL,
 section varchar(200) NOT NULL, text text NOT NULL, start_offset integer NOT NULL, end_offset integer NOT NULL,
 text_hash varchar(64) NOT NULL, CHECK(start_offset>=0 AND end_offset>start_offset), UNIQUE(version_id,ordinal)
);
CREATE TABLE content_audit (
 id uuid PRIMARY KEY, actor_id varchar(255) NOT NULL, operation varchar(80) NOT NULL, target_id uuid NOT NULL,
 reason varchar(2000) NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE content_command (
 actor_id varchar(255) NOT NULL, command_key uuid NOT NULL, fingerprint varchar(64) NOT NULL,
 result jsonb NOT NULL, PRIMARY KEY(actor_id,command_key)
);
CREATE INDEX catalog_page ON content_version(state,id);
CREATE INDEX source_rights ON source(rights_status,expires_at);
CREATE INDEX knowledge_versions ON knowledge_document_version(document_id,revision);
-- Payloads/hashes/references are immutable from creation; editing means a new revision.
CREATE FUNCTION preserve_content_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF (to_jsonb(NEW)-'state'-'version') IS DISTINCT FROM (to_jsonb(OLD)-'state'-'version') THEN
  RAISE EXCEPTION 'Content revisions are immutable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER immutable_content BEFORE UPDATE ON content_version FOR EACH ROW EXECUTE FUNCTION preserve_content_revision();
CREATE TRIGGER immutable_knowledge BEFORE UPDATE ON knowledge_document_version FOR EACH ROW EXECUTE FUNCTION preserve_content_revision();
CREATE FUNCTION preserve_evidence() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Revision evidence is append only' USING ERRCODE='23514'; END $$;
CREATE TRIGGER immutable_chunk BEFORE UPDATE OR DELETE ON knowledge_chunk FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
CREATE TRIGGER immutable_review BEFORE UPDATE OR DELETE ON review FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
CREATE TRIGGER immutable_audit BEFORE UPDATE OR DELETE ON content_audit FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
CREATE TRIGGER immutable_question BEFORE UPDATE OR DELETE ON question FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
CREATE TRIGGER immutable_answer BEFORE UPDATE OR DELETE ON answer_key FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
CREATE TRIGGER keep_content_version BEFORE DELETE ON content_version FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
CREATE TRIGGER keep_knowledge_version BEFORE DELETE ON knowledge_document_version FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
