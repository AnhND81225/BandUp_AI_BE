CREATE TABLE vocabulary_card (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 owner_id varchar(255) NOT NULL,
 lemma varchar(80) NOT NULL,
 sense varchar(200) NOT NULL,
 language varchar(12) NOT NULL,
 context varchar(500) NOT NULL,
 evaluation_id uuid NOT NULL,
 content_version_id uuid NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(owner_id,lemma,sense,language)
);
CREATE INDEX vocabulary_by_owner ON vocabulary_card(owner_id,id);
CREATE TRIGGER privacy_guard_vocabulary BEFORE INSERT OR UPDATE ON vocabulary_card
 FOR EACH ROW EXECUTE FUNCTION block_erased_subject('owner_id');

ALTER FUNCTION erase_privacy_subject(uuid,text) RENAME TO erase_privacy_subject_v6;
CREATE FUNCTION erase_privacy_subject(p_request uuid,p_owner text) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE receipt jsonb;
BEGIN
 receipt=erase_privacy_subject_v6(p_request,p_owner);
 DELETE FROM vocabulary_card WHERE owner_id=p_owner;
 RETURN receipt;
END $$;
REVOKE ALL ON FUNCTION erase_privacy_subject(uuid,text) FROM PUBLIC;
