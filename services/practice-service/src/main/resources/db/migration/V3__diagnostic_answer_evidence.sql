CREATE TABLE diagnostic_attempt(attempt_id uuid PRIMARY KEY REFERENCES attempt(id),blueprint_version_id uuid NOT NULL,assisted boolean NOT NULL DEFAULT false,writing_attempt_id uuid REFERENCES attempt(id));
CREATE TABLE diagnostic_answer(attempt_id uuid NOT NULL REFERENCES diagnostic_attempt(attempt_id),question_id varchar(40) NOT NULL,choice integer CHECK(choice>=0 AND choice<6),PRIMARY KEY(attempt_id,question_id));
CREATE TRIGGER immutable_diagnostic_answer BEFORE UPDATE OR DELETE ON diagnostic_answer FOR EACH ROW EXECUTE FUNCTION immutable_session();
CREATE TRIGGER immutable_diagnostic_attempt BEFORE UPDATE OR DELETE ON diagnostic_attempt FOR EACH ROW EXECUTE FUNCTION immutable_session();
