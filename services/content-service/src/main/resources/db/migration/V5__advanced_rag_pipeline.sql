-- Forward-only: preserve all M1-M6 payloads, checksums and active pointers.
ALTER TABLE knowledge_chunk ADD COLUMN search_vector tsvector GENERATED ALWAYS AS (to_tsvector('simple',text)) STORED;
CREATE INDEX knowledge_fts ON knowledge_chunk USING gin(search_vector);
ALTER TABLE index_revision DROP CONSTRAINT index_revision_version_id_model_key;
ALTER TABLE index_revision DROP CONSTRAINT index_revision_state_check;
ALTER TABLE index_revision ADD CHECK(state IN ('BUILDING','READY','ACTIVE','INACTIVE','REVOKED'));
ALTER TABLE index_revision ADD COLUMN revision bigint NOT NULL DEFAULT 1;
ALTER TABLE index_revision ADD COLUMN version bigint NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX index_version_revision ON index_revision(version_id,revision);
ALTER TABLE retrieval_log ADD COLUMN policy varchar(40) NOT NULL DEFAULT 'exact-v1';
ALTER TABLE retrieval_log ADD COLUMN corpus_hash varchar(64);
CREATE TABLE rag_control(id boolean PRIMARY KEY DEFAULT true CHECK(id),active_policy varchar(40) NOT NULL DEFAULT 'exact-v1' CHECK(active_policy IN ('exact-v1','hybrid-rrf-v1')),version bigint NOT NULL DEFAULT 0);
INSERT INTO rag_control(id) VALUES(true);
CREATE TABLE knowledge_import(id uuid PRIMARY KEY,actor_id varchar(255) NOT NULL,source_id uuid NOT NULL REFERENCES source(id),fingerprint varchar(64) NOT NULL,format varchar(10) NOT NULL,byte_size integer NOT NULL,version_id uuid NOT NULL REFERENCES knowledge_document_version(id),created_at timestamptz NOT NULL DEFAULT now(),UNIQUE(actor_id,source_id,fingerprint));
CREATE TABLE rag_case(id uuid PRIMARY KEY,query_text varchar(1000) NOT NULL,track varchar(30) NOT NULL CHECK(track IN ('Academic','General Training')),skill_id varchar(80) NOT NULL REFERENCES skill(id),language varchar(20) NOT NULL,category varchar(40) NOT NULL CHECK(category IN ('ANSWERABLE','UNANSWERABLE','INJECTION','REVOKED','WRONG_TRACK','BILINGUAL')),gold_chunks uuid[] NOT NULL,corpus_hash varchar(64) NOT NULL,author_id varchar(255) NOT NULL,reviewer_id varchar(255) NOT NULL CHECK(author_id<>reviewer_id),state varchar(20) NOT NULL DEFAULT 'PENDING_REVIEW' CHECK(state IN ('PENDING_REVIEW','APPROVED','REJECTED')),evidence varchar(2000),version bigint NOT NULL DEFAULT 0,created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE rag_report(id uuid PRIMARY KEY,actor_id varchar(255) NOT NULL,reviewer_id varchar(255) NOT NULL CHECK(actor_id<>reviewer_id),target_index uuid REFERENCES index_revision(id),corpus_hash varchar(64) NOT NULL,model varchar(120) NOT NULL,provider_mode varchar(20),state varchar(30) NOT NULL DEFAULT 'QUEUED' CHECK(state IN ('QUEUED','RUNNING','COMPLETED','FAILED','APPROVED','REJECTED')),metrics jsonb,outcomes jsonb NOT NULL DEFAULT '[]',error_code varchar(100),evidence varchar(2000),groundedness double precision CHECK(groundedness BETWEEN 0 AND 1),citation_validity double precision CHECK(citation_validity BETWEEN 0 AND 1),version bigint NOT NULL DEFAULT 0,created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE rag_quality_gate(id uuid PRIMARY KEY,author_id varchar(255) NOT NULL,reviewer_id varchar(255) NOT NULL CHECK(author_id<>reviewer_id),policy jsonb NOT NULL,approval_ref varchar(1000) NOT NULL,state varchar(20) NOT NULL DEFAULT 'PROPOSED' CHECK(state IN ('PROPOSED','APPROVED','REJECTED')),evidence varchar(2000),version bigint NOT NULL DEFAULT 0,created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE knowledge_generation_job(id uuid PRIMARY KEY,actor_id varchar(255) NOT NULL,reviewer_id varchar(255) NOT NULL CHECK(actor_id<>reviewer_id),request jsonb NOT NULL,state varchar(30) NOT NULL DEFAULT 'QUEUED' CHECK(state IN ('QUEUED','RUNNING','COMPLETED','FAILED')),version_id uuid REFERENCES knowledge_document_version(id),provenance jsonb,error_code varchar(100),attempts integer NOT NULL DEFAULT 0,lease_id uuid,lease_until timestamptz,version bigint NOT NULL DEFAULT 0,created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX generation_queue ON knowledge_generation_job(state,lease_until,created_at);
-- No UPDATE/DELETE on case labels after review: decisions freeze the reviewed payload.
CREATE FUNCTION preserve_rag_case() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF (to_jsonb(NEW)-'state'-'evidence'-'version') IS DISTINCT FROM (to_jsonb(OLD)-'state'-'evidence'-'version') OR OLD.state<>'PENDING_REVIEW' THEN
 RAISE EXCEPTION 'Reviewed RAG cases are immutable' USING ERRCODE='23514'; END IF; RETURN NEW;
END $$;
CREATE TRIGGER immutable_rag_case BEFORE UPDATE ON rag_case FOR EACH ROW EXECUTE FUNCTION preserve_rag_case();
CREATE TRIGGER keep_rag_case BEFORE DELETE ON rag_case FOR EACH ROW EXECUTE FUNCTION preserve_evidence();
ALTER TABLE rag_report ADD COLUMN cases jsonb NOT NULL DEFAULT '[]';
ALTER TABLE rag_report ADD COLUMN lease_id uuid;
ALTER TABLE rag_report ADD COLUMN lease_until timestamptz;
CREATE INDEX evaluation_queue ON rag_report(state,lease_until,created_at);
ALTER TABLE rag_report ADD COLUMN baseline_hash varchar(64);
CREATE FUNCTION preserve_rag_decision() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF OLD.state IN ('APPROVED','REJECTED') THEN RAISE EXCEPTION 'RAG decisions are immutable' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER immutable_rag_report BEFORE UPDATE ON rag_report FOR EACH ROW EXECUTE FUNCTION preserve_rag_decision();
CREATE TRIGGER immutable_rag_gate BEFORE UPDATE ON rag_quality_gate FOR EACH ROW EXECUTE FUNCTION preserve_rag_decision();
-- Repeated source paragraphs may share one metered embedding but retain distinct immutable offsets.
ALTER TABLE chunk_embedding DROP CONSTRAINT chunk_embedding_fingerprint_index_revision_id_key;
CREATE INDEX embedding_fingerprint ON chunk_embedding(index_revision_id,fingerprint);
