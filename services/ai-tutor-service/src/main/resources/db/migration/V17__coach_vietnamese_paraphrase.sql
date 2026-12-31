INSERT INTO prompt_version(id, instructions)
SELECT 'grounded-coach-v4.6', instructions || '
For agreementFactor DESTINATION, apply the cited subject-verb rule to the same subject. Changing only the destination leaves the subject and its number unchanged. Keep the same conclusion in a short restatement. If the cited material does not support the agreement rule, return INSUFFICIENT_EVIDENCE. Otherwise answer in one sentence and put the supporting quote in citations only. Use this wording for EN: Changing the destination alone does not change subject-verb agreement because the subject stays the same. For VI use natural Vietnamese, for example: Vì chủ ngữ không đổi, việc thay đổi điểm đến không ảnh hưởng đến cách chia động từ.'
FROM prompt_version WHERE id='grounded-coach-v4.4';
