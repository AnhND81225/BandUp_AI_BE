CREATE TABLE privacy_request (
 id uuid PRIMARY KEY, owner_id varchar(255) NOT NULL, owner_hash char(64) NOT NULL,
 kind varchar(10) NOT NULL CHECK(kind IN ('EXPORT','DELETE')),
 state varchar(40) NOT NULL DEFAULT 'REQUESTED' CHECK(state IN ('REQUESTED','APPROVED','PROCESSING','ACTIVE_DATA_ERASED','COMPLETED','CANCELLED','FAILED')),
 version bigint NOT NULL DEFAULT 0, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 error_code varchar(100), export_lease_id uuid, export_until timestamptz
);
CREATE INDEX owned_privacy_requests ON privacy_request(owner_id,created_at DESC,id);
CREATE UNIQUE INDEX active_delete_request ON privacy_request(owner_hash) WHERE kind='DELETE' AND state IN ('REQUESTED','APPROVED','PROCESSING','ACTIVE_DATA_ERASED');
CREATE TABLE privacy_step (
 request_id uuid NOT NULL REFERENCES privacy_request(id), service varchar(40) NOT NULL,
 state varchar(30) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','ERASED','NOT_APPLICABLE','REVIEW_REQUIRED','FAILED')),
 evidence_ref varchar(1000), updated_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(request_id,service)
);
CREATE TABLE privacy_command(actor_id varchar(255) NOT NULL,key uuid NOT NULL,fingerprint char(64) NOT NULL,result jsonb NOT NULL,PRIMARY KEY(actor_id,key));
CREATE TABLE privacy_audit(id uuid PRIMARY KEY,request_id uuid NOT NULL REFERENCES privacy_request(id),actor_hash char(64) NOT NULL,action varchar(50) NOT NULL,reason varchar(1000) NOT NULL,created_at timestamptz NOT NULL DEFAULT now());
CREATE FUNCTION keep_privacy_audit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Privacy audit is append only' USING ERRCODE='23514'; END $$;
CREATE TRIGGER immutable_privacy_audit BEFORE UPDATE OR DELETE ON privacy_audit FOR EACH ROW EXECUTE FUNCTION keep_privacy_audit();
