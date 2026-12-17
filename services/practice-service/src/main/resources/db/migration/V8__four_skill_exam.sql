ALTER TABLE exam_section_attempt DROP CONSTRAINT exam_section_attempt_position_check,
 ADD CHECK (position BETWEEN 1 AND 4);
ALTER TABLE exam_simulation ADD COLUMN section_count int NOT NULL DEFAULT 2 CHECK(section_count IN (2,4));
