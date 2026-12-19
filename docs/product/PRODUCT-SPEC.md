# Product vision, learning experience and research

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Product vision

BandUp AI là AI Learning Workspace dành cho người học IELTS Academic, ưu tiên người Việt đang ở trình độ khoảng 4.5–6.0 và hướng đến 6.5–7.0. Mục tiêu không phải cung cấp thêm hàng nghìn đề thi mà giúp học viên biết mình yếu ở đâu, học gì tiếp theo, tự sửa lỗi và kiểm chứng sự tiến bộ.

Value proposition: Diagnose → Learn → Practice → Correct → Reassess. Kết hợp trải nghiệm học tiếng Anh tương tác, cá nhân hóa, phản hồi có bằng chứng và luyện thi. Không cam kết tăng band hoặc thay thế điểm thi chính thức.

Định hướng kỹ thuật: Java microservices + agentic AI + event-driven learning + hệ thống AI tự động hóa quy trình phát triển. Frontend và backend có repository độc lập. Solo developer là giả định triển khai.

## User research and problem statement

### Secondary research
| Nguồn | Mẫu | Kết quả liên quan |
|---|---|---|
| IELTS Writing Task 2 in Vietnam (2022) | 200 người trả lời; 86 người viết hai bài | Chủ đề lạ, khó tiếp cận ý tưởng/từ vựng, áp lực thời gian và chất lượng bài |
| IELTS Writing in HCMC (2022) | 205 người tại hai trung tâm | Khó khăn khi viết và nguyên nhân cần giải quyết |
| IELTS Reading in Can Tho (2023) | 89 sinh viên chuyên Anh | Từ vựng và hạn chế thời gian |
| IELTS Speaking in Foreign Trade University (2024) | 120 sinh viên | Thiếu thời gian luyện, phát âm, độ trôi chảy, ngữ pháp |
| IELTS preparation practices (2019) | Hơn 750 thí sinh, hơn 80 quốc gia xuất xứ; 27 phỏng vấn | Trải nghiệm và phương pháp chuẩn bị cần được hiểu sâu |
| IELTS juniors in Vietnam (2024) | 198 học viên 14–18 tuổi; 106 phụ huynh; 35 đơn vị | Rào cản tiếp cận, chi phí và cảm xúc tiêu cực |

Theo Báo Chính phủ dẫn thống kê IELTS Academic năm 2023–2024, thí sinh Việt Nam đạt trung bình Overall 6.2, Reading 6.4, Listening 6.3, Writing 6.0, Speaking 5.7. Đây là dữ liệu lịch sử, không phải thống kê mới nhất; không suy ra nguyên nhân gây điểm thấp chỉ từ các điểm trung bình.

Các mẫu nghiên cứu khác nhau về đối tượng, thời gian và phương pháp; không thể gộp thành tỷ lệ chung. Những khó khăn về học lâu không tăng điểm, thiếu người luyện, thiếu động lực, phản hồi AI không nhất quán là giả thuyết sản phẩm được củng cố một phần bởi phản hồi cộng đồng, cần kiểm chứng trực tiếp.

### Pain points and proposed responses
| Pain point | Solution | Priority hypothesis |
|---|---|---|
| Không biết nguyên nhân chững điểm | Diagnostic, Mistake DNA, Band Gap | P0 |
| Feedback chung chung | Evidence-linked Active Correction | P0 |
| Thiếu đối tác luyện nói | Speaking Examiner, Roleplay | P0 |
| Bí ý tưởng khi viết/nói | Guided Brainstorm | P0 |
| Không biết học gì mỗi ngày | Adaptive Study Planner, Micro Learning | P0 |
| Thiếu vốn từ, nhanh quên | Contextual vocabulary, spaced repetition | P1 |
| Đọc chậm, khó paraphrase | Smart Reading, Evidence Map | P1 |
| Nghe không kịp, bị distractor | Listening replay, Shadowing Studio | P1 |
| Không biết đủ khả năng thi chưa | Exam Readiness, uncertainty | P1 |
| Thiếu kiên trì, nguồn phân tán | Learning Hub, optional quests | P1 |

### Primary research plan
Khảo sát 50–100 người và phỏng vấn 5–10 người thuộc nhóm mục tiêu. Hỏi về band hiện tại/mục tiêu, lịch học, trở ngại, nguồn tài liệu, phương pháp sửa lỗi, lần gần nhất chững điểm, cách nhận feedback, độ tin cậy AI và willingness-to-pay. Không dùng câu hỏi dẫn dắt. Test prototype: tìm bài học hôm nay, hoàn thành bài viết/nói, hiểu feedback, sửa lỗi và chọn bước tiếp theo. Đo task success, time to first lesson và self-reported usefulness. Không tuyên bố đã khảo sát nếu chưa thực hiện.

## User personas and jobs

- Student: cần band phục vụ tốt nghiệp/du học, thời gian học xen kẽ lịch học.
- Working learner: muốn luyện 5–30 phút vào khoảng trống.
- Plateau learner: đã luyện nhiều bài nhưng cần hiểu và khắc phục lỗi lặp lại.
- Content reviewer: người có chuyên môn kiểm định học liệu, đáp án và feedback.
- Admin: vận hành, quản lý nội dung và quyền, không mặc định đọc dữ liệu riêng tư người học.

## Product modules and scope

