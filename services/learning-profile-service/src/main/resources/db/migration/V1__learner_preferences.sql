CREATE TABLE learner_preference (
    owner_id varchar(255) PRIMARY KEY,
    name varchar(80) NOT NULL DEFAULT '',
    exam_track varchar(32) NOT NULL DEFAULT 'Academic' CHECK (exam_track IN ('Academic','General Training')),
    target_band numeric(2,1) NOT NULL DEFAULT 7 CHECK (target_band BETWEEN 0 AND 9 AND mod(target_band,0.5)=0),
    official_score numeric(2,1) CHECK (official_score BETWEEN 0 AND 9 AND mod(official_score,0.5)=0),
    exam_date date,
    timezone varchar(80) NOT NULL DEFAULT 'Asia/Ho_Chi_Minh',
    daily_minutes integer NOT NULL DEFAULT 15 CHECK (daily_minutes IN (5,15,30,60)),
    interests jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(interests)='array'),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision>=0),
    onboarding_completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
