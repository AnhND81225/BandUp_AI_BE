CREATE TABLE rag_dataset (
 id uuid PRIMARY KEY, name varchar(120) NOT NULL, author_id varchar(255) NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE rag_dataset_case (
 dataset_id uuid NOT NULL REFERENCES rag_dataset(id), case_id uuid UNIQUE NOT NULL REFERENCES rag_case(id),
 position integer NOT NULL CHECK(position BETWEEN 1 AND 200), fingerprint varchar(64) NOT NULL,
 origin varchar(24) NOT NULL CHECK(origin IN ('LICENSED','LIBRARY','AUTHORED','NEGATIVE')),
 purpose varchar(24) NOT NULL CHECK(purpose IN ('COACH','ASSESSMENT','REVISION','SPEAKING_TEXT','SPEAKING_AUDIO')),
 mode varchar(16) NOT NULL CHECK(mode IN ('GUIDED','INDEPENDENT')),
 reference_answer varchar(4000) NOT NULL, source_ref varchar(512) NOT NULL,
 PRIMARY KEY(dataset_id,position), UNIQUE(dataset_id,fingerprint)
);
