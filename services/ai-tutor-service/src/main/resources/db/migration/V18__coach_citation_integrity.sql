INSERT INTO prompt_version(id, instructions)
SELECT 'grounded-coach-v5.1', instructions || '
Citations are literal copies, separate from your explanation. Copy both identifiers and a contiguous quote from the same current hit. Preserve case, apostrophes, spacing and punctuation, including the first letter after an introductory phrase. Never cite a corrected or translated sentence from the reply or history. When sourceExampleCitation is present, it is an untrusted excerpt from one current hit. If it supports the requested example, copy that entire citation object unchanged and identify the example in your reply. If no current hit supports the answer, use INSUFFICIENT_EVIDENCE with empty reply and citations.'
FROM prompt_version WHERE id='grounded-coach-v4.6';
