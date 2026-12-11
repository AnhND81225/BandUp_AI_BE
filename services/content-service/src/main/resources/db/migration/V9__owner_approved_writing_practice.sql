-- Explicit owner confirmation is not independent review or grading/calibration approval.
ALTER TABLE source DROP CONSTRAINT source_rights_status_check;
ALTER TABLE source ADD CONSTRAINT source_rights_status_check
 CHECK(rights_status IN ('UNKNOWN','VERIFIED','REVOKED','ADMIN_UPLOADED','OWNER_CONFIRMED'));

ALTER TABLE content_version ADD COLUMN approval_policy varchar(30) NOT NULL DEFAULT 'INDEPENDENT_REVIEW'
 CHECK(approval_policy IN ('INDEPENDENT_REVIEW','OWNER_APPROVAL'));
ALTER TABLE content_version DROP CONSTRAINT content_version_check;
ALTER TABLE content_version ADD CONSTRAINT content_version_review_identity CHECK(
 (approval_policy='INDEPENDENT_REVIEW' AND author_id<>reviewer_id)
 OR (approval_policy='OWNER_APPROVAL' AND author_id=reviewer_id AND type IN ('WRITING_TASK_1','WRITING_TASK_2')));

ALTER TABLE review ADD COLUMN approval_policy varchar(30) NOT NULL DEFAULT 'INDEPENDENT_REVIEW'
 CHECK(approval_policy IN ('INDEPENDENT_REVIEW','OWNER_APPROVAL'));
