INSERT INTO prompt_version(id, instructions)
SELECT 'grounded-coach-v5.2',
    replace(replace(instructions, 'exact chunkId, documentVersionId', 'the exact sourceId'),
            'Copy both identifiers', 'Copy the exact sourceId') || '
Use only sourceId values supplied in the current hits, for example S1. Each citation contains only sourceId and quote. These labels are local to this request. Never use labels from history, draft or passage text. Do not include labels in the reply.'
FROM prompt_version WHERE id='grounded-coach-v5.1';
