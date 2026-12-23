package com.bandup.profile.learning;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.profile.client.ServiceHttp;
import com.bandup.profile.messaging.AssessmentConsumer;
import com.bandup.profile.persistence.AdaptiveStore;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
    properties = {
      "bandup.consumer.enabled=false",
      "bandup.planner.enabled=false",
      "bandup.security.issuer=https://identity.example",
      "bandup.security.jwk-set-uri=https://identity.example/jwks"
    })
@AutoConfigureMockMvc
@Testcontainers
class AdaptiveIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Container static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.2");

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add("KAFKA_BOOTSTRAP_SERVERS", kafka::getBootstrapServers);
  }

  @Autowired AdaptiveStore s;
  @Autowired ProfileProjection projection;
  @Autowired AssessmentConsumer consumer;
  @Autowired AdaptivePlanner planner;
  @Autowired MockMvc mvc;
  @MockitoBean ServiceHttp http;
  final Map<String, Map<String, Object>> results = new ConcurrentHashMap<>();

  @BeforeEach
  void fixture() {
    s.db
        .sql(
            "TRUNCATE vocabulary_card,correction_evidence,skill_achievement,learner_preference,skill_definition,assessment_evidence,mistake,skill_state,processed_events,rejected_events,projection_checkpoint,mistake_transition,transfer_request,learning_plan,plan_task,adaptive_command CASCADE")
        .update();
    results.clear();
    when(http.get(contains("/projection?")))
        .thenAnswer(invocation -> {
          String uri = invocation.getArgument(0);
          String id = uri.substring(uri.indexOf("/assessments/") + 13, uri.indexOf("/projection?"));
          return results.get(id);
        });
  }

  Map<String, Object> result(
      UUID evaluation,
      UUID attempt,
      long revision,
      Instant at,
      String hash,
      boolean correct,
      boolean assisted,
      boolean objective) {
    var context =
        Map.of(
            "contentHash",
            hash,
            "contentVersionId",
            UUID.randomUUID().toString(),
            "mode",
            "INDEPENDENT",
            "assisted",
            assisted,
            "track",
            "Academic",
            "difficulty",
            "A2",
            "submittedAt",
            at.toString(),
            "skillId",
            "grammar.agreement");
    var feedback = new HashMap<String, Object>();
    var coverage = new ArrayList<Map<String, Object>>();
    for (int n = 0; n < 5; n++)
      coverage.add(
          Map.of(
              "questionId",
              "q" + n,
              "skillId",
              "grammar.agreement",
              "patternKey",
              "agreement",
              "reviewed",
              true,
              "answered",
              true,
              "correct",
              correct || n > 0,
              "reviewAfterDays",
              30));
    feedback.put("coverage", coverage);
    feedback.put(
        "findings",
        correct
            ? List.of()
            : List.of(
                Map.of(
                    "id",
                    UUID.randomUUID(),
                    "skillId",
                    "grammar.agreement",
                    "category",
                    "AGREEMENT",
                    "patternKey",
                    "agreement",
                    "quote",
                    "Synthetic learner span A",
                    "critical",
                    false),
                Map.of(
                    "id",
                    UUID.randomUUID(),
                    "skillId",
                    "grammar.agreement",
                    "category",
                    "AGREEMENT",
                    "patternKey",
                    "agreement",
                    "quote",
                    "Synthetic learner span B",
                    "critical",
                    false)));
    var out = new LinkedHashMap<String, Object>();
    out.put("id", evaluation.toString());
    out.put("owner_id", "alice");
    out.put("attempt_id", attempt.toString());
    out.put("revision", revision);
    out.put("submitted_revision", 2);
    out.put("status", "COMPLETED");
    out.put("latestAcceptedRevision", revision);
    out.put("context", context);
    out.put("feedback", feedback);
    out.put("measurement", objective ? "REVIEWED_OBJECTIVE" : "PROVISIONAL_AI");
    return out;
  }

  Map<String, Object> event(Map<String, Object> result) {
    return Map.of(
        "eventId",
        UUID.randomUUID(),
        "type",
        "assessment.completed",
        "schemaVersion",
        1,
        "occurredAt",
        Instant.now().toString(),
        "ownerId",
        result.get("owner_id"),
        "aggregateId",
        result.get("id"),
        "aggregateRevision",
        result.get("revision"),
        "correlationId",
        UUID.randomUUID(),
        "payload",
        Map.of(
            "evaluationId",
            result.get("id"),
            "attemptId",
            result.get("attempt_id"),
            "evaluationRevision",
            result.get("revision"),
            "submittedRevision",
            2,
            "status",
            result.get("status"),
            "scorerVersion",
            "objective-v1",
            "rubricVersion",
            "exact-choice-v1"));
  }

  void apply(Map<String, Object> result) {
    results.put(result.get("id").toString(), result);
    assertTrue(consumer.accept(s.json(event(result)), "alice"));
  }

  org.springframework.test.web.servlet.request.RequestPostProcessor learner(String owner) {
    return jwt().jwt(j -> j.subject(owner)).authorities(new SimpleGrantedAuthority("ROLE_LEARNER"));
  }

  long count(String table) {
    return s.db.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  @Test
  void recommendationsRespectEvidenceOwnershipAndTrack() throws Exception {
    var path = "/api/v1/profile/dashboard";
    mvc.perform(get(path).with(learner("alice")))
        .andExpect(jsonPath("$.nextAction.kind").value("DIAGNOSTIC"));
    mvc.perform(get(path).param("minutes", "7").with(learner("alice"))).andExpect(status().is(422));
    assertEquals(0, count("learning_plan"));
    apply(diagnostic(Instant.now(), false, false, "DIAGNOSTIC"));
    apply(diagnostic(Instant.now(), false, true, "READING"));
    mvc.perform(get(path).with(learner("alice")))
        .andExpect(jsonPath("$.relatedPatterns").isEmpty());
    apply(diagnostic(Instant.now(), false, false, "LISTENING"));
    mvc.perform(get(path).with(learner("alice")))
        .andExpect(jsonPath("$.nextAction.kind").value("GRAMMAR"))
        .andExpect(jsonPath("$.relatedPatterns[0].attemptCount").value(2));
    mvc.perform(get(path).with(learner("other")))
        .andExpect(jsonPath("$.relatedPatterns").isEmpty());
    s.db
        .sql("UPDATE learner_preference SET exam_track='General Training' WHERE owner_id='alice'")
        .update();
    mvc.perform(get(path).with(learner("alice")))
        .andExpect(jsonPath("$.relatedPatterns").isEmpty());
  }

  @Test
  void exhaustedBankAndStaleProjectionDoNotInventLessons() {
    Map<String, Object> empty =
        Map.of("tasks", List.of(), "availability", "NO_ELIGIBLE_REVIEWED_CONTENT");
    assertTrue(
        JourneyService.nextAction(empty, false, 4, List.of(), List.of(), "PROJECTION_PENDING")
            .isEmpty());
    assertEquals(
        "REVIEW_WORDS",
        JourneyService.nextAction(empty, true, 4, List.of(), List.of(), "NO_EVIDENCE")
            .orElseThrow()
            .get("kind"));
    assertEquals(
        "PLAN",
        JourneyService.nextAction(empty, true, 0, List.of(), List.of(), "NO_EVIDENCE")
            .orElseThrow()
            .get("kind"));
    assertEquals(
        "listening",
        JourneyService.nextAction(
                empty, false, 0, List.of(), List.of(Map.of("skill", "READING")), "CURRENT_AS_OF")
            .orElseThrow()
            .get("skillId"));
  }

  @Autowired WritingPatternRepair repair;

  private Map<String, Object> diagnostic(
      Instant at, boolean correct, boolean assisted, String type) {
    var r =
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            at,
            UUID.randomUUID().toString(),
            correct,
            assisted,
            true);
    var context = s.parse(s.json(r.get("context")));
    context.put("contentType", type);
    r.put("context", context);
    return r;
  }

  @Test
  void difficultyOnlyAdvancesForFreshMasteryOnMatchingTrack() {
    var now = Instant.parse("2026-12-17T10:00:00Z");
    Map<String, Object> row = new HashMap<>();
    row.put("skillId", "grammar.tense");
    row.put("comparisonKey", "Academic|B1|exact-choice-v1");
    row.put("lastAssessedAt", now.minusSeconds(1).toString());
    row.put("freshUntil", now.plusSeconds(60).toString());
    row.put("state", "DEVELOPING");
    assertEquals(
        "B1", AdaptivePlanner.preferredLevels(List.of(row), "Academic", now).get("grammar.tense"));
    row.put("state", "MASTERED");
    assertEquals(
        "B2", AdaptivePlanner.preferredLevels(List.of(row), "Academic", now).get("grammar.tense"));
    assertTrue(AdaptivePlanner.preferredLevels(List.of(row), "General", now).isEmpty());
    assertTrue(
        AdaptivePlanner.preferredLevels(List.of(row), "Academic", now.plusSeconds(60)).isEmpty());
  }

  @Test
  void practiceDoesNotEstablishDiagnosticOrMastery() throws Exception {
    apply(diagnostic(Instant.now(), true, false, "READING"));
    apply(diagnostic(Instant.now(), false, false, "LISTENING"));
    var blank = diagnostic(Instant.now(), false, false, "DIAGNOSTIC");
    blank.put(
        "feedback",
        Map.of(
            "findings",
            List.of(),
            "coverage",
            List.of(
                Map.of(
                    "skillId",
                    "grammar.agreement",
                    "patternKey",
                    "agreement",
                    "reviewed",
                    true,
                    "answered",
                    false,
                    "correct",
                    false))));
    apply(blank);
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.baseline").isEmpty())
        .andExpect(jsonPath("$.coverage.length()").value(2))
        .andExpect(jsonPath("$.coverage[0].skill").value("LISTENING"))
        .andExpect(jsonPath("$.coverage[0].independent").value(1))
        .andExpect(jsonPath("$.coverage[0].latestMisses").value(1))
        .andExpect(jsonPath("$.coverage[1].latestMisses").value(0))
        .andExpect(jsonPath("$.scheduledWords").value(0))
        .andExpect(jsonPath("$.practiceSamples.length()").value(2))
        .andExpect(jsonPath("$.practiceSamples[0].skillId").value("listening"))
        .andExpect(jsonPath("$.practiceSamples[1].correct").value(5))
        .andExpect(jsonPath("$.roadmap.phases[0].stage").value("DIAGNOSTIC"));
    assertEquals(0, count("skill_state"));
  }

  @Test
  void roadmapReflectsTheSavedGoalAndExamCalendar() throws Exception {
    apply(diagnostic(Instant.now(), false, false, "DIAGNOSTIC"));
    s.db
        .sql(
            "UPDATE learner_preference SET timezone='Asia/Ho_Chi_Minh',target_band=7.5,daily_minutes=30,exam_date=(now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date+10 WHERE owner_id='alice'")
        .update();
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.roadmap.targetBand").value(7.5))
        .andExpect(jsonPath("$.roadmap.focusSkill").value("grammar.agreement"))
        .andExpect(jsonPath("$.roadmap.phases[0].stage").value("PRACTICE"))
        .andExpect(jsonPath("$.roadmap.phases[0].minutes").value(180))
        .andExpect(jsonPath("$.roadmap.phases[2].minutes").value(60));
    s.db
        .sql(
            "UPDATE learner_preference SET target_band=6.5,official_score=7,daily_minutes=15 WHERE owner_id='alice'")
        .update();
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(jsonPath("$.roadmap.strategy").value("MAINTAIN"))
        .andExpect(jsonPath("$.roadmap.phases[0].minutes").value(60));
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("other")))
        .andExpect(jsonPath("$.coverage").isEmpty())
        .andExpect(jsonPath("$.roadmap").doesNotExist());
  }

  @Test
  void scheduleExcludesExamDayAndKeepsDatedBoundaries() {
    var start = LocalDate.of(2026, 1, 1);
    var exam = start.plusDays(20);
    var plan = JourneyService.schedule(start, start, exam, 30, 7, false, true, null);
    assertEquals("DIAGNOSTIC", plan.phases().getFirst().stage());
    assertEquals(exam.minusDays(1), plan.phases().getLast().end());
    assertEquals(600, plan.phases().stream().mapToLong(JourneyService.Phase::minutes).sum());
    var later = JourneyService.schedule(exam.minusDays(1), start, exam, 30, 7, false, true, null);
    assertEquals("TIMED", later.phases().getFirst().stage());
    assertEquals(30, later.phases().getFirst().minutes());
    assertTrue(
        JourneyService.schedule(exam, start, exam, 30, 7, false, true, null).phases().isEmpty());
    assertEquals(
        "EXPIRED",
        JourneyService.schedule(exam, start, start, 30, 7, false, true, null).dateStatus());
    assertEquals(
        35,
        JourneyService.schedule(start, start, null, 5, 7, false, true, null).phases().stream()
            .mapToLong(JourneyService.Phase::minutes)
            .sum());
  }

  @Test
  void streakUsesFullHistoryAndExpiresOnlyAfterAMissedDay() {
    var today = LocalDate.of(2028, 3, 1);
    var dates = today.minusDays(40).datesUntil(today).toList();
    var activity = JourneyService.activity(today, dates);
    assertEquals(40, activity.currentDays());
    assertEquals(6, activity.recentDates().size());
    assertEquals(7, activity.previousStudyDays());
    var missed = JourneyService.activity(today.plusDays(1), dates);
    assertEquals(0, missed.currentDays());
    assertEquals(40, missed.bestDays());
    assertEquals(0, JourneyService.activity(today, List.of()).studyDays());
    var resumed =
        JourneyService.activity(
            today,
            List.of(today.minusDays(4), today.minusDays(3), today, today, today.plusDays(1)));
    assertEquals(1, resumed.currentDays());
    assertEquals(2, resumed.bestDays());
    assertEquals(3, resumed.studyDays());
  }

  @Test
  void consecutiveStudyWindowsExcludeDuplicatesAndDoNotOverlap() {
    var today = LocalDate.of(2027, 1, 4);
    var days = List.of(14, 13, 13, 7, 6, 0, -1).stream().map(today::minusDays).toList();
    var activity = JourneyService.activity(today, days);
    assertEquals(2, activity.previousStudyDays());
    assertEquals(List.of(today.minusDays(6), today), activity.recentDates());
    assertEquals(5, activity.studyDays());
  }

  @Test
  void dashboardCountsDistinctOwnedStudyDatesWithoutChangingMastery() throws Exception {
    var zone = ZoneId.of("Asia/Ho_Chi_Minh");
    var today = LocalDate.now(zone);
    var midnight = today.minusDays(1).atStartOfDay(zone).toInstant();
    for (int seconds : List.of(-1, 0, 1)) {
      apply(
          result(
              UUID.randomUUID(),
              UUID.randomUUID(),
              1,
              midnight.plusSeconds(seconds),
              "study" + seconds,
              true,
              true,
              true));
    }
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.activity.today").value(today.toString()))
        .andExpect(jsonPath("$.activity.currentDays").value(2))
        .andExpect(jsonPath("$.activity.bestDays").value(2))
        .andExpect(jsonPath("$.activity.studyDays").value(2))
        .andExpect(jsonPath("$.activity.previousStudyDays").value(0))
        .andExpect(jsonPath("$.trend[0].studyDate").value(today.minusDays(1).toString()))
        .andExpect(jsonPath("$.trend[0].submittedAttemptCount").value(2))
        .andExpect(jsonPath("$.trend[0].skillIds.length()").value(1))
        .andExpect(jsonPath("$.trend[0].skillIds[0]").value("grammar.agreement"))
        .andExpect(jsonPath("$.activity.recentDates[0]").value(today.minusDays(2).toString()));
    assertEquals(0, count("skill_achievement"));
    s.db.sql("UPDATE learner_preference SET timezone='UTC' WHERE owner_id='alice'").update();
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(jsonPath("$.activity.studyDays").value(2));
    s.tx.executeWithoutResult(tx -> s.lock("other"));
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("other")))
        .andExpect(jsonPath("$.trend").isEmpty())
        .andExpect(jsonPath("$.activity.studyDays").value(0));
  }

  @Test
  void startingPointUsesOnlyFirstOwnedIndependentDiagnosticOnCurrentTrack() throws Exception {
    var now = Instant.now();
    apply(diagnostic(now.minusSeconds(300), true, true, "DIAGNOSTIC"));
    apply(diagnostic(now.minusSeconds(200), true, false, "TRANSFER"));
    apply(diagnostic(now.minusSeconds(100), false, false, "DIAGNOSTIC"));
    apply(diagnostic(now, true, false, "DIAGNOSTIC"));
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.baseline.length()").value(1))
        .andExpect(jsonPath("$.baseline[0].skillId").value("grammar.agreement"))
        .andExpect(jsonPath("$.baseline[0].correct").value(4))
        .andExpect(jsonPath("$.baseline[0].answered").value(5));
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("other")))
        .andExpect(jsonPath("$.baseline").isEmpty());
    s.db
        .sql("UPDATE learner_preference SET exam_track='General Training' WHERE owner_id='alice'")
        .update();
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(jsonPath("$.baseline").isEmpty());
  }

  @Test
  void writingCategoriesSeparateWithoutGrantingIndependentCredit() throws Exception {
    var r =
        result(
            UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now(), "writing", false, true, false);
    var findings = new ArrayList<Map<String, Object>>();
    for (String criterion :
        List.of(
            "TASK_RESPONSE",
            "COHERENCE_COHESION",
            "LEXICAL_RESOURCE",
            "GRAMMATICAL_RANGE_ACCURACY",
            "TASK_RESPONSE")) {
      findings.add(
          Map.of(
              "id",
              UUID.randomUUID(),
              "skillId",
              "writing.task2",
              "category",
              criterion.replace('_', ' '),
              "criterion",
              criterion,
              "quote",
              "Synthetic sentence"));
    }
    r.put("feedback", Map.of("findings", findings));
    apply(r);
    assertEquals(4, count("mistake"));
    assertEquals(5, count("mistake_evidence"));
    mvc.perform(get("/api/v1/profile/mistakes").with(learner("alice")))
        .andExpect(jsonPath("$.items.length()").value(4))
        .andExpect(
            jsonPath(
                "$.items[*].patternKey",
                org.hamcrest.Matchers.containsInAnyOrder(
                    "task_response",
                    "coherence_cohesion",
                    "lexical_resource",
                    "grammatical_range_accuracy")))
        .andExpect(
            jsonPath(
                "$.items[*].attemptCount",
                org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(1))))
        .andExpect(
            jsonPath(
                "$.items[*].independentAttemptCount",
                org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(0))));
    assertEquals(0, count("skill_achievement"));
    assertEquals(
        "unclassified",
        AdaptiveRules.pattern(
            s.json.valueToTree(
                Map.of(
                    "category", "bad value", "criterion", "UNKNOWN", "skillId", "writing.task2"))));
    assertEquals(
        "word_choice",
        AdaptiveRules.pattern(
            s.json.valueToTree(
                Map.of(
                    "category",
                    "WORD_CHOICE",
                    "criterion",
                    "LEXICAL_RESOURCE",
                    "skillId",
                    "writing.task2"))));
  }

  @Test
  void legacyWritingSplitPreservesCorrectionAndIsIdempotent() throws Exception {
    var r =
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            Instant.now().minusSeconds(30),
            "writing",
            false,
            true,
            false);
    var finding = UUID.randomUUID();
    r.put("feedback", Map.of("findings", List.of()));
    apply(r);
    var original = projection.mistakeId("alice", "writing.task2", "unclassified");
    for (String criterion : List.of("TASK_RESPONSE", "LEXICAL_RESOURCE")) {
      var id = criterion.equals("TASK_RESPONSE") ? finding : UUID.randomUUID();
      var item =
          Map.of(
              "id",
              id,
              "skillId",
              "writing.task2",
              "category",
              criterion.replace('_', ' '),
              "criterion",
              criterion,
              "quote",
              "Legacy quote");
      s.db
          .sql(
              "INSERT INTO mistake_evidence VALUES(:old,:evaluation,:finding,CAST(:body AS jsonb))")
          .param("old", original)
          .param("evaluation", UUID.fromString(r.get("id").toString()))
          .param("finding", id)
          .param("body", s.json(item))
          .update();
    }
    var check = UUID.randomUUID();
    var body = Map.of("assessmentId", r.get("id"), "findingId", finding);
    s.db
        .sql(
            "INSERT INTO correction_evidence(check_id,owner_id,state,body) VALUES(:id,'alice','APPLIED',CAST(:body AS jsonb))")
        .param("id", check)
        .param("body", s.json(body))
        .update();
    s.db
        .sql(
            "INSERT INTO transfer_request(id,owner_id,mistake_id,check_id,source_attempt_id,source_content_hash,due_at) SELECT :id,'alice',id,:check,:attempt,'writing',now() FROM mistake")
        .param("id", UUID.randomUUID())
        .param("check", check)
        .param("attempt", UUID.fromString(r.get("attempt_id").toString()))
        .update();
    projection.mistakeId("alice", "writing.task2", "task_response");
    repair.repair();
    long transitions = count("mistake_transition");
    repair.repair();
    assertEquals(transitions, count("mistake_transition"));
    assertEquals(
        2,
        s.db
            .sql("SELECT count(*) FROM mistake_evidence WHERE mistake_id=:old")
            .param("old", original)
            .query(Integer.class)
            .single());
    UUID target =
        s.db
            .sql("SELECT id FROM mistake WHERE pattern_key='task_response'")
            .query(UUID.class)
            .single();
    mvc.perform(get("/api/v1/profile/mistakes/" + target).with(learner("alice")))
        .andExpect(jsonPath("$.evidence.length()").value(1))
        .andExpect(jsonPath("$.evidence[0].findingId").value(finding.toString()));
    assertEquals(2, count("mistake_evidence"));
    assertEquals(1, count("processed_events"));
    assertEquals(1, count("transfer_request"));
    assertEquals(
        "task_response",
        s.db
            .sql(
                "SELECT pattern_key FROM mistake JOIN transfer_request t ON mistake.id=t.mistake_id WHERE state='REPAIRING'")
            .query(String.class)
            .single());
    assertEquals(
        "DETECTED",
        s.db
            .sql("SELECT state FROM mistake WHERE pattern_key='lexical_resource'")
            .query(String.class)
            .single());
    assertEquals(
        "WITHDRAWN",
        s.db
            .sql("SELECT state FROM mistake WHERE pattern_key='unclassified'")
            .query(String.class)
            .single());
    mvc.perform(get("/api/v1/profile/mistakes").with(learner("bob")))
        .andExpect(jsonPath("$.items.length()").value(0));
  }

  @Test
  void replayConcurrentAndMultipleSpansCountDistinctAttemptsOnly() throws Exception {
    var r =
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            Instant.now().minusSeconds(100),
            "a",
            false,
            false,
            true);
    results.put(r.get("id").toString(), r);
    String body = s.json(event(r));
    try (var pool = Executors.newFixedThreadPool(2)) {
      var a = pool.submit(() -> consumer.accept(body, "alice"));
      var b = pool.submit(() -> consumer.accept(body, "alice"));
      assertTrue(a.get() ^ b.get());
    }
    assertEquals(1, count("assessment_evidence"));
    assertEquals(2, count("mistake_evidence"));
    assertEquals(1, count("processed_events"));
    assertEquals("DETECTED", s.db.sql("SELECT state FROM mistake").query(String.class).single());
    assertEquals(
        1,
        s.db.sql("SELECT (body->>'attemptCount')::int FROM mistake").query(Integer.class).single());
    apply(result(UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now(), "b", false, false, true));
    assertEquals("RECURRING", s.db.sql("SELECT state FROM mistake").query(String.class).single());
  }

  @Test
  void supersessionRemovesOldOccurrencesAndStaleRevisionNeverReappears() {
    UUID attempt = UUID.randomUUID();
    var first =
        result(
            UUID.randomUUID(),
            attempt,
            1,
            Instant.now().minusSeconds(100),
            "a",
            false,
            false,
            true);
    apply(first);
    var replacement = result(UUID.randomUUID(), attempt, 2, Instant.now(), "a", true, false, true);
    apply(replacement);
    assertEquals("WITHDRAWN", s.db.sql("SELECT state FROM mistake").query(String.class).single());
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM assessment_evidence WHERE active")
            .query(Long.class)
            .single());
    assertFalse(consumer.accept(s.json(event(first)), "alice"));
    assertEquals(2, count("assessment_evidence"));
    UUID check = UUID.randomUUID();
    String finding =
        s.json.valueToTree(first.get("feedback")).path("findings").get(0).path("id").asString();
    var step =
        Map.<String, Object>of(
            "id",
            check.toString(),
            "ownerId",
            "alice",
            "attemptId",
            attempt.toString(),
            "assessmentId",
            first.get("id"),
            "findingId",
            finding,
            "passed",
            true,
            "state",
            "COMPLETED");
    var correction =
        Map.<String, Object>of(
            "eventId",
            UUID.randomUUID(),
            "type",
            "correction.completed",
            "schemaVersion",
            1,
            "occurredAt",
            Instant.now().toString(),
            "ownerId",
            "alice",
            "aggregateId",
            attempt.toString(),
            "aggregateRevision",
            1,
            "correlationId",
            check,
            "payload",
            Map.of(
                "checkId",
                check.toString(),
                "assessmentId",
                first.get("id"),
                "findingId",
                finding));
    assertTrue(projection.correction(correction, step));
    assertEquals(
        "SUPERSEDED",
        s.db.sql("SELECT state FROM correction_evidence").query(String.class).single());
    assertEquals(0, count("transfer_request"));
  }

  @Test
  void assistedProvisionalAndRepeatedPromptNeverEstablishMastery() {
    Instant start = Instant.now().minus(Duration.ofDays(6));
    for (int n = 0; n < 4; n++)
      apply(
          result(
              UUID.randomUUID(),
              UUID.randomUUID(),
              1,
              start.plus(Duration.ofDays(n)),
              "same",
              true,
              false,
              true));
    assertEquals(
        "LEARNING",
        s.db.sql("SELECT body->>'state' FROM skill_state").query(String.class).single());
    assertEquals(
        1,
        s.db
            .sql("SELECT (body->>'evidenceCount')::int FROM skill_state")
            .query(Integer.class)
            .single());
    for (int n = 0; n < 4; n++)
      apply(
          result(
              UUID.randomUUID(),
              UUID.randomUUID(),
              1,
              start.plus(Duration.ofDays(n)),
              "assisted" + n,
              true,
              true,
              true));
    assertEquals(
        1,
        s.db
            .sql("SELECT (body->>'evidenceCount')::int FROM skill_state")
            .query(Integer.class)
            .single());
    apply(
        result(
            UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now(), "fake", false, false, false));
    assertEquals(
        1,
        s.db
            .sql("SELECT (body->>'evidenceCount')::int FROM skill_state")
            .query(Integer.class)
            .single());
  }

  @Test
  void freshSpacedReviewedTransferResolvesAndThreeSuccessesEstablishMicroSkillMastery() {
    Instant start = Instant.now().minus(Duration.ofDays(6));
    apply(result(UUID.randomUUID(), UUID.randomUUID(), 1, start, "failure", false, false, true));
    apply(
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            start.plus(Duration.ofDays(1)),
            "fresh1",
            true,
            false,
            true));
    assertEquals("DETECTED", s.db.sql("SELECT state FROM mistake").query(String.class).single());
    apply(
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            start.plus(Duration.ofDays(2)),
            "fresh2",
            true,
            false,
            true));
    assertEquals("RESOLVED", s.db.sql("SELECT state FROM mistake").query(String.class).single());
    assertNotEquals(
        "MASTERED",
        s.db.sql("SELECT body->>'state' FROM skill_state").query(String.class).single());
    apply(
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            start.plus(Duration.ofDays(3)),
            "fresh3",
            true,
            false,
            true));
    assertEquals(
        "MASTERED",
        s.db.sql("SELECT body->>'state' FROM skill_state").query(String.class).single());
    apply(
        result(
            UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now(), "relapse", false, false, true));
    assertEquals("REOPENED", s.db.sql("SELECT state FROM mistake").query(String.class).single());
    assertEquals(
        "REVIEW_DUE",
        s.db.sql("SELECT body->>'state' FROM skill_state").query(String.class).single());
  }

  @Test
  void midnightDoesNotSatisfy24HourSpacingAndDifficultyCannotBeMixed() {
    Instant start = Instant.parse("2026-12-01T16:59:00Z");
    for (int n = 0; n < 3; n++)
      apply(
          result(
              UUID.randomUUID(),
              UUID.randomUUID(),
              1,
              start.plusSeconds(n * 120),
              "fresh" + n,
              true,
              false,
              true));
    assertNotEquals(
        "MASTERED",
        s.db.sql("SELECT body->>'state' FROM skill_state").query(String.class).single());
  }

  @Test
  void failedAssessmentRetainsAcceptedEvidenceAndNoZeroScoreIsInvented() {
    var r = result(UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now(), "a", false, false, true);
    apply(r);
    var failed = new HashMap<>(r);
    failed.put("id", UUID.randomUUID().toString());
    failed.put("revision", 2);
    failed.put("status", "FAILED");
    var e = new HashMap<>(event(failed));
    e.put("type", "assessment.failed");
    results.put(failed.get("id").toString(), failed);
    assertTrue(consumer.accept(s.json(e), "alice"));
    assertEquals(1, count("assessment_evidence"));
    assertEquals(
        "ASSESSMENT_FAILED",
        s.db.sql("SELECT last_error FROM projection_checkpoint").query(String.class).single());
  }

  @Test
  void realKafkaRetryAfterOutageAndDuplicateDeliveryAppliesOnce() throws Exception {
    var r =
        result(UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now(), "kafka", false, false, true);
    results.put(r.get("id").toString(), r);
    String body = s.json(event(r));
    var props = new Properties();
    props.put("bootstrap.servers", kafka.getBootstrapServers());
    props.put(
        "key.serializer", org.apache.kafka.common.serialization.StringSerializer.class.getName());
    props.put(
        "value.serializer", org.apache.kafka.common.serialization.StringSerializer.class.getName());
    try (var producer =
        new org.apache.kafka.clients.producer.KafkaProducer<String, String>(props)) {
      producer
          .send(
              new org.apache.kafka.clients.producer.ProducerRecord<>(
                  "bandup.assessment.events.v1", "alice", body))
          .get();
      producer
          .send(
              new org.apache.kafka.clients.producer.ProducerRecord<>(
                  "bandup.assessment.events.v1", "alice", body))
          .get();
    }
    when(http.get(contains("/projection?")))
        .thenThrow(AdaptiveStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic outage"));
    for (int n = 0; n < 8; n++) consumer.poll();
    assertEquals(0, count("processed_events"));
    when(http.get(contains("/projection?"))).thenReturn(r);
    long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
    while (count("processed_events") == 0 && System.nanoTime() < until) consumer.poll();
    consumer.poll();
    assertEquals(1, count("processed_events"));
    assertEquals(1, count("assessment_evidence"));
  }

  @Test
  void planBankUpdatesChangedSkillsAndPreservesUnchangedRows() {
    var root = Map.of("id", "grammar", "label", "Grammar", "objective", "Use grammar");
    var child =
        Map.of(
            "id",
            "grammar.tense",
            "parent_id",
            "grammar",
            "label",
            "Tenses",
            "objective",
            "Choose tense");
    var changed = new HashMap<>(child);
    changed.put("label", "Verb tense");
    when(http.get(contains("/internal/content/plan-bank")))
        .thenReturn(Map.of("items", List.of(), "skills", List.of(child, root)))
        .thenReturn(Map.of("items", List.of(), "skills", List.of(root, changed)));
    planner.create("alice", UUID.randomUUID(), 15);
    String version = "SELECT xmin::text FROM skill_definition WHERE id='grammar'";
    var original = s.db.sql(version).query(String.class).single();
    planner.create("bob", UUID.randomUUID(), 15);
    assertEquals(original, s.db.sql(version).query(String.class).single());
    assertEquals(
        "Verb tense",
        s.db
            .sql(
                "SELECT label FROM skill_definition WHERE id='grammar.tense' AND parent_id='grammar'")
            .query(String.class)
            .single());
  }

  @Test
  void setupPlanRequiresCompletedCurrentPreferencesAndPreservesExistingPlan() throws Exception {
    when(http.get(contains("/internal/content/plan-bank")))
        .thenReturn(Map.of("items", List.of(), "skills", List.of()));
    mvc.perform(get("/api/v1/profile/me").with(learner("alice"))).andExpect(status().isOk());
    s.db
        .sql("UPDATE learner_preference SET revision=5,daily_minutes=15 WHERE owner_id='alice'")
        .update();
    assertThrows(
        com.bandup.profile.exception.ProfileProblem.class,
        () -> planner.create("alice", UUID.randomUUID(), 15, 5L));
    s.db
        .sql("UPDATE learner_preference SET onboarding_completed_at=now() WHERE owner_id='alice'")
        .update();
    assertThrows(
        com.bandup.profile.exception.ProfileProblem.class,
        () -> planner.create("alice", UUID.randomUUID(), 15, 4L));
    assertThrows(
        com.bandup.profile.exception.ProfileProblem.class,
        () -> planner.create("alice", UUID.randomUUID(), 30, 5L));
    assertEquals(0, count("learning_plan"));
    var key = UUID.randomUUID();
    var plan = planner.create("alice", key, 15, 5L);
    assertEquals(plan.get("id"), planner.create("alice", key, 15, 5L).get("id"));
    s.db.sql("UPDATE learner_preference SET revision=6 WHERE owner_id='alice'").update();
    var same = planner.create("alice", UUID.randomUUID(), 15, 6L);
    assertEquals(plan.get("version"), same.get("version"));
    assertEquals(plan.get("id"), same.get("id"));
    assertEquals(1, count("learning_plan"));
  }

  @Test
  void readingTodaysPlanDoesNotCreatePreferences() throws Exception {
    mvc.perform(get("/api/v1/profile/plans/today?minutes=15").with(learner("new")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.availability").value("NOT_GENERATED"));
    assertEquals(0, count("learner_preference"));
  }

  @Test
  void noDataOwnershipManualMasteryAndContextBindingAreEnforced() throws Exception {
    mvc.perform(get("/api/v1/profile/plans/today?minutes=999").with(learner("new")))
        .andExpect(status().is(422));
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("new")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.skills.items").isEmpty())
        .andExpect(jsonPath("$.projection.status").value("NO_EVIDENCE"));
    mvc.perform(get("/api/v1/profile/mistakes/" + UUID.randomUUID()).with(learner("other")))
        .andExpect(status().isNotFound());
    mvc.perform(post("/api/v1/profile/skills/grammar.agreement/mastery").with(learner("alice")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("MASTERY_EVIDENCE_INSUFFICIENT"));
    mvc.perform(get("/internal/profile/learner-context").with(learner("alice")))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/internal/profile/learner-context")
                .with(
                    jwt()
                        .jwt(j -> j.claim("azp", "other"))
                        .authorities(new SimpleGrantedAuthority("PERM_LEARNER_CONTEXT"))))
        .andExpect(status().isForbidden());
  }

  @Test
  void malformedKeyNullAndFractionalRevisionAreQuarantinedWithoutPrivatePayload() {
    assertFalse(consumer.accept(null, "alice"));
    assertFalse(consumer.accept("{private-test-marker}", "alice"));
    var r = result(UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now(), "a", true, false, true);
    assertFalse(consumer.accept(s.json(event(r)), "bob"));
    var e = new HashMap<>(event(r));
    e.put("aggregateRevision", 1.5);
    assertFalse(consumer.accept(s.json(e), "alice"));
    assertEquals(4, count("rejected_events"));
    assertFalse(
        s.rows("SELECT to_jsonb(e)::text FROM rejected_events e", Map.of())
            .toString()
            .contains("private-test-marker"));
  }

  @Test
  void plansFitAllDurationsAndRefreshPreservesStartedCompletedWorkAndTimezone() throws Exception {
    var items = new ArrayList<Map<String, Object>>();
    for (int minutes : List.of(5, 15, 30, 60))
      items.add(
          Map.of(
              "id",
              UUID.randomUUID(),
              "versionId",
              UUID.randomUUID(),
              "revision",
              1,
              "contentHash",
              "bank" + minutes,
              "type",
              "DIAGNOSTIC",
              "skillId",
              "grammar.agreement",
              "title",
              "Synthetic " + minutes,
              "minutes",
              minutes,
              "difficulty",
              "A2",
              "prerequisites",
              List.of()));
    when(http.get(contains("/internal/content/plan-bank")))
        .thenReturn(
            Map.of(
                "items",
                items,
                "skills",
                List.of(
                    Map.of(
                        "id",
                        "grammar.agreement",
                        "label",
                        "Agreement",
                        "objective",
                        "Synthetic reviewed skill"))));
    UUID keep = null;
    for (int minutes : List.of(5, 15, 30, 60)) {
      var p = planner.create("alice", UUID.randomUUID(), minutes);
      var tasks = s.json.valueToTree(p.get("tasks"));
      assertEquals(1, tasks.size());
      assertEquals(minutes, tasks.get(0).path("minutes").asInt());
      var again = planner.create("alice", UUID.randomUUID(), minutes);
      assertEquals(p.get("id"), again.get("id"));
      assertEquals(1, s.json.valueToTree(again.get("tasks")).size());
      mvc.perform(
              get("/api/v1/profile/dashboard")
                  .param("minutes", String.valueOf(minutes))
                  .with(learner("alice")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.nextAction.kind").value("START"))
          .andExpect(jsonPath("$.nextAction.planId").value(p.get("id").toString()));
      if (minutes == 15) keep = UUID.fromString(p.get("id").toString());
    }
    assertNotNull(keep);
    s.db
        .sql("UPDATE plan_task SET state='ACTIVE',attempt_id=:attempt WHERE plan_id=:plan")
        .param("attempt", UUID.randomUUID())
        .param("plan", keep)
        .update();
    s.db.sql("UPDATE learner_preference SET revision=revision+1 WHERE owner_id='alice'").update();
    planner.create("alice", UUID.randomUUID(), 15);
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(jsonPath("$.nextAction.kind").value("RESUME"))
        .andExpect(jsonPath("$.nextAction.attemptId").isNotEmpty());
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM plan_task WHERE plan_id=:plan AND state='ACTIVE'")
            .param("plan", keep)
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM plan_task WHERE plan_id=:plan AND state<>'REPLACED'")
            .param("plan", keep)
            .query(Long.class)
            .single());
    mvc.perform(get("/api/v1/profile/plans/" + keep).with(learner("bob")))
        .andExpect(status().isNotFound());
    s.db
        .sql(
            "UPDATE learner_preference SET timezone='UTC+14:00',revision=revision+1 WHERE owner_id='alice'")
        .update();
    var p = planner.create("alice", UUID.randomUUID(), 5);
    assertEquals(LocalDate.now(ZoneId.of("UTC+14:00")).toString(), p.get("studyDate"));
  }

  @Test
  void verifiedAssistedCorrectionSchedulesOneTransferAndNeverMastery() {
    var r =
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            Instant.now().minusSeconds(10),
            "source",
            false,
            false,
            false);
    apply(r);
    var finding =
        s.json.valueToTree(r.get("feedback")).path("findings").get(0).path("id").asString();
    UUID check = UUID.randomUUID();
    var step =
        Map.<String, Object>of(
            "id",
            check.toString(),
            "ownerId",
            "alice",
            "attemptId",
            r.get("attempt_id"),
            "assessmentId",
            r.get("id"),
            "findingId",
            finding,
            "passed",
            true,
            "state",
            "COMPLETED");
    var event =
        Map.<String, Object>of(
            "eventId",
            UUID.randomUUID(),
            "type",
            "correction.completed",
            "schemaVersion",
            1,
            "occurredAt",
            Instant.now().toString(),
            "ownerId",
            "alice",
            "aggregateId",
            r.get("attempt_id"),
            "aggregateRevision",
            1,
            "correlationId",
            check,
            "payload",
            Map.of("checkId", check.toString(), "assessmentId", r.get("id"), "findingId", finding));
    assertTrue(projection.correction(event, step));
    assertFalse(projection.correction(event, step));
    assertEquals(1, count("transfer_request"));
    assertEquals("REPAIRING", s.db.sql("SELECT state FROM mistake").query(String.class).single());
    assertEquals(0, count("skill_state"));
    var second = new HashMap<>(event);
    second.put("eventId", UUID.randomUUID());
    UUID other = UUID.randomUUID();
    second.put(
        "payload",
        Map.of("checkId", other.toString(), "assessmentId", r.get("id"), "findingId", finding));
    var another = new HashMap<>(step);
    another.put("id", other.toString());
    assertTrue(projection.correction(second, another));
    assertEquals(1, count("transfer_request"));
  }

  @Test
  void contextRequiresMatchingOwnedJobAndAttemptAndNeverReturnsQuotesOrOtherOwner()
      throws Exception {
    UUID attempt = UUID.randomUUID(), job = UUID.randomUUID();
    when(http.get(contains("/context-binding")))
        .thenReturn(
            Map.of(
                "jobId",
                job.toString(),
                "ownerId",
                "alice",
                "attemptId",
                attempt.toString(),
                "purpose",
                "COACH"));
    when(http.get(contains("/internal/practice/relationships/")))
        .thenReturn(
            Map.of(
                "id",
                attempt.toString(),
                "ownerId",
                "alice",
                "mode",
                "GUIDED",
                "skillId",
                "writing.task2"));
    var service =
        jwt()
            .jwt(j -> j.claim("azp", "ai-tutor-worker"))
            .authorities(new SimpleGrantedAuthority("PERM_LEARNER_CONTEXT"));
    s.db
        .sql(
            "INSERT INTO learner_preference(owner_id, preferred_language) VALUES ('alice','vi') ON CONFLICT(owner_id) DO UPDATE SET preferred_language='vi'")
        .update();
    mvc.perform(
            get("/internal/profile/learner-context")
                .param("ownerId", "alice")
                .param("attemptId", attempt.toString())
                .param("jobId", job.toString())
                .param("purpose", "COACH")
                .with(service))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptId").value(attempt.toString()))
        .andExpect(jsonPath("$.preferredLanguage").value("vi"))
        .andExpect(jsonPath("$.projection.status").value("NO_EVIDENCE"))
        .andExpect(jsonPath("$.ownerId").doesNotExist());
    mvc.perform(
            get("/internal/profile/learner-context")
                .param("ownerId", "bob")
                .param("attemptId", attempt.toString())
                .param("jobId", job.toString())
                .param("purpose", "COACH")
                .with(service))
        .andExpect(status().isForbidden());
  }

  @Test
  void staleEvidenceAndDifferentDifficultyNeverSilentlyGrantMastery() {
    for (int n = 0; n < 3; n++)
      apply(
          result(
              UUID.randomUUID(),
              UUID.randomUUID(),
              1,
              Instant.now().minus(Duration.ofDays(65 - n)),
              "old" + n,
              true,
              false,
              true));
    assertEquals(
        "REVIEW_DUE",
        s.db.sql("SELECT body->>'state' FROM skill_state").query(String.class).single());
    s.db
        .sql(
            "TRUNCATE assessment_evidence,mistake,skill_state,processed_events,projection_checkpoint CASCADE")
        .update();
    for (int n = 0; n < 3; n++) {
      var r =
          result(
              UUID.randomUUID(),
              UUID.randomUUID(),
              1,
              Instant.now().minus(Duration.ofDays(5 - n)),
              "level" + n,
              true,
              false,
              true);
      var c = new HashMap<>(s.parse(s.json(r.get("context"))));
      c.put("difficulty", "level" + n);
      r.put("context", c);
      apply(r);
    }
    assertEquals(3, count("skill_state"));
    assertEquals(
        0L,
        s.db
            .sql("SELECT count(*) FROM skill_state WHERE body->>'state'='MASTERED'")
            .query(Long.class)
            .single());
  }

  @Test
  void dailyMissionResumesActiveWorkAndCountsOnlyAssignedMinutes() {
    var summary =
        AdaptivePlanner.mission(
            List.of(
                Map.of("id", "ready", "state", "READY", "minutes", 5),
                Map.of("id", "done", "state", "COMPLETED", "minutes", 10),
                Map.of("id", "skip", "state", "SKIPPED", "minutes", 10),
                Map.of("id", "active", "state", "ACTIVE", "minutes", 15)));
    assertEquals(
        Map.of(
            "nextTaskId",
            "active",
            "plannedMinutes",
            30,
            "completedMinutes",
            10,
            "skippedTasks",
            1),
        summary);
    assertNull(AdaptivePlanner.mission(List.of()).get("nextTaskId"));
  }

  @Test
  void planCannotCompleteWithoutAcceptedOutcomeAndSkippedTasksDoNotGainMastery() throws Exception {
    UUID plan = UUID.randomUUID(), task = UUID.randomUUID();
    s.tx.executeWithoutResult(tx -> {
      s.lock("alice");
      s.db
          .sql(
              "INSERT INTO learning_plan(id,owner_id,study_date,timezone,duration,input_hash,policy_version,availability) VALUES(:id,'alice',current_date,'UTC',5,'test','adaptive-v1','AVAILABLE')")
          .param("id", plan)
          .update();
      s.db
          .sql(
              "INSERT INTO plan_task(id,plan_id,content_version_id,body,minutes,state,attempt_id) VALUES(:id,:plan,:content,'{}',5,'ACTIVE',:attempt)")
          .param("id", task)
          .param("plan", plan)
          .param("content", UUID.randomUUID())
          .param("attempt", UUID.randomUUID())
          .update();
    });
    mvc.perform(
            post("/api/v1/profile/plans/" + plan + "/tasks/" + task + "/complete")
                .with(learner("alice"))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":1}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("MASTERY_EVIDENCE_INSUFFICIENT"));
    var skipped = planner.action("alice", UUID.randomUUID(), plan, task, 1, false);
    assertEquals(
        "SKIPPED", s.json.valueToTree(skipped.get("tasks")).get(0).path("state").asString());
    assertNull(s.json.valueToTree(skipped).at("/mission/nextTaskId").asString(null));
    assertEquals(1, s.json.valueToTree(skipped).at("/mission/skippedTasks").asInt());
    assertEquals(0, count("skill_state"));
  }

  @Test
  void correctionBeforeAssessmentIsRetainedAndReconcilesExactlyOnce() {
    var r =
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            Instant.now().minusSeconds(10),
            "source",
            false,
            false,
            false);
    String finding =
        s.json.valueToTree(r.get("feedback")).path("findings").get(0).path("id").asString();
    UUID check = UUID.randomUUID();
    var step =
        Map.<String, Object>of(
            "id",
            check.toString(),
            "ownerId",
            "alice",
            "attemptId",
            r.get("attempt_id"),
            "assessmentId",
            r.get("id"),
            "findingId",
            finding,
            "passed",
            true,
            "state",
            "COMPLETED");
    var event =
        Map.<String, Object>of(
            "eventId",
            UUID.randomUUID(),
            "type",
            "correction.completed",
            "schemaVersion",
            1,
            "occurredAt",
            Instant.now().toString(),
            "ownerId",
            "alice",
            "aggregateId",
            r.get("attempt_id"),
            "aggregateRevision",
            1,
            "correlationId",
            check,
            "payload",
            Map.of("checkId", check.toString(), "assessmentId", r.get("id"), "findingId", finding));
    assertTrue(projection.correction(event, step));
    assertEquals(0, count("transfer_request"));
    assertEquals(
        "PENDING", s.db.sql("SELECT state FROM correction_evidence").query(String.class).single());
    apply(r);
    assertEquals(
        "APPLIED", s.db.sql("SELECT state FROM correction_evidence").query(String.class).single());
    assertEquals(1, count("transfer_request"));
    assertEquals("REPAIRING", s.db.sql("SELECT state FROM mistake").query(String.class).single());
    assertFalse(projection.correction(event, step));
    assertEquals(1, count("transfer_request"));
  }

  @Test
  void repeatNeedsDistinctIndependentAttemptsForThisOwnerAndTrack() {
    apply(diagnostic(Instant.now().minusSeconds(300), false, false, "DIAGNOSTIC"));
    assertEquals(false, planner.dueMistakes("alice", "Academic").getFirst().get("repeated"));
    apply(diagnostic(Instant.now(), false, false, "DIAGNOSTIC"));
    assertEquals(true, planner.dueMistakes("alice", "Academic").getFirst().get("repeated"));
    assertTrue(planner.dueMistakes("bob", "Academic").isEmpty());
    assertTrue(planner.dueMistakes("alice", "General Training").isEmpty());
  }

  @Test
  void unfinishedLessonBreaksTiesOnlyInsideBudgetAndEligibleBank() {
    var version = UUID.randomUUID();
    var lesson =
        Map.of(
            "versionId",
            version,
            "type",
            "DIAGNOSTIC",
            "minutes",
            5,
            "contentHash",
            "old",
            "skillId",
            "grammar.agreement");
    var other = new HashMap<String, Object>(lesson);
    other.put("versionId", new UUID(0, 1));
    other.put("contentHash", "other");
    when(http.get(contains("/internal/content/plan-bank")))
        .thenReturn(Map.of("items", List.of(lesson), "skills", List.of()))
        .thenReturn(Map.of("items", List.of(other, lesson), "skills", List.of()))
        .thenReturn(Map.of("items", List.of(other), "skills", List.of()));
    planner.create("alice", UUID.randomUUID(), 5);
    s.db.sql("UPDATE learning_plan SET study_date=study_date-1 WHERE owner_id='alice'").update();
    var today = s.json.valueToTree(planner.create("alice", UUID.randomUUID(), 5));
    assertTrue(today.at("/tasks/0/content/continuedFromYesterday").asBoolean());
    assertEquals(version.toString(), today.at("/tasks/0/content/versionId").asString());
    var refreshed = s.json.valueToTree(planner.create("alice", UUID.randomUUID(), 5));
    assertEquals("other", refreshed.at("/tasks/0/content/contentHash").asString());
  }

  @Test
  void existingBaselineSelectsTransferRatherThanRepeatingDiagnostic() {
    apply(
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            Instant.now(),
            "diagnostic-used",
            false,
            false,
            true));
    var diagnostic =
        Map.<String, Object>of(
            "id",
            UUID.randomUUID(),
            "versionId",
            UUID.randomUUID(),
            "revision",
            1,
            "contentHash",
            "new-diagnostic",
            "type",
            "DIAGNOSTIC",
            "skillId",
            "grammar.agreement",
            "title",
            "Synthetic repeat diagnostic",
            "minutes",
            15,
            "difficulty",
            "A2",
            "prerequisites",
            List.of());
    var transfer = new HashMap<>(diagnostic);
    transfer.put("type", "TRANSFER");
    transfer.put("id", UUID.randomUUID());
    transfer.put("versionId", UUID.randomUUID());
    transfer.put("contentHash", "new-transfer");
    transfer.put("minutes", 5);
    when(http.get(contains("/internal/content/plan-bank")))
        .thenReturn(Map.of("items", List.of(diagnostic, transfer), "skills", List.of()));
    var p = planner.create("alice", UUID.randomUUID(), 15);
    assertEquals(1, s.json.valueToTree(p.get("tasks")).size());
    assertEquals(
        "TRANSFER",
        s.json.valueToTree(p.get("tasks")).get(0).path("content").path("type").asString());
  }

  @Test
  void skippedMissionReplansOnceWithoutReschedulingSkippedContent() {
    var first =
        Map.of(
            "versionId",
            UUID.randomUUID(),
            "type",
            "DIAGNOSTIC",
            "minutes",
            5,
            "contentHash",
            "first",
            "skillId",
            "grammar.agreement");
    var other =
        Map.of(
            "versionId",
            UUID.randomUUID(),
            "type",
            "DIAGNOSTIC",
            "minutes",
            5,
            "contentHash",
            "other",
            "skillId",
            "grammar.agreement");
    when(http.get(contains("/internal/content/plan-bank")))
        .thenReturn(Map.of("items", List.of(first, other), "skills", List.of()));
    var initial = s.json.valueToTree(planner.create("alice", UUID.randomUUID(), 5));
    UUID plan = UUID.fromString(initial.path("id").asString());
    UUID task = UUID.fromString(initial.at("/mission/nextTaskId").asString());
    UUID key = UUID.randomUUID();
    var skipped = planner.action("alice", key, plan, task, 1, false);
    assertEquals(true, skipped.get("refreshPending"));
    planner.refresh();
    var updated = s.json.valueToTree(planner.today("alice", 5));
    assertFalse(updated.path("refreshPending").asBoolean());
    assertEquals(1, updated.at("/mission/skippedTasks").asInt());
    assertEquals(5, updated.at("/mission/plannedMinutes").asInt());
    assertEquals(0, updated.at("/mission/completedMinutes").asInt());
    assertEquals("READY", updated.at("/tasks/1/state").asString());
    assertNotEquals(
        initial.at("/tasks/0/content/contentHash"), updated.at("/tasks/1/content/contentHash"));
    assertEquals(updated.at("/tasks/1/id"), updated.at("/mission/nextTaskId"));
    planner.action("alice", key, plan, task, 1, false);
    planner.refresh();
    assertEquals(updated, s.json.valueToTree(planner.today("alice", 5)));
    planner.action(
        "alice",
        UUID.randomUUID(),
        plan,
        UUID.fromString(updated.at("/mission/nextTaskId").asString()),
        updated.path("version").asLong(),
        false);
    planner.refresh();
    var exhausted = s.json.valueToTree(planner.today("alice", 5));
    assertTrue(exhausted.at("/mission/nextTaskId").isNull());
    assertEquals("NO_ELIGIBLE_REVIEWED_CONTENT", exhausted.path("availability").asString());
    assertEquals(2, exhausted.at("/mission/skippedTasks").asInt());
  }

  @Test
  void refreshBoundsTheBurstAndSkipsFailedWorkUntilDue() {
    Map<String, Object> bank = Map.of("items", List.of(), "skills", List.of());
    when(http.get(contains("/internal/content/plan-bank"))).thenReturn(bank);
    for (int i = 0; i < 15; i++) planner.create("learner-" + i, UUID.randomUUID(), 15);
    s.db
        .sql(
            """
            UPDATE learning_plan SET needs_refresh=true,refresh_after=CASE
              WHEN owner_id='learner-0' THEN now()-interval '1 minute' ELSE now() END
            """)
        .update();
    clearInvocations(http);
    doThrow(new IllegalStateException("Content unavailable"))
        .doReturn(bank)
        .when(http)
        .get(contains("/internal/content/plan-bank"));
    planner.refresh();
    verify(http, atMost(12)).get(contains("/internal/content/plan-bank"));
    assertTrue(
        s.db
            .sql(
                "SELECT needs_refresh AND refresh_after>now() FROM learning_plan WHERE owner_id='learner-0'")
            .query(Boolean.class)
            .single());
    assertTrue(
        s.db
                .sql("SELECT count(*) FROM learning_plan WHERE needs_refresh")
                .query(Integer.class)
                .single()
            >= 4);
    for (int i = 0; i < 15; i++) planner.refresh();
    assertEquals(
        1,
        s.db
            .sql("SELECT count(*) FROM learning_plan WHERE needs_refresh")
            .query(Integer.class)
            .single());
    s.db.sql("UPDATE learning_plan SET refresh_after=now() WHERE needs_refresh").update();
    planner.refresh();
    assertEquals(
        0,
        s.db
            .sql("SELECT count(*) FROM learning_plan WHERE needs_refresh")
            .query(Integer.class)
            .single());
    assertEquals(15, count("learning_plan"));
  }

  @Test
  void failureDoesNotPostponeNewerEvidenceOrRefreshTheNextLocalDay() {
    Map<String, Object> bank = Map.of("items", List.of(), "skills", List.of());
    when(http.get(contains("/internal/content/plan-bank"))).thenReturn(bank);
    planner.create("alice", UUID.randomUUID(), 15);
    s.db
        .sql("UPDATE learning_plan SET needs_refresh=true,refresh_after=now()-interval '1 minute'")
        .update();
    doAnswer(
            call -> {
              s.db.sql("UPDATE learning_plan SET refresh_after=now()").update();
              throw new IllegalStateException("Late failure");
            })
        .doAnswer(call -> {
          s.db.sql("UPDATE learning_plan SET study_date=study_date-1").update();
          return bank;
        })
        .when(http)
        .get(contains("/internal/content/plan-bank"));
    planner.refresh();
    assertTrue(
        s.db
            .sql("SELECT needs_refresh AND refresh_after<=now() FROM learning_plan")
            .query(Boolean.class)
            .single());
    planner.refresh();
    assertEquals(1, count("learning_plan"));
    assertTrue(s.db.sql("SELECT needs_refresh FROM learning_plan").query(Boolean.class).single());
  }

  @Test
  void projectionAutomaticallyRefreshesFutureTasksWithoutClientRegeneration() {
    var diagnostic =
        Map.<String, Object>of(
            "id",
            UUID.randomUUID(),
            "versionId",
            UUID.randomUUID(),
            "revision",
            1,
            "contentHash",
            "diagnostic",
            "type",
            "DIAGNOSTIC",
            "skillId",
            "grammar.agreement",
            "title",
            "Synthetic diagnostic",
            "minutes",
            15,
            "difficulty",
            "A2",
            "prerequisites",
            List.of());
    var transfer = new HashMap<>(diagnostic);
    transfer.put("id", UUID.randomUUID());
    transfer.put("versionId", UUID.randomUUID());
    transfer.put("contentHash", "transfer");
    transfer.put("type", "TRANSFER");
    transfer.put("minutes", 5);
    when(http.get(contains("/internal/content/plan-bank")))
        .thenReturn(Map.of("items", List.of(diagnostic, transfer), "skills", List.of()));
    var before = planner.create("alice", UUID.randomUUID(), 15);
    apply(
        result(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            Instant.now(),
            "new-baseline",
            false,
            false,
            true));
    assertTrue(
        s.db
            .sql("SELECT needs_refresh FROM learning_plan WHERE id=:id")
            .param("id", UUID.fromString(before.get("id").toString()))
            .query(Boolean.class)
            .single());
    planner.refresh();
    var after = planner.read("alice", UUID.fromString(before.get("id").toString()));
    assertEquals(
        "TRANSFER",
        s.json.valueToTree(after.get("tasks")).get(0).path("content").path("type").asString());
    assertFalse((Boolean) after.get("refreshPending"));
    assertTrue(
        ((Number) after.get("version")).longValue() > ((Number) before.get("version")).longValue());
  }

  @Test
  void readingCardsAreOwnedAndIdempotent() throws Exception {
    var id = UUID.randomUUID().toString();
    var word =
        Map.of(
            "lemma",
            "Library",
            "sense",
            "a collection",
            "context",
            "The library opened.",
            "topic",
            "Books",
            "ipa",
            "/ˈlaɪbrəri/",
            "collocation",
            "local library");
    results.put(
        id,
        Map.of(
            "owner_id",
            "alice",
            "id",
            id,
            "status",
            "COMPLETED",
            "context",
            Map.of("contentType", "READING", "contentVersionId", UUID.randomUUID()),
            "feedback",
            Map.of("vocabulary", List.of(word))));
    when(http.call(eq("POST"), endsWith("/reading-availability"), any()))
        .thenAnswer(i -> Map.of(((List<?>) i.getArgument(2)).getFirst().toString(), true));
    String url = "/api/v1/profile/vocabulary";
    String body = s.json(Map.of("evaluationId", id, "index", 0));
    for (boolean first : List.of(true, false))
      mvc.perform(post(url).with(learner("alice")).contentType("application/json").content(body))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.created").value(first));
    mvc.perform(post(url).with(learner("bob")).contentType("application/json").content(body))
        .andExpect(status().isNotFound());
    mvc.perform(get(url).with(learner("bob"))).andExpect(jsonPath("$.items.length()").value(0));
    mvc.perform(get(url).with(learner("alice")))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].lemma").value("library"))
        .andExpect(jsonPath("$.items[0].origin").value("REVIEWED_READING"))
        .andExpect(jsonPath("$.items[0].collocation").value("local library"));
    String note =
        s.json(
            Map.of(
                "origin",
                "LISTENING",
                "lemma",
                "library",
                "sense",
                "a collection",
                "context",
                "Our library."));
    mvc.perform(
            post(url + "/notes")
                .with(learner("alice"))
                .contentType("application/json")
                .content(note))
        .andExpect(jsonPath("$.created").value(true));
    mvc.perform(post(url).with(learner("alice")).contentType("application/json").content(body))
        .andExpect(jsonPath("$.created").value(false));
    mvc.perform(get(url).with(learner("alice"))).andExpect(jsonPath("$.items.length()").value(2));
  }

  @Test
  void personalCardsStayPrivateAndUseScheduledReviews() throws Exception {
    String base = "/api/v1/profile/vocabulary";
    for (String origin : List.of("READING", "LISTENING", "WRITING", "SPEAKING")) {
      String body =
          s.json(
              Map.of(
                  "origin",
                  origin,
                  "lemma",
                  "repair",
                  "sense",
                  "fix in " + origin,
                  "context",
                  "We repair bikes.",
                  "topic",
                  "Tools",
                  "ipa",
                  "/rɪˈpeə/",
                  "collocation",
                  "repair a bike"));
      for (boolean created : List.of(true, false))
        mvc.perform(
                post(base + "/notes")
                    .with(learner("alice"))
                    .contentType("application/json")
                    .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.created").value(created));
    }
    mvc.perform(
            post(base + "/notes")
                .with(learner("alice"))
                .contentType("application/json")
                .content(
                    s.json(
                        Map.of(
                            "origin",
                            "WRITING",
                            "lemma",
                            "bike",
                            "sense",
                            "bicycle",
                            "context",
                            "No match"))))
        .andExpect(status().is(422));
    var response =
        mvc.perform(get(base + "/due").with(learner("alice")))
            .andExpect(jsonPath("$.items.length()").value(4))
            .andExpect(jsonPath("$.items[0].topic").value("Tools"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String id = s.json.readTree(response).path("items").path(0).path("id").asString();
    String path = base + "/" + id + "/review";
    mvc.perform(
            post(path)
                .with(learner("alice"))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json")
                .content(s.json(Map.of("rating", "EASY", "expectedRevision", 0))))
        .andExpect(status().isOk());
    mvc.perform(get(base + "/stats").with(learner("alice")))
        .andExpect(jsonPath("$.total").value(4))
        .andExpect(jsonPath("$.due").value(3))
        .andExpect(jsonPath("$.reviews").value(1))
        .andExpect(jsonPath("$.recalled").value(1))
        .andExpect(jsonPath("$.retained").value(0));
    mvc.perform(get(base + "/stats").with(learner("bob"))).andExpect(jsonPath("$.total").value(0));
    mvc.perform(get(base).with(learner("bob"))).andExpect(jsonPath("$.items.length()").value(0));
  }

  @Test
  void replacementReadingCanSaveWithoutFirstOpeningTheDeck() throws Exception {
    var old = UUID.randomUUID();
    var fresh = UUID.randomUUID();
    var evaluation = UUID.randomUUID().toString();
    s.db
        .sql(
            "INSERT INTO vocabulary_card(owner_id,lemma,sense,context,language,evaluation_id,content_version_id) VALUES('alice','book','volume','old context','en',gen_random_uuid(),:version)")
        .param("version", old)
        .update();
    results.put(
        evaluation,
        Map.of(
            "owner_id",
            "alice",
            "id",
            evaluation,
            "status",
            "COMPLETED",
            "context",
            Map.of("contentType", "READING", "contentVersionId", fresh),
            "feedback",
            Map.of(
                "vocabulary",
                List.of(Map.of("lemma", "book", "sense", "volume", "context", "A new book.")))));
    String url = "/api/v1/profile/vocabulary";
    String body = s.json(Map.of("evaluationId", evaluation, "index", 0));
    when(http.call(eq("POST"), endsWith("/reading-availability"), any()))
        .thenReturn(Map.of(old.toString(), true, fresh.toString(), false));
    mvc.perform(post(url).with(learner("alice")).contentType("application/json").content(body))
        .andExpect(status().isConflict());
    when(http.call(eq("POST"), endsWith("/reading-availability"), any()))
        .thenReturn(Map.of(old.toString(), false, fresh.toString(), true));
    mvc.perform(post(url).with(learner("alice")).contentType("application/json").content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(true));
    mvc.perform(get(url).with(learner("alice")))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].context").value("A new book."));
  }

  @Test
  void reviewIsAtomicDueOnlyAndOwnerScoped() throws Exception {
    var id = UUID.randomUUID();
    var version = UUID.randomUUID();
    s.db
        .sql(
            "INSERT INTO vocabulary_card(id,owner_id,lemma,sense,context,language,evaluation_id,content_version_id) VALUES(:id,'alice','open','available','open now','en',gen_random_uuid(),:version)")
        .param("id", id)
        .param("version", version)
        .update();
    when(http.call(eq("POST"), endsWith("/reading-availability"), any()))
        .thenReturn(Map.of(version.toString(), true));
    String base = "/api/v1/profile/vocabulary", url = base + "/" + id + "/review";
    mvc.perform(get(base + "/due").with(learner("bob")))
        .andExpect(jsonPath("$.items.length()").value(0));
    mvc.perform(get(base + "/due").with(learner("alice")))
        .andExpect(jsonPath("$.items[0].revision").value(0))
        .andExpect(jsonPath("$.items[0].lastRating").hasJsonPath())
        .andExpect(jsonPath("$.items[0].lastRating").doesNotExist());
    UUID key = UUID.randomUUID();
    String body = s.json(Map.of("rating", "GOOD", "expectedRevision", 0));
    mvc.perform(
            post(url)
                .with(learner("bob"))
                .header("Idempotency-Key", key)
                .contentType("application/json")
                .content(body))
        .andExpect(status().isNotFound());
    for (int i = 0; i < 2; i++)
      mvc.perform(
              post(url)
                  .with(learner("alice"))
                  .header("Idempotency-Key", key)
                  .contentType("application/json")
                  .content(body))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.revision").value(1))
          .andExpect(jsonPath("$.intervalDays").value(1));
    mvc.perform(get(base).with(learner("alice")))
        .andExpect(jsonPath("$.items[0].lastRating").value("GOOD"));
    mvc.perform(get(base).with(learner("bob"))).andExpect(jsonPath("$.items.length()").value(0));
    for (int revision : List.of(0, 1))
      mvc.perform(
              post(url)
                  .with(learner("alice"))
                  .header("Idempotency-Key", UUID.randomUUID())
                  .contentType("application/json")
                  .content(s.json(Map.of("rating", "EASY", "expectedRevision", revision))))
          .andExpect(status().isConflict());
    mvc.perform(get(base + "/due").with(learner("alice")))
        .andExpect(jsonPath("$.items.length()").value(0));
    assertEquals(1, s.db.sql("SELECT count(*) FROM srs_review_log").query(Integer.class).single());
    s.db.sql("UPDATE vocabulary_card SET due_at=now() WHERE id=:id").param("id", id).update();
    mvc.perform(get(base + "/due").with(learner("alice")))
        .andExpect(jsonPath("$.items[0].lastRating").value("GOOD"));
    when(http.call(eq("POST"), endsWith("/reading-availability"), any()))
        .thenReturn(Map.of(version.toString(), false));
    mvc.perform(get(base).with(learner("alice"))).andExpect(jsonPath("$.items.length()").value(0));
    assertEquals(1, s.db.sql("SELECT count(*) FROM srs_review_log").query(Integer.class).single());
  }

  @Test
  void hardIsARecallWithShorterIntervalAndReplayProtection() throws Exception {
    UUID id = UUID.randomUUID();
    s.db
        .sql(
            "INSERT INTO vocabulary_card(id,owner_id,lemma,sense,context,language,origin,revision,repetitions,interval_days) VALUES(:id,'alice','open','available','open now','en','READING',1,1,1)")
        .param("id", id)
        .update();
    for (Object invalid : List.of(1, "hard", "UNKNOWN")) {
      mvc.perform(
              post("/api/v1/profile/vocabulary/" + id + "/review")
                  .with(learner("alice"))
                  .header("Idempotency-Key", UUID.randomUUID())
                  .contentType("application/json")
                  .content(s.json(Map.of("rating", invalid, "expectedRevision", 1))))
          .andExpect(status().is4xxClientError());
    }
    var key = UUID.randomUUID();
    for (int i = 0; i < 2; i++)
      mvc.perform(
              post("/api/v1/profile/vocabulary/" + id + "/review")
                  .with(learner("alice"))
                  .header("Idempotency-Key", key)
                  .contentType("application/json")
                  .content(s.json(Map.of("rating", "HARD", "expectedRevision", 1))))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.scheduler").value("sm2-v2"))
          .andExpect(jsonPath("$.rating").value("HARD"))
          .andExpect(jsonPath("$.revision").value(2))
          .andExpect(jsonPath("$.intervalDays").value(3));
    assertEquals(1, s.db.sql("SELECT count(*) FROM srs_review_log").query(Integer.class).single());
    mvc.perform(get("/api/v1/profile/vocabulary/stats").with(learner("alice")))
        .andExpect(jsonPath("$.recalled").value(0))
        .andExpect(jsonPath("$.reviews").value(1));
    var hard = VocabularyReviews.Rating.HARD;
    assertEquals(
        new VocabularyReviews.Schedule(1, 236, 1),
        new VocabularyReviews.Schedule(0, 250, 0).rate(hard));
    assertEquals(
        new VocabularyReviews.Schedule(3, 130, 8),
        new VocabularyReviews.Schedule(2, 133, 6).rate(hard));
  }

  @Test
  void activeTimeRequiresAnOwnedFreshPulse() throws Exception {
    String url = "/api/v1/profile/study-time";
    var body =
        mvc.perform(post(url).with(learner("alice")).contentType("application/json").content("{}"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String follow = s.json(Map.of("previous", s.parse(body).get("pulseId")));
    for (String invalid : List.of("{\"seconds\":900}", "{\"previous\":\"bad\"}"))
      mvc.perform(post(url).with(learner("alice")).contentType("application/json").content(invalid))
          .andExpect(status().isUnprocessableContent());
    mvc.perform(post(url).with(learner("bob")).contentType("application/json").content(follow))
        .andExpect(status().isConflict());
    assertEquals(0, s.db.sql("SELECT count(*) FROM study_time_day").query(Integer.class).single());
    s.db
        .sql(
            "UPDATE study_clock SET observed_at=clock_timestamp()-interval '12 seconds' WHERE owner_id='alice'")
        .update();
    mvc.perform(post(url).with(learner("alice")).contentType("application/json").content(follow))
        .andExpect(status().isOk());
    mvc.perform(post(url).with(learner("alice")).contentType("application/json").content(follow))
        .andExpect(status().isConflict());
    long ms =
        s.db
            .sql("SELECT sum(active_ms) FROM study_time_day WHERE owner_id='alice'")
            .query(Long.class)
            .single();
    assertTrue(ms >= 12000 && ms < 20000);
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.studyTime.length()").value(7));
  }

  @Test
  void dashboardHistoryIsBoundedAndOwnerScoped() throws Exception {
    s.db
        .sql(
            "INSERT INTO learner_preference(owner_id,timezone) VALUES('alice','UTC'),('bob','UTC') ON CONFLICT(owner_id) DO UPDATE SET timezone='UTC'")
        .update();
    s.db
        .sql(
            """
            INSERT INTO study_time_day(owner_id,study_date,active_ms) VALUES
              ('alice',(now() AT TIME ZONE 'UTC')::date-60,50000),
              ('alice',(now() AT TIME ZONE 'UTC')::date-59,12001),
              ('alice',(now() AT TIME ZONE 'UTC')::date-29,29000),
              ('bob',(now() AT TIME ZONE 'UTC')::date,30000)
            """)
        .update();
    mvc.perform(get("/api/v1/profile/dashboard?studyDays=60").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.studyTime.length()").value(60))
        .andExpect(jsonPath("$.studyTime[0].seconds").value(12))
        .andExpect(jsonPath("$.studyTime[30].seconds").value(29))
        .andExpect(jsonPath("$.studyTime[59].seconds").value(0));
    mvc.perform(get("/api/v1/profile/dashboard?studyDays=30").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.studyTime.length()").value(30))
        .andExpect(jsonPath("$.studyTime[0].seconds").value(29));
    for (int days : new int[] {-1, 0, 8, 61})
      mvc.perform(
              get("/api/v1/profile/dashboard")
                  .param("studyDays", Integer.toString(days))
                  .with(learner("alice")))
          .andExpect(status().is(422));
  }

  @Test
  void studyTimeWeekIsOrderedScopedAndIndependentOfAssessedActivity() throws Exception {
    s.db
        .sql(
            "INSERT INTO learner_preference(owner_id,timezone) VALUES('alice','UTC'),('bob','UTC') ON CONFLICT(owner_id) DO UPDATE SET timezone='UTC'")
        .update();
    s.db
        .sql(
            """
            INSERT INTO study_time_day(owner_id,study_date,active_ms) VALUES
            ('alice',(now() AT TIME ZONE 'UTC')::date-7,999999),
            ('alice',(now() AT TIME ZONE 'UTC')::date-6,15500),
            ('alice',(now() AT TIME ZONE 'UTC')::date,33000),
            ('bob',(now() AT TIME ZONE 'UTC')::date,540000)
            """)
        .update();
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.studyTime.length()").value(7))
        .andExpect(jsonPath("$.studyTime[0].seconds").value(15))
        .andExpect(jsonPath("$.studyTime[1].seconds").value(0))
        .andExpect(jsonPath("$.studyTime[6].seconds").value(33))
        .andExpect(jsonPath("$.activity.studyDays").value(0));
    mvc.perform(get("/api/v1/profile/dashboard").with(learner("bob")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.studyTime[0].seconds").value(0))
        .andExpect(jsonPath("$.studyTime[6].seconds").value(540));
  }

  @Test
  void secondTabReplacesCursorAndLongSilenceAddsNothing() throws Exception {
    String url = "/api/v1/profile/study-time";
    var headers =
        jwt().jwt(j -> j.subject("operator")).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    mvc.perform(post(url).with(headers).contentType("application/json").content("{}"))
        .andExpect(status().isForbidden());
    var requests = new ArrayList<String>();
    for (int i = 0; i < 2; i++) {
      var body =
          mvc.perform(
                  post(url).with(learner("alice")).contentType("application/json").content("{}"))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      requests.add(s.json(Map.of("previous", s.parse(body).get("pulseId"))));
    }
    mvc.perform(
            post(url)
                .with(learner("alice"))
                .contentType("application/json")
                .content(requests.getFirst()))
        .andExpect(status().isConflict());
    s.db
        .sql(
            "UPDATE study_clock SET observed_at=clock_timestamp()-interval '2 hours' WHERE owner_id='alice'")
        .update();
    mvc.perform(
            post(url)
                .with(learner("alice"))
                .contentType("application/json")
                .content(requests.getLast()))
        .andExpect(status().isOk());
    assertEquals(0, s.db.sql("SELECT count(*) FROM study_time_day").query(Integer.class).single());
  }

  @Test
  void timeSplitsAtLocalMidnightAndDropsLongGaps() {
    var start = Instant.parse("2026-12-19T16:59:55Z");
    var zone = ZoneId.of("Asia/Ho_Chi_Minh");
    assertEquals(
        Map.of(LocalDate.parse("2026-12-19"), 5000L, LocalDate.parse("2026-12-20"), 10000L),
        StudyTime.split(start, start.plusSeconds(15), zone));
    assertTrue(StudyTime.split(start, start.plusSeconds(21), zone).isEmpty());
    assertTrue(StudyTime.split(start, start.minusSeconds(1), zone).isEmpty());
  }

  @Test
  void sm2IntervalsAndReset() {
    var first = new VocabularyReviews.Schedule(0, 250, 0).rate(VocabularyReviews.Rating.GOOD);
    var second = first.rate(VocabularyReviews.Rating.EASY);
    assertEquals(6, second.days());
    assertEquals(16, second.rate(VocabularyReviews.Rating.GOOD).days());
    assertEquals(
        new VocabularyReviews.Schedule(0, 206, 1), second.rate(VocabularyReviews.Rating.AGAIN));
  }

  @Test
  void dueBatchIsBoundedAndMissingRightsResponseDoesNotRetireCards() throws Exception {
    UUID version = UUID.randomUUID();
    s.db
        .sql(
            "INSERT INTO vocabulary_card(owner_id,lemma,sense,context,language,evaluation_id,content_version_id,due_at) SELECT 'alice','word'||n,'test','word','en',gen_random_uuid(),:version,now()-make_interval(days=>n) FROM generate_series(1,21) n")
        .param("version", version)
        .update();
    when(http.call(eq("POST"), endsWith("/reading-availability"), any()))
        .thenReturn(Map.of())
        .thenReturn(Map.of(version.toString(), true));
    String path = "/api/v1/profile/vocabulary/due";
    mvc.perform(get(path).with(learner("alice"))).andExpect(status().isServiceUnavailable());
    mvc.perform(get(path).with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(20))
        .andExpect(jsonPath("$.items[0].lemma").value("word21"));
  }
}
