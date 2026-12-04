ALTER TABLE content_version DROP CONSTRAINT content_version_type_check;
ALTER TABLE content_version ADD CONSTRAINT content_version_type_check CHECK(type IN ('WRITING_TASK_1','WRITING_TASK_2','DIAGNOSTIC','TRANSFER'));
ALTER TABLE skill ADD COLUMN objective_measurement_eligible boolean NOT NULL DEFAULT false;
UPDATE skill SET objective_measurement_eligible=true WHERE id IN ('grammar.agreement','grammar.articles','grammar.tense');
