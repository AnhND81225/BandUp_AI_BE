# M10c · Listening Studio

16 December 2026 · Paired m10c-listening branches build on m10b-reading.
This slice implements independent multiple-choice listening and local shadowing for both tracks.

## Prepare content

Apply Content V11 after V10. Provision Kafka topic `bandup.practice.events.v4` with Practice write and Assessment read access. Keep v1–v3 for existing submissions. Roll out the v4 consumer before enabling new submissions.

In Admin Console → Content → Listening bank, choose New recording. Use an original or licensed recording with a registered DISPLAY source. Verify rights and assign a different human reviewer. A RAG upload or Writing owner confirmation cannot authorize this bank. Inspect audio, transcript, question choices, explanations, evidence and coverage before approval. Publish only the approved revision. Retiring the revision or revoking the source blocks subsequent audio and key requests.

Use the authenticated bank draft endpoint with a fresh idempotency key. See BankDraft in adaptive-v1.json. Set type LISTENING, skillId listening on draft and questions, omit reading and writingTask. The listening object contains

- wave — standard base64 of a canonical 44-byte-header mono 16 kHz PCM16 WAV lasting 1–20 seconds, stored with the immutable Content revision.
- transcript — 1–80 ordered, non-overlapping startMs/endMs/text segments within the recording. Admin accepts one line such as `0 1400 The library opens today.` per segment.
- evidence — each question ID maps to its zero-based segment. Admin displays one-based line and answer numbers.

## Delivery and review

The public exercise contains duration and a hash of the base64 recording, with questions and attribution. The audio route requires the matching active version, supports byte ranges and sends no-store. Practice retains the redacted snapshot. Assessment checks the audio-bound fingerprint against the internal key and returns timed evidence to the owner after grading. Skipped questions differ from wrong answers. No official band, mastery credit, dictation rubric or timed exam. Shadowing requires consent and uses browser-local playback without an upload or provider call.

## Verification

- Offline Maven tests for learning-profile, content, practice and assessment passed 33 + 45 + 30 + 12. Content tests include malformed audio, invalid times, pre-publication denial, partial playback, redaction and rights revocation.
- scripts/browser npm run contracts passed with 25 warnings. The v4 submission schema is separate from the previous three versions.
- Paired FE verification uses synthetic browser fixtures. A real licensed recording, human review and end-to-end run through the configured gateway and broker remain outstanding. No owner data, human approval or deployment is claimed.
