# Knowledge sources, retrieval and content governance

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Knowledge and content strategy

Three data classes: verified knowledge (rules, methods, learning goals), practice content (passages, questions, answers), private learning memory (attempts, mistakes, preferences). Never mix private student data into shared retrieval.

| Source | Use | License policy |
|---|---|---|
| IELTS.org official scoring and preparation resources | Reference official format and scoring; link users to original | Do not ingest for public/commercial RAG, adapt or redistribute without applicable permission; independently authored guidance when appropriate |
| OER Commons | Grammar, ESL lessons | Check specific item, use only permitted scope |
| Open English WordNet | Lexical definitions, relations | CC BY 4.0, attribute |
| Tatoeba | Example sentences | Check sentence license and author attribution; audio licenses individually |
| VOA Learning English | Text/audio/transcripts | Permitted original VOA materials with attribution; exclude third-party copyrighted content |
| OpenStax Writing Guide | Writing pedagogy | CC BY-NC-SA; avoid commercial reuse unless authorized |
| Original authored content | Curriculum, explanations, practice | Own rights/permissions verified |
| AI-generated original content | New passages, dialogue, questions and drills | Review quality, originality, factual accuracy and source rights |
| Learner uploads | Personal practice support | Private access, consent and usage restrictions; not shared corpus |

Free access is not permission for commercial redistribution, model training, embedding or adaptation. Do not scrape copyrighted Cambridge books, paid courses or leaked exam questions. Record original URL, author, license, retrieval date, allowed uses, attribution and evidence of authorization. LICENSE_UNKNOWN -> quarantine; never index or publish. License interpretation is operational guidance, not legal advice.

Suggested initial seed: 25 grammar concepts, 500 vocabulary items, 200 grammar exercises, 150 speaking prompts, 50 writing prompts, 30 reading sets, 20 listening sets **as an eventual pilot content target**, not a prerequisite to P0. Start much smaller (e.g. 10 writing prompts, 30 speaking prompts, 10 core skill rules) and expand after expert validation. All content is original or explicitly authorized.

## AI Learning Content Pipeline

```mermaid
flowchart TD
    A[Approved sources and curriculum] --> L[Rights and metadata gate]
    L --> D[Parse and clean]
    D --> V[(Verified knowledge index)]
    V --> G[Content generator]
    G --> Q[Question and answer generation]
    Q --> B[Deterministic validation]
    B --> R[Independent reviewer]
    R --> H{Expert approval}
    H -->|Approved| DB[(Published content bank)]
    H -->|Rejected| X[Repair or retire]
    DB --> P[Personalized delivery]
```

Roles: research, curriculum, content generator, question generator, answer validator, difficulty estimator, reviewer. These are logical roles, not separate model instances or microservices. Generate from structured objectives and approved sources, never imitate protected test items. Review ambiguity, correctness, difficulty, answer evidence, factual claims, duplicated passages, age appropriateness and accessibility. For evaluation tasks require qualified human calibration. Machine-generated tasks are labeled practice, not official test material.

Content state DRAFT → VALIDATING → IN_REVIEW → APPROVED → PUBLISHED → RETIRED. Failed -> REJECTED or new DRAFT version. Only published+licensed items can be delivered. Version immutable published tasks; attempts reference exact version. Emergency revoke invalid content and invalidate affected score assumptions; preserve audit.

Validation examples: MCQ has exactly one correct answer; True/False/Not Given distinguishes contradiction from lack of evidence; answers backed by cited passage; no duplicate option; audio and transcript align; writing/speaking prompts are clear; no official IELTS endorsement claim. AI reviewer is not independent ground truth; subject expert and deterministic checks needed.
