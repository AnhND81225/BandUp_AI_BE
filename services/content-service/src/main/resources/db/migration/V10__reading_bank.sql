ALTER TABLE content_version DROP CONSTRAINT content_version_type_check;
ALTER TABLE content_version ADD CONSTRAINT content_version_type_check
 CHECK(type IN ('WRITING_TASK_1','WRITING_TASK_2','DIAGNOSTIC','TRANSFER','READING'));
INSERT INTO skill(id,parent_id,label,objective) VALUES
 ('reading',NULL,'Reading','Identify passage evidence and distinguish paraphrases from distractors');
