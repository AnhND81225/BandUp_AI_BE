INSERT INTO rubric_version VALUES('exact-choice-v1','DIAGNOSTIC','[]',true,'Independently reviewed exact answer key and micro-skill coverage; not IELTS equivalence');
CREATE TABLE evaluation_context(evaluation_id uuid PRIMARY KEY REFERENCES evaluation(id),body jsonb NOT NULL);
CREATE TRIGGER immutable_evaluation_context BEFORE UPDATE OR DELETE ON evaluation_context FOR EACH ROW EXECUTE FUNCTION keep_assessment_evidence();
