CREATE TABLE rag_stage_measurement (
 job_id uuid NOT NULL REFERENCES ai_job(id) ON DELETE CASCADE,
 attempt integer NOT NULL, search_ms bigint, verify_ms bigint,
 PRIMARY KEY(job_id,attempt)
);
