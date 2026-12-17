ALTER TABLE exam_blueprint
 ADD COLUMN writing uuid REFERENCES content_version(id),
 ADD COLUMN discussion uuid REFERENCES content_version(id),
 ADD CONSTRAINT paired_production_sections CHECK (
   (writing IS NULL AND discussion IS NULL) OR
   (writing IS NOT NULL AND discussion IS NOT NULL AND writing<>discussion));
