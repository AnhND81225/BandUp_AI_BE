CREATE TABLE rag_evaluation_call(
 id uuid PRIMARY KEY, fingerprint varchar(64) NOT NULL, result jsonb,
 created_at timestamptz NOT NULL DEFAULT now()
);
