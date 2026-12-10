-- Owner-approved direct admin uploads; never manufacture independent-review evidence.
ALTER TABLE source DROP CONSTRAINT source_rights_status_check;
ALTER TABLE source ADD CONSTRAINT source_rights_status_check
 CHECK(rights_status IN ('UNKNOWN','VERIFIED','REVOKED','ADMIN_UPLOADED'));
ALTER TABLE knowledge_document_version ADD COLUMN publication_policy varchar(30) NOT NULL DEFAULT 'INDEPENDENT_REVIEW'
 CHECK(publication_policy IN ('INDEPENDENT_REVIEW','ADMIN_UPLOAD'));
ALTER TABLE knowledge_document_version ADD COLUMN general_context boolean NOT NULL DEFAULT false;
ALTER TABLE knowledge_document_version ALTER COLUMN reviewer_id DROP NOT NULL;
ALTER TABLE knowledge_document_version ALTER COLUMN skill_id DROP NOT NULL;
ALTER TABLE knowledge_document_version ADD CONSTRAINT knowledge_review_policy CHECK(
 (publication_policy='INDEPENDENT_REVIEW' AND reviewer_id IS NOT NULL AND skill_id IS NOT NULL AND NOT general_context)
 OR (publication_policy='ADMIN_UPLOAD' AND reviewer_id IS NULL AND skill_id IS NULL AND general_context));