| Module | Features | Phase |
|---|---|---|
| Onboarding | Goal band, exam type/date optional, study time, interests, diagnostic | P0 |
| Today | Adaptive daily plan, micro learning, one recommended next action | P0 |
| Writing Studio | Writing Task 2, hints, brainstorm, active correction, revision history, rubric feedback | P0 |
| Speaking Studio | Voice recording, transcript, follow-up, roleplay, targeted feedback | P0 |
| Progress | Mistake DNA, skill map, evidence, gap, learning trends and seven-day active study time | P0 |
| Knowledge Hub | Reading vocabulary and contextual flashcards (M10b), scheduled review with Again, Hard, Good or Easy and Grammar lessons with drills (M10e), contextual dictionary planned | P1 |
| Reading Studio | Independent passage questions, evidence review and curated word saves (M10b), timed and assisted modes planned | P1 |
| Listening Studio | Segment playback, transcript, distractor drills, shadowing | P1 |
| Learning Hub | Filtered lessons, grammar playground, sentence builder, contextual practice | P1 |
| Exam Center | Timed mock, exam readiness with uncertainty, review | P2 |
| Real-world Learning | Authorized articles, podcast/transcript import, interest-based lessons | P2 |
| Gamification | Optional quests, mastery, weekly recap, skill unlocks | P2 |
| Content Admin | License registry, draft review, publish/retire/versioning | P0 minimal |

P0 is a pilot: one writing and one speaking vertical slice, useful diagnostic, correction loop, personal profile and planner. Do not build full exam bank or four complete studios before core loop works.

## Core learning experience

```mermaid
flowchart TD
    A[Onboarding and Diagnostic] --> B[Personal Skill Profile]
    B --> C[Daily Learning Plan]
    C --> D[Guided Practice]
    D --> E[Assessment and Evidence]
    E --> F[Mistake DNA]
    F --> G[Targeted Repair Exercise]
    G --> H[Reattempt and Transfer Check]
    H --> B
```

Mistake DNA: associate each detected error with source attempt, exact passage/audio timestamp, category, recurrence, confidence and last reviewed date. Distinguish confirmed errors from uncertain model suggestions. Track correction and successful transfer to a new task, not just repetitions.

Skill Tree: internal mastery indicators for grammar, collocations, argument development, paraphrasing, inference, fluency, pronunciation and more. These are not official IELTS sub-bands. Show insufficient evidence where applicable. Band Gap Analyzer compares estimates with goals, using recent calibrated tasks and uncertainty; no guarantee.

Active Correction: show hint → let learner revise → explain change → provide analogous exercise → reassess. Avoid giving a whole essay immediately. Band Upgrade Studio demonstrates increasingly precise, natural expression, without assigning a band to isolated sentences.

Brainstorm Assistant: use questions and mind maps to develop original arguments. Support user control of hint level. Roleplay uses everyday and academic scenarios; voice recording and consent are explicit.

Micro Learning: choose 5, 15, 30 or 60 minutes; deterministic planner selects due reviews and one high-priority skill within availability. Support skip/reschedule without guilt, and optional reminders.

Vocabulary Galaxy: context, word senses, collocations, examples, audio if licensed, spaced review; generate practice from mistakes. Shadowing: replay and compare utterances; avoid treating accent alone as error.

## Success metrics and business model

Product: attempted vs completed sessions, time-to-first-useful-feedback, correction rate, recurring error reduction on fresh tasks, weekly retention, user understanding of next step. AI: feedback evidence validity, human agreement, error false positives, cost per assessment, latency. Outcomes: measured progression on held-out reviewed tasks, not just AI score. Business hypothesis: free core lessons and feedback with transparent usage limits; optional premium for extended voice/practice and personalized insights. Validate willingness-to-pay before deciding pricing. No promise of band increase.

## Research and official references

- IELTS Writing Task 2 research (2022): https://ielts.org/researchers/our-research/research-reports/vietnamese-ielts-learners-perceptions-of-ielts-writing-task-2-and-their-performance-based-lexical-resource
- HCMC writing research: https://www.i-jte.org/index.php/journal/article/view/141
- Can Tho reading research: https://iiste.org/Journals/index.php/JEP/article/view/61676
- Foreign Trade University speaking research: https://so03.tci-thaijo.org/index.php/jbp/article/view/266263
- IELTS preparation practices: https://ielts.org/researchers/our-research/research-reports/investigating-test-preparation-practices-reducing-risks
- IELTS juniors Vietnam: https://ielts.org/researchers/our-research/research-reports/ielts-juniors-in-vietnam-perceptions-of-learners-parents-and-ielts-preparation-course-providers
- Historical Vietnam statistics: https://baochinhphu.vn/bi-kip-hoc-tot-tieng-anh-gianh-diem-cao-o-ky-thi-ielts-102250112165936927.htm
- IELTS official statistics: https://ielts.org/researchers/our-research/test-statistics
- IELTS scoring: https://ielts.org/take-a-test/your-results/ielts-scoring-in-detail
- IELTS copyright: https://ielts.org/legal/ielts-copyright-and-trade-mark-statement
- OER usage: https://help.oercommons.org/support/solutions/articles/42000120234-usage-rights
- WordNet: https://en-word.net/
- Tatoeba license: https://en.wiki.tatoeba.org/articles/show/using-the-tatoeba-corpus
- VOA usage: https://learningenglish.voanews.com/p/6861.html
- OpenStax Writing Guide: https://openstax.org/books/writing-guide/pages/preface
- GitHub rulesets: https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets

This is a consolidated project blueprint. Source code, prototype, licensed corpus, primary user research, expert grading calibration and running pipeline have not yet been delivered. Decisions may be revised as those are validated.
