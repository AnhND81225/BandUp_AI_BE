CREATE TABLE rag_judgment(
 id uuid PRIMARY KEY, report_id uuid NOT NULL REFERENCES rag_report(id),case_id uuid NOT NULL REFERENCES rag_case(id),
 variant varchar(10) NOT NULL CHECK(variant IN ('baseline','hybrid')),
 result jsonb NOT NULL, sampled boolean NOT NULL DEFAULT false, disputed boolean NOT NULL,
 reviewer_id varchar(255), decision jsonb, version bigint NOT NULL DEFAULT 0, reviewed_at timestamptz,
 UNIQUE(report_id,case_id,variant)
);
CREATE INDEX rag_review_queue ON rag_judgment(report_id,sampled,disputed);
