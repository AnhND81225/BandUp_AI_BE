-- Forward-only correction: char/text comparison otherwise filters every PK entry.
CREATE OR REPLACE FUNCTION block_erased_subject() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE subject text;
BEGIN
 subject=to_jsonb(NEW)->>TG_ARGV[0];
 IF EXISTS(SELECT FROM privacy_tombstone WHERE owner_hash=CAST(encode(sha256(convert_to(subject,'UTF8')),'hex') AS char(64))) THEN
  RAISE EXCEPTION 'Account data access is unavailable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
