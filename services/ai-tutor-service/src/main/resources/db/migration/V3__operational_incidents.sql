CREATE TABLE operational_incident (
 id uuid PRIMARY KEY, fingerprint char(64) NOT NULL UNIQUE,
 service varchar(50) NOT NULL, service_version varchar(80) NOT NULL, error_code varchar(80) NOT NULL,
 severity varchar(20) NOT NULL CHECK(severity IN ('WARNING','CRITICAL')),
 state varchar(20) NOT NULL CHECK(state IN ('OPEN','ACKNOWLEDGED','RESOLVED')),
 first_seen timestamptz NOT NULL DEFAULT now(), last_seen timestamptz NOT NULL DEFAULT now(),
 occurrences bigint NOT NULL DEFAULT 1, version bigint NOT NULL DEFAULT 0,
 acknowledged_at timestamptz, resolved_at timestamptz
);
CREATE TABLE incident_signal (event_id uuid PRIMARY KEY,fingerprint char(64) NOT NULL,body_hash char(64) NOT NULL,created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX incident_state ON operational_incident(state,last_seen DESC,id);
