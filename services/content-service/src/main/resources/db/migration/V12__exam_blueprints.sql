CREATE TABLE exam_blueprint (
 id uuid PRIMARY KEY, title varchar(160) NOT NULL,
 listening uuid NOT NULL REFERENCES content_version(id),
 reading uuid NOT NULL REFERENCES content_version(id),
 reviewer varchar(255) NOT NULL, evidence text NOT NULL,
 state text NOT NULL CHECK(state IN ('REVIEWED','PUBLISHED','RETIRED')),
 created_at timestamptz NOT NULL DEFAULT now(), CHECK(listening<>reading)
);
