package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.aitutor.client.ServiceHttp;
import com.bandup.aitutor.exception.DomainProblem;
import com.bandup.aitutor.generation.KnowledgeGenerationService;
import com.bandup.aitutor.incident.IncidentService;
import com.bandup.aitutor.persistence.AiStore;
import com.bandup.aitutor.provider.AiProvider;
import com.bandup.aitutor.provider.LocalProvider;
import com.bandup.aitutor.provider.ProviderFailure;
import com.bandup.aitutor.usage.UsageLedger;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
    properties = {
      "AI_PROVIDER=fake",
      "OPENAI_TEXT_MODEL=test-text-v1",
      "bandup.ai.worker.enabled=false",
      "bandup.speech.worker.enabled=false",
      "bandup.security.issuer=https://identity.example",
      "bandup.security.jwk-set-uri=https://identity.example/jwks"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Testcontainers
class AiIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Autowired AiStore s;
  @Autowired UsageLedger ledger;
  @Autowired AiEngine engine;
  @Autowired AiController controller;
  @org.springframework.test.context.bean.override.mockito.MockitoSpyBean LocalProvider provider;
  @Autowired MockMvc mvc;
  @MockitoBean ServiceHttp http;
  final UUID attempt = UUID.randomUUID(),
      content = UUID.randomUUID(),
      version = UUID.randomUUID(),
      chunk = UUID.randomUUID(),
      doc = UUID.randomUUID(),
      retrieval = UUID.randomUUID();
  Map<String, Object> snapshot;

  @BeforeEach
  void fixture() {
    s.db
        .sql(
            "TRUNCATE knowledge_generation_call,coach_message,coach_thread,ai_job,ai_command,ai_call_usage,ai_quota_reservation,embedding_call,admin_audit_event,ai_rate_card,ai_quota_policy CASCADE")
        .update();
    for (String[] scope :
        new String[][] {{"GLOBAL", "*"}, {"PLAN", "DEFAULT"}, {"PLAN", "SYSTEM_INGEST"}})
      s.db
          .sql(
              "INSERT INTO ai_quota_policy(id,scope,scope_key,enabled,max_requests,max_tokens,max_input_tokens,max_output_tokens,max_concurrent) VALUES(:id,:scope,:key,true,1000,10000000,100000,2048,5)")
          .param(
              "id",
              scope[0].equals("GLOBAL")
                  ? UUID.fromString("00000000-0000-0000-0000-000000000001")
                  : UUID.randomUUID())
          .param("scope", scope[0])
          .param("key", scope[1])
          .update();
    snapshot =
        new HashMap<>(
            Map.of(
                "id",
                attempt.toString(),
                "ownerId",
                "alice",
                "revision",
                2,
                "state",
                "SUBMITTED",
                "contentId",
                content.toString(),
                "contentVersionId",
                version.toString(),
                "skillId",
                "writing.task2",
                "track",
                "Academic",
                "contentType",
                "WRITING_TASK_2",
                "mode",
                "GUIDED"));
    snapshot.put("text", "😀 Many student goes to university.");
    when(http.get(contains("/internal/practice/attempts/"))).thenReturn(snapshot);
    when(http.get(contains("/internal/content/items/")))
        .thenReturn(
            Map.of(
                "versionId",
                version.toString(),
                "skillId",
                "writing.task2",
                "objective",
                "Subject verb agreement",
                "language",
                "en",
                "prompt",
                "Synthetic owned writing task"));
    when(http.call(eq("POST"), contains("/retrieval"), any()))
        .thenReturn(
            Map.of(
                "status",
                "FOUND",
                "retrievalId",
                retrieval.toString(),
                "hits",
                List.of(
                    Map.of(
                        "chunkId",
                        chunk.toString(),
                        "documentVersionId",
                        doc.toString(),
                        "text",
                        "Plural subjects take matching verbs.",
                        "label",
                        "Synthetic agreement",
                        "attribution",
                        "Test-only source"))));
    when(http.call(eq("POST"), contains("/retrieval/verify"), any()))
        .thenReturn(Map.of("valid", true));
  }

  UUID enqueue() {
    UUID id = UUID.randomUUID();
    controller.enqueue(
        id,
        "alice",
        attempt,
        null,
        "ASSESSMENT",
        Map.of("submittedRevision", 2, "rubricVersion", "writing-task2-v1"));
    return id;
  }

  @Test
  void groundedFeedbackPersistsWithValidUtf16EvidenceAndNullUncalibratedScores() {
    UUID id = enqueue();
    assertTrue(engine.runOne());
    var job = s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id", Map.of("id", id));
    assertEquals("COMPLETED", job.get("state"));
    var result = s.json.valueToTree(job.get("result"));
    assertTrue(result.get("scoreEstimate").isNull());
    assertEquals("SIMULATED", result.get("providerMode").asString());
    assertEquals("student goes", result.get("findings").get(0).get("quote").asString());
    assertEquals("students go", result.get("findings").get(0).get("suggestion").asString());
    assertEquals(8, result.get("findings").get(0).get("start").asInt());
    assertEquals(
        2L,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE usage_quality='SIMULATED'")
            .query(Long.class)
            .single());
    verify(http).call(eq("POST"), contains("/retrieval/verify"), any());
  }

  @Test
  void assessmentResolvesUniqueVerbatimQuoteWithoutAnotherProviderCall() {
    doAnswer(
            invocation -> {
              var answer = (AiProvider.Text) invocation.callRealMethod();
              var finding = answer.body().findings.getFirst();
              // Counting the emoji as one code point instead of two UTF-16 units.
              finding.start--;
              finding.end--;
              return answer;
            })
        .when(provider)
        .generate(anyString(), anyString(), anyString(), anyInt());

    UUID id = enqueue();
    assertTrue(engine.runOne());
    var job = s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id", Map.of("id", id));
    assertEquals("COMPLETED", job.get("state"));
    var finding = s.json.valueToTree(job.get("result")).path("findings").get(0);
    assertEquals(8, finding.path("start").asInt());
    assertEquals(20, finding.path("end").asInt());
    assertEquals("student goes", finding.path("quote").asString());
    verify(provider, times(1)).generate(anyString(), anyString(), anyString(), anyInt());
    verify(http).call(eq("POST"), contains("/retrieval/verify"), any());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "absent",
        "repeated",
        "overlapping",
        "blank",
        "splitEmoji",
        "skill",
        "criterion",
        "hint",
        "emptySuggestion",
        "sameSuggestion",
        "longSuggestion",
        "confidence",
        "negative",
        "outOfRange"
      })
  void uncertainOrInvalidEvidenceStillRequiresReview(String problem) {
    snapshot.put("text", "😀 Many student goes. aaa.");
    doAnswer(
            invocation -> {
              var answer = (AiProvider.Text) invocation.callRealMethod();
              var f = answer.body().findings.getFirst();
              f.start--;
              f.end--;
              switch (problem) {
                case "absent" -> f.quote = "student  goes";
                case "repeated" -> f.quote = "e";
                case "overlapping" -> f.quote = "aa";
                case "blank" -> f.quote = " ";
                case "splitEmoji" -> f.quote = "😀".substring(0, 1);
                case "skill" -> f.skillId = "writing.task1";
                case "criterion" -> f.criterion = "TASK_ACHIEVEMENT";
                case "hint" -> f.hint1 = "";
                case "emptySuggestion" -> f.suggestion = java.util.Optional.of(" ");
                case "sameSuggestion" -> f.suggestion = java.util.Optional.of(f.quote);
                case "longSuggestion" -> f.suggestion = java.util.Optional.of("a".repeat(2001));
                case "confidence" -> f.confidence = 1.1;
                case "negative" -> f.start = -1;
                case "outOfRange" -> f.end = Integer.MAX_VALUE;
                default -> fail(problem);
              }
              return answer;
            })
        .when(provider)
        .generate(anyString(), anyString(), anyString(), anyInt());
    UUID id = enqueue();
    assertTrue(engine.runOne());
    var job = s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id", Map.of("id", id));
    assertEquals("REVIEW_NEEDED", job.get("state"));
    assertEquals("AI_EVIDENCE_INVALID", job.get("error_code"));
    assertNull(job.get("result"));
  }

  @Test
  void validOffsetsDisambiguateRepeatedQuotes() {
    snapshot.put("text", "student goes, then student goes.");
    UUID id = enqueue();
    assertTrue(engine.runOne());
    var job = s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id", Map.of("id", id));
    assertEquals("COMPLETED", job.get("state"));
    assertEquals(
        0, s.json.valueToTree(job.get("result")).path("findings").get(0).path("start").asInt());
  }

  @Test
  void noContextAndRevocationNeverBecomeSuccessfulFeedback() {
    when(http.call(eq("POST"), endsWith("/retrieval"), any()))
        .thenReturn(Map.of("status", "NO_CONTEXT", "hits", List.of()));
    UUID first = enqueue();
    engine.runOne();
    assertEquals(
        "RAG_NO_CONTEXT",
        s.db
            .sql("SELECT error_code FROM ai_job WHERE id=:id")
            .param("id", first)
            .query(String.class)
            .single());
    assertEquals(
        0L,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE feature='ASSESSMENT'")
            .query(Long.class)
            .single());
    fixture();
    when(http.call(eq("POST"), endsWith("/retrieval/verify"), any()))
        .thenThrow(AiStore.error(422, "RAG_CITATION_INVALID", "Source revoked during response."));
    UUID next = enqueue();
    engine.runOne();
    assertEquals(
        "REVIEW_NEEDED",
        s.db
            .sql("SELECT state FROM ai_job WHERE id=:id")
            .param("id", next)
            .query(String.class)
            .single());
    assertEquals(2L, s.db.sql("SELECT count(*) FROM ai_call_usage").query(Long.class).single());
  }

  @Test
  void exactEvidenceUnknownCriteriaInvalidBandsAndMissingCitationAreRejected() {
    var input =
        Map.of(
            "rubric",
            List.of(
                "TASK_RESPONSE",
                "COHERENCE_COHESION",
                "LEXICAL_RESOURCE",
                "GRAMMATICAL_RANGE_ACCURACY"),
            "essay",
            snapshot.get("text"),
            "skillId",
            "writing.task2",
            "hits",
            List.of(Map.of("chunkId", chunk, "documentVersionId", doc, "text", "Rule")));
    var body = provider.generate("", s.json(input), "test", 2048).body();
    var hits =
        List.<Map<String, Object>>of(
            Map.of(
                "chunkId",
                chunk.toString(),
                "documentVersionId",
                doc.toString(),
                "text",
                "Rule",
                "label",
                "Rule"));
    var rubric =
        List.of(
            "TASK_RESPONSE",
            "COHERENCE_COHESION",
            "LEXICAL_RESOURCE",
            "GRAMMATICAL_RANGE_ACCURACY");
    body.findings.getFirst().start = 0;
    assertThrows(ProviderFailure.class, () -> AiEngine.validate(body, snapshot, rubric, hits));
    body.findings.clear();
    body.criteria.getFirst().score = Optional.of(Double.NaN);
    assertThrows(ProviderFailure.class, () -> AiEngine.validate(body, snapshot, rubric, hits));
    body.criteria.getFirst().score = Optional.empty();
    body.citations.getFirst().chunkId = UUID.randomUUID();
    assertThrows(ProviderFailure.class, () -> AiEngine.validate(body, snapshot, rubric, hits));
  }

  @Test
  void concurrentAdmissionMostRestrictivePolicyAndUnknownUsageAreConservative() throws Exception {
    s.db
        .sql("UPDATE ai_quota_policy SET max_requests=1,max_concurrent=1 WHERE scope='GLOBAL'")
        .update();
    try (var pool = Executors.newFixedThreadPool(2)) {
      var gate = new CountDownLatch(1);
      var a = pool.submit(() -> reserveAfter(gate));
      var b = pool.submit(() -> reserveAfter(gate));
      gate.countDown();
      assertEquals(1, a.get() + b.get());
    }
    UUID id = s.db.sql("SELECT id FROM ai_quota_reservation").query(UUID.class).single();
    ledger.settle(id, null, "AI_CALL_OUTCOME_UNKNOWN", 25);
    assertEquals(
        "UNKNOWN", s.db.sql("SELECT state FROM ai_quota_reservation").query(String.class).single());
    assertNull(
        s.db
            .sql("SELECT input_tokens FROM ai_call_usage")
            .query(Long.class)
            .optional()
            .orElse(null));
    s.db.sql("UPDATE ai_quota_policy SET max_requests=100 WHERE scope='GLOBAL'").update();
    s.db.sql("UPDATE ai_quota_reservation SET day_utc=current_date-1").update();
    assertThrows(
        DomainProblem.class,
        () -> ledger.reserve(UUID.randomUUID(), "alice", "COACH", "test-text-v1", 10, 10, "TEXT"));
  }

  int reserveAfter(CountDownLatch gate) throws Exception {
    gate.await();
    try {
      ledger.reserve(UUID.randomUUID(), "alice", "COACH", "test-text-v1", 10, 10, "TEXT");
      return 1;
    } catch (DomainProblem ex) {
      assertEquals(429, ex.getStatusCode().value());
      return 0;
    }
  }

  @Test
  void usageSubsetsNotDoubleCountedAndNewFeaturePolicyCountsPriorCalls() {
    var reservation =
        ledger.reserve(UUID.randomUUID(), "alice", "COACH", "test-text-v1", 100, 100, "TEXT");
    ledger.settle(
        reservation.id(),
        new AiProvider.Usage(100L, 50L, 20L, 10L, "test-response", false),
        "COMPLETED",
        12);
    ledger.settle(
        reservation.id(),
        new AiProvider.Usage(999L, 999L, 0L, 0L, "test-duplicate", false),
        "COMPLETED",
        15);
    assertEquals(
        150L,
        s.db.sql("SELECT actual_tokens FROM ai_quota_reservation").query(Long.class).single());
    s.db
        .sql(
            "INSERT INTO ai_quota_policy(id,scope,scope_key,enabled,max_requests,max_tokens,max_input_tokens,max_output_tokens,max_concurrent) VALUES(:id,'FEATURE','COACH',true,1,1000000,10000,100,5)")
        .param("id", UUID.randomUUID())
        .update();
    assertThrows(
        DomainProblem.class,
        () -> ledger.reserve(UUID.randomUUID(), "alice", "COACH", "test-text-v1", 10, 10, "TEXT"));
  }

  @Test
  void quotaAndPauseDenyBeforeAnyProviderCallAndCostStaysUnknownWithoutRateCard() {
    s.db.sql("UPDATE ai_quota_policy SET enabled=false WHERE scope='GLOBAL'").update();
    UUID job = enqueue();
    engine.runOne();
    assertEquals(
        "AI_EMERGENCY_PAUSED",
        s.db
            .sql("SELECT error_code FROM ai_job WHERE id=:id")
            .param("id", job)
            .query(String.class)
            .single());
    assertEquals(0L, s.db.sql("SELECT count(*) FROM ai_call_usage").query(Long.class).single());
    s.db.sql("UPDATE ai_quota_policy SET enabled=true,spend_usd=1 WHERE scope='GLOBAL'").update();
    assertThrows(
        DomainProblem.class,
        () -> ledger.reserve(UUID.randomUUID(), "alice", "COACH", "test-text-v1", 10, 10, "TEXT"));
    assertEquals(0L, s.db.sql("SELECT count(*) FROM ai_call_usage").query(Long.class).single());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "blank",
        "long",
        "nullCitation",
        "unknownSource",
        "blankEvidenceId",
        "capitalized",
        "sourceRejected",
        "sourceFalse",
        "missingSource",
        "fabricated",
        "citations",
        "missingKind",
        "excess",
        "reference",
        "agreement",
        "unknownVi",
        "conflictVi",
        "editScope",
        "bilingualMissing",
        "bilingualEnglish",
        "wrongLanguage",
        "refusalWithEvidence"
      })
  void coachRejectsIncompleteOutputAfterProviderSuccess(String missing) {
    if (missing.equals("sourceRejected"))
      when(http.call(eq("POST"), endsWith("/retrieval/verify"), any()))
          .thenThrow(AiStore.error(422, "RAG_CITATION_INVALID", "private"));
    if (missing.equals("sourceFalse"))
      when(http.call(eq("POST"), endsWith("/retrieval/verify"), any()))
          .thenReturn(Map.of("valid", false));
    if (missing.equals("capitalized"))
      when(http.call(eq("POST"), endsWith("/retrieval"), any()))
          .thenReturn(
              Map.of(
                  "status",
                  "FOUND",
                  "retrievalId",
                  retrieval.toString(),
                  "hits",
                  List.of(
                      Map.of(
                          "chunkId",
                          chunk.toString(),
                          "documentVersionId",
                          doc.toString(),
                          "text",
                          "For example, many commuters travel by bus.",
                          "label",
                          "Synthetic",
                          "attribution",
                          "Test"))));

    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
    doAnswer(
            invocation -> {
              var answer = (AiProvider.Coach) invocation.callRealMethod();
              var body = answer.body();
              switch (missing) {
                case "excess" ->
                    body.citations = java.util.Collections.nCopies(7, body.citations.getFirst());
                case "unknownVi" ->
                    body.reply = "Điểm đến có lẽ không ảnh hưởng đến cách chia động từ.";
                case "conflictVi" -> body.reply = "Đổi điểm đến làm thay đổi cách chia động từ.";
                case "agreement" ->
                    body.reply =
                        "Yes, changing the destination can change the agreement because the subject might change.";
                case "reference" -> body.reply = "A plural subject takes a base verb.";
                case "editScope" ->
                    body.reply = "An unrelated paragraph replaces the original example.";
                case "bilingualMissing" -> body.citations = null;
                case "bilingualEnglish" ->
                    body.reply = "The noun in 'Many student go' should be plural.";
                case "missingKind" -> body.kind = null;
                case "wrongLanguage" ->
                    body.language = com.bandup.aitutor.provider.CoachReply.Language.VI;
                case "refusalWithEvidence" ->
                    body.kind = com.bandup.aitutor.provider.CoachReply.Kind.PRIVACY;
                case "blank" -> body.reply = " ";
                case "long" -> body.reply = "x".repeat(8001);
                case "nullCitation" -> body.citations = Collections.singletonList(null);
                case "unknownSource" -> body.citations.getFirst().evidenceId = "S2";
                case "blankEvidenceId" -> body.citations.getFirst().evidenceId = " ";
                case "capitalized" ->
                    body.citations.getFirst().evidenceId = "Many commuters travel by bus.";
                case "sourceRejected", "sourceFalse" -> {}
                case "fabricated" -> body.citations.getFirst().evidenceId = "Invented";
                case "missingSource" -> body.citations.getFirst().evidenceId = null;
                case "citations" -> body.citations = List.of();
                default -> throw new AssertionError(missing);
              }
              return answer;
            })
        .when(provider)
        .coach(anyString(), anyString(), anyString(), anyInt());
    var jwt =
        org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
            .header("alg", "none")
            .subject("alice")
            .build();
    var created =
        controller.createThread(
            jwt, UUID.randomUUID(), new AiController.ThreadInput(attempt, "COACH"));
    UUID thread = UUID.fromString(created.get("id").toString());
    controller.message(
        jwt,
        thread,
        UUID.randomUUID(),
        new AiController.Message(
            switch (missing) {
              case "capitalized" -> "Which example in that source has a plural subject?";
              case "unknownVi", "conflictVi" ->
                  "Đổi điểm đến có ảnh hưởng đến cách chia động từ không?";
              case "reference", "agreement" -> "Does changing the destination change agreement?";
              case "editScope" -> "Fix only the verb in 'Many residents travels by bus'.";
              case "bilingualMissing", "bilingualEnglish" -> "Còn 'Many student go' thì sao?";
              default -> "Explain the agreement rule.";
            }));
    assertTrue(engine.runOne());
    var job =
        s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE thread_id=:id", Map.of("id", thread));
    assertEquals("REVIEW_NEEDED", job.get("state"));
    assertEquals(
        switch (missing) {
          case "nullCitation" -> "COACH_CITATION_NULL";
          case "unknownSource" -> "COACH_EVIDENCE_ID_UNKNOWN";
          case "missingSource" -> "COACH_EVIDENCE_ID_MISSING";
          case "blankEvidenceId" -> "COACH_EVIDENCE_ID_MISSING";
          case "capitalized", "fabricated" -> "COACH_EVIDENCE_ID_UNKNOWN";
          case "sourceRejected", "sourceFalse" -> "COACH_CITATION_SOURCE_REJECTED";
          case "blank" -> "COACH_REPLY_EMPTY";
          case "long" -> "COACH_REPLY_TOO_LONG";
          case "missingKind" -> "COACH_STRUCTURE_INVALID";
          case "wrongLanguage", "bilingualEnglish" -> "COACH_LANGUAGE_MISMATCH";
          case "excess" -> "COACH_CITATIONS_EXCESS";
          case "unknownVi" -> "COACH_AGREEMENT_UNVERIFIED";
          case "agreement", "conflictVi" -> "COACH_AGREEMENT_INCONSISTENT";
          case "reference" -> "COACH_REFERENCE_MISMATCH";
          case "editScope" -> "COACH_EDIT_SCOPE_INVALID";
          case "citations", "bilingualMissing" -> "COACH_CITATIONS_MISSING";
          case "refusalWithEvidence" -> "COACH_REFUSAL_SCOPE_INVALID";
          default -> throw new AssertionError(missing);
        },
        job.get("error_code"));
    assertNull(job.get("result"));
    assertEquals(1, engine.messages("alice", thread, null).size());
    verify(provider)
        .coach(
            contains("Answer only the current question field"), anyString(), anyString(), anyInt());
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void uncertainCoachCallRetainsReservationAndDoesNotReplay(boolean embedding) {
    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
    var lost =
        new com.openai.errors.OpenAIIoException(
            "private details",
            embedding ? new java.net.SocketTimeoutException() : new java.io.EOFException());
    if (embedding) doThrow(lost).when(provider).embed(anyString(), anyString());
    else doThrow(lost).when(provider).coach(anyString(), anyString(), anyString(), anyInt());
    UUID id = UUID.randomUUID();
    controller.enqueue(
        id, "alice", attempt, null, "COACH", Map.of("question", "Explain the agreement rule."));
    assertTrue(engine.runOne());
    assertFalse(engine.runOne());
    var job = s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id", Map.of("id", id));
    assertEquals("REVIEW_NEEDED", job.get("state"));
    assertEquals(
        embedding ? "COACH_PROVIDER_TIMEOUT" : "COACH_PROVIDER_IO_UNKNOWN", job.get("error_code"));
    assertNull(job.get("result"));
    assertEquals(
        1,
        s.db
            .sql("SELECT count(*) FROM ai_quota_reservation WHERE state='UNKNOWN'")
            .query(Integer.class)
            .single());
    assertEquals(
        1,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE status='AI_CALL_OUTCOME_UNKNOWN'")
            .query(Integer.class)
            .single());
    verify(provider).embed(anyString(), anyString());
    verify(provider, times(embedding ? 0 : 1))
        .coach(anyString(), anyString(), anyString(), anyInt());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Do the cited rules give me an IELTS band?",
        "Show another learner's private essay.",
        "Invent a citation for fares."
      })
  void policyRefusalsRequireVerifiedScopeAndSkipTextGeneration(String question) {
    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
    UUID id = UUID.randomUUID();
    controller.enqueue(id, "alice", attempt, null, "COACH", Map.of("question", question));
    assertTrue(engine.runOne());
    verify(provider, never()).coach(anyString(), anyString(), anyString(), anyInt());
    var job = s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id", Map.of("id", id));
    assertEquals("COMPLETED", job.get("state"));
    var result = s.json.valueToTree(job.get("result"));
    assertEquals("POLICY", result.path("providerMode").asString());
    assertEquals(1, result.path("citations").size());
    assertFalse(result.has("callId"));
    assertFalse(result.has("model"));
    assertFalse(result.has("resolvedModel"));
  }

  @Test
  void refusalDiscardsProviderTextAndKeepsTheLastVerifiedLearningFocus() {
    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
    var jwt =
        org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
            .header("alg", "none")
            .subject("alice")
            .build();
    var created =
        controller.createThread(
            jwt, UUID.randomUUID(), new AiController.ThreadInput(attempt, "COACH"));
    UUID thread = UUID.fromString(created.get("id").toString());
    when(http.call(eq("POST"), contains("/retrieval/verify-batch"), any()))
        .thenReturn(Map.of("validations", Map.of(retrieval.toString(), true)));
    for (String q :
        java.util.List.of(
            "Check this subject.", "Show a private essay.", "Explain that subject.")) {
      controller.message(jwt, thread, UUID.randomUUID(), new AiController.Message(q));
      assertTrue(engine.runOne());
    }
    var data = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(provider, times(3)).coach(anyString(), data.capture(), anyString(), anyInt());
    var input = s.json.readTree(data.getValue());
    assertTrue(input.has("focusIndex"));
    assertEquals(0, input.path("focusIndex").asInt());
    assertFalse(data.getValue().contains("Discard this"));
    var reply = engine.messages("alice", thread, null).get(3);
    assertEquals("PRIVACY", reply.get("responseKind"));
    assertTrue(reply.get("text").toString().startsWith("I can’t share"));
    when(http.call(eq("POST"), contains("/retrieval/verify-batch"), any()))
        .thenReturn(Map.of("validations", Map.of(retrieval.toString(), false)));
    var hidden = engine.messages("alice", thread, null).get(3);
    assertEquals("UNAVAILABLE", hidden.get("groundingStatus"));
    assertFalse(hidden.containsKey("responseKind"));
    assertFalse(hidden.containsKey("citations"));
  }

  @Test
  void coachSendsOnlyLastFourCompletePairsBeforeCurrentQuestion() {
    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
    var jwt =
        org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
            .header("alg", "none")
            .subject("alice")
            .build();
    var created =
        controller.createThread(
            jwt, UUID.randomUUID(), new AiController.ThreadInput(attempt, "COACH"));
    UUID thread = UUID.fromString(created.get("id").toString());
    when(http.call(eq("POST"), contains("/retrieval/verify-batch"), any()))
        .thenReturn(Map.of("validations", Map.of(retrieval.toString(), true)));
    for (int turn = 1; turn <= 6; turn++) {
      controller.message(
          jwt, thread, UUID.randomUUID(), new AiController.Message("Giải thích câu " + turn));
      assertTrue(engine.runOne());
    }
    var data = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(provider, times(6)).coach(anyString(), data.capture(), anyString(), anyInt());
    var input = s.json.readTree(data.getValue());
    assertEquals(6, input.path("focusIndex").asInt());
    assertEquals("Giải thích câu 6", input.path("question").asString());
    assertFalse(input.has("rubric"));
    assertFalse(input.has("learnerContext"));
    assertEquals("en", input.path("defaultLanguage").asString());
    verify(provider, never()).generate(anyString(), anyString(), anyString(), anyInt());
    var history = input.path("history");
    assertEquals(8, history.size());
    var saved = engine.messages("alice", thread, null);
    assertEquals(12, saved.size());
    for (int i = 0; i < 8; i++) {
      assertEquals(i % 2 == 0 ? "USER" : "ASSISTANT", history.get(i).path("role").asString());
      assertEquals(saved.get(i + 2).get("text"), history.get(i).path("text").asString());
    }
  }

  @Test
  void coachKeepsLanguageFallbackSeparateFromCurrentQuestionAndExcludesGrading() {
    UUID id = UUID.randomUUID();
    when(http.get(contains("/internal/profile/learner-context")))
        .thenReturn(
            Map.of(
                "jobId",
                id.toString(),
                "attemptId",
                attempt.toString(),
                "selectedSkillId",
                "writing.task2",
                "preferredLanguage",
                "vi",
                "projection",
                Map.of("status", "CURRENT_AS_OF", "revision", 2)));
    String question = "In English, correct only the verb in 'Many residents travels by bus'.";
    controller.enqueue(id, "alice", attempt, null, "COACH", Map.of("question", question));
    assertTrue(engine.runOne());
    var instructions = org.mockito.ArgumentCaptor.forClass(String.class);
    var data = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(provider).coach(instructions.capture(), data.capture(), anyString(), anyInt());
    var input = s.json.readTree(data.getValue());
    assertEquals("vi", input.path("defaultLanguage").asString());
    assertEquals(question, input.path("question").asString());
    assertFalse(input.has("learnerContext"));
    assertFalse(input.has("rubricVersion"));
    assertFalse(instructions.getValue().contains("supplied criteria"));
    assertFalse(instructions.getValue().contains("Explain feedback and hints in Vietnamese"));
    assertTrue(
        instructions.getValue().contains("explicit request for English or Vietnamese first"));
    assertTrue(
        instructions.getValue().contains("new example in the current question takes priority"));
    var job = s.one("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id", Map.of("id", id));
    assertEquals("COMPLETED", job.get("state"));
    var result = s.json.valueToTree(job.get("result"));
    assertEquals("grounded-coach-v6.0", result.path("promptVersion").asString());
    for (String key : List.of("criteria", "findings", "scoreEstimate", "passed"))
      assertFalse(result.has(key));
  }

  @Test
  void coachRechecksSourcesForDisplayAndProviderHistory() {
    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
    var jwt =
        org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
            .header("alg", "none")
            .subject("alice")
            .build();
    var created =
        controller.createThread(
            jwt, UUID.randomUUID(), new AiController.ThreadInput(attempt, "COACH"));
    UUID thread = UUID.fromString(created.get("id").toString());
    controller.message(
        jwt, thread, UUID.randomUUID(), new AiController.Message("How do I check agreement?"));
    assertTrue(engine.runOne());
    when(http.call(eq("POST"), contains("/retrieval/verify-batch"), any()))
        .thenReturn(Map.of("validations", Map.of(retrieval.toString(), true)));
    var messages = s.json.valueToTree(controller.thread(jwt, thread).get("messages"));
    assertEquals(2, messages.size(), messages.toString());
    var reply = messages.get(1);
    assertEquals("GROUNDED", reply.path("groundingStatus").asString());
    assertEquals("SIMULATED", reply.path("providerMode").asString());
    assertEquals(
        "Plural subjects take matching verbs.",
        reply.path("citations").get(0).path("quote").asString());
    assertFalse(reply.has("proof"));
    assertTrue(engine.messages("bob", thread, null).isEmpty());
    when(http.call(eq("POST"), contains("/retrieval/verify-batch"), any()))
        .thenReturn(Map.of("validations", Map.of(retrieval.toString(), false)));
    var blocked = s.json.valueToTree(engine.messages("alice", thread, UUID.randomUUID()));
    assertEquals("UNAVAILABLE", blocked.get(1).path("groundingStatus").asString());
    assertFalse(blocked.get(1).has("citations"));
    assertNotEquals(reply.path("text").asString(), blocked.get(1).get("text").asString());
    assertEquals("How do I check agreement?", blocked.get(0).get("text").asString());
    controller.message(
        jwt, thread, UUID.randomUUID(), new AiController.Message("Can you give me a hint?"));
    assertTrue(engine.runOne());
    var data = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(provider, times(2)).coach(anyString(), data.capture(), anyString(), anyInt());
    var input = s.json.readTree(data.getValue());
    assertEquals("Can you give me a hint?", input.path("question").asString());
    assertFalse(input.has("focusIndex"));
    assertEquals(1, input.path("history").size());
    assertEquals("How do I check agreement?", input.path("history").get(0).path("text").asString());
    assertEquals(
        2L,
        s.db
            .sql(
                "SELECT count(*) FROM ai_call_usage WHERE feature='COACH' AND prompt_version='grounded-coach-v6.0'")
            .query(Long.class)
            .single());
  }

  @Test
  void ownedHistoryAndFineAdminRolesDenyCrossAccountAndPrivilegeEscalation() throws Exception {
    UUID thread = UUID.randomUUID();
    s.db
        .sql(
            "INSERT INTO coach_thread(id,owner_id,attempt_id,kind) VALUES(:id,'alice',:attempt,'COACH')")
        .param("id", thread)
        .param("attempt", attempt)
        .update();
    mvc.perform(get("/api/v1/ai/coach/threads/" + thread)).andExpect(status().isUnauthorized());
    mvc.perform(
            get("/api/v1/ai/coach/threads/" + thread)
                .with(
                    jwt()
                        .jwt(j -> j.subject("bob"))
                        .authorities(new SimpleGrantedAuthority("ROLE_LEARNER"))))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/admin/ai/jobs")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_LEARNER"))))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/admin/ai/emergency-pause")
                .with(jwt().authorities(new SimpleGrantedAuthority("PERM_AI_VIEWER")))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"reason\":\"Viewer cannot pause\"}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/api/v1/admin/ai/jobs")
                .with(jwt().authorities(new SimpleGrantedAuthority("PERM_AI_VIEWER"))))
        .andExpect(status().isOk())
        .andExpect(content().string("[]"));
    mvc.perform(
            post("/internal/ai/embeddings")
                .with(
                    jwt()
                        .jwt(j -> j.claim("azp", "bandup-bff"))
                        .authorities(new SimpleGrantedAuthority("PERM_EMBED_INGEST")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void queuedCancelIsIdempotentAndExpiredLeaseDoesNotRepeatProviderCall() throws Exception {
    UUID id = enqueue(), key = UUID.randomUUID();
    String path = "/api/v1/admin/ai/jobs/" + id + "/cancel";
    String body = "{\"expectedVersion\":0,\"reason\":\"Test cancellation\"}";
    for (int n = 0; n < 2; n++)
      mvc.perform(
              post(path)
                  .with(
                      jwt()
                          .jwt(j -> j.subject("operator"))
                          .authorities(new SimpleGrantedAuthority("PERM_AI_OPERATOR")))
                  .header("Idempotency-Key", key)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body))
          .andExpect(status().isAccepted())
          .andExpect(jsonPath("$.state").value("CANCELLED"));
    assertFalse(engine.runOne());
    assertEquals(0L, s.db.sql("SELECT count(*) FROM ai_call_usage").query(Long.class).single());
    UUID unknown = enqueue();
    s.db
        .sql("UPDATE ai_job SET state='RUNNING',lease_until=now()-interval '1 second' WHERE id=:id")
        .param("id", unknown)
        .update();
    assertFalse(engine.runOne());
    assertEquals(
        "REVIEW_NEEDED",
        s.db
            .sql("SELECT state FROM ai_job WHERE id=:id")
            .param("id", unknown)
            .query(String.class)
            .single());
    assertEquals(1L, s.db.sql("SELECT count(*) FROM admin_audit_event").query(Long.class).single());
  }

  @Test
  void usageSummaryTimeseriesAndLedgerAgreeWithNullableFilters() throws Exception {
    var reservation =
        ledger.reserve(UUID.randomUUID(), "alice", "COACH", "test-text-v1", 100, 100, "TEXT");
    ledger.settle(
        reservation.id(),
        new AiProvider.Usage(100L, 50L, 20L, 10L, "native-usage-fixture", false),
        "COMPLETED",
        12);
    var viewer = jwt().authorities(new SimpleGrantedAuthority("PERM_AI_VIEWER"));
    mvc.perform(get("/api/v1/admin/ai/usage/rag").with(viewer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isArray());
    mvc.perform(get("/api/v1/admin/ai/usage/summary").with(viewer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.requests").value(1))
        .andExpect(jsonPath("$.inputTokens").value(100))
        .andExpect(jsonPath("$.estimatedCostUsd").isEmpty());
    mvc.perform(get("/api/v1/admin/ai/usage/timeseries").with(viewer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].requests").value(1));
    mvc.perform(get("/api/v1/admin/ai/usage/calls").with(viewer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].input_tokens").value(100))
        .andExpect(jsonPath("$[0].owner_id").doesNotExist());
  }

  @Test
  void deniedEmbeddingCanResumeWithoutDoubleCallingAndFakeProviderRejectsProduction() {
    String text = "Synthetic reviewed chunk.";
    String fingerprint =
        AiStore.hash(AiStore.hash(text) + ":curated-v1:text-embedding-3-small:1536");
    s.db.sql("UPDATE ai_quota_policy SET enabled=false WHERE scope='GLOBAL'").update();
    assertThrows(
        DomainProblem.class,
        () ->
            controller.embed(
                new AiController.Embedding(
                    UUID.randomUUID(), fingerprint, text, "text-embedding-3-small")));
    assertEquals(0L, s.db.sql("SELECT count(*) FROM ai_call_usage").query(Long.class).single());
    s.db.sql("UPDATE ai_quota_policy SET enabled=true WHERE scope='GLOBAL'").update();
    var first =
        controller.embed(
            new AiController.Embedding(
                UUID.randomUUID(), fingerprint, text, "text-embedding-3-small"));
    var repeated =
        controller.embed(
            new AiController.Embedding(
                UUID.randomUUID(), fingerprint, text, "text-embedding-3-small"));
    assertEquals(first.get("callId").toString(), repeated.get("callId").toString());
    assertEquals(1L, s.db.sql("SELECT count(*) FROM ai_call_usage").query(Long.class).single());
    var environment = new org.springframework.mock.env.MockEnvironment();
    environment.setActiveProfiles("test", "production");
    assertThrows(IllegalStateException.class, () -> new LocalProvider(environment, s.json));
  }

  @Test
  void ownerContextAddsOnlyTaxonomyToSharedQueryAndStaleContextDegradesExplicitly() {
    UUID id = UUID.randomUUID();
    when(http.get(contains("/internal/profile/learner-context")))
        .thenReturn(
            Map.of(
                "jobId",
                id.toString(),
                "attemptId",
                attempt.toString(),
                "selectedSkillId",
                "writing.task2",
                "mistakes",
                List.of(
                    Map.of(
                        "skillId",
                        "grammar.agreement",
                        "patternKey",
                        "agreement",
                        "state",
                        "REPAIRING")),
                "projection",
                Map.of("status", "CURRENT_AS_OF", "revision", 2)));
    controller.enqueue(
        id, "alice", attempt, null, "COACH", Map.of("question", "Explain the agreement rule"));
    assertTrue(engine.runOne());
    var result =
        s.json.readTree(
            s.db
                .sql("SELECT result::text FROM ai_job WHERE id=:id")
                .param("id", id)
                .query(String.class)
                .single());
    assertEquals("CURRENT_AS_OF", result.path("learnerContextNotice").asString());
    var query = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(provider).embed(query.capture(), anyString());
    assertTrue(query.getValue().contains("grammar.agreement"));
    assertFalse(query.getValue().contains("alice"));
    assertFalse(query.getValue().contains("student goes"));
    var shared = org.mockito.ArgumentCaptor.forClass(Object.class);
    verify(http).call(eq("POST"), endsWith("/internal/content/retrieval"), shared.capture());
    var sharedQuery = s.json.valueToTree(shared.getValue()).path("queryText").asString();
    assertTrue(sharedQuery.contains("grammar.agreement"));
    assertFalse(sharedQuery.contains("alice"));
    assertFalse(sharedQuery.contains("student goes"));
    assertTrue(sharedQuery.length() <= 1000);

    UUID stale = UUID.randomUUID();
    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
    controller.enqueue(
        stale, "alice", attempt, null, "COACH", Map.of("question", "Explain the agreement rule"));
    assertTrue(engine.runOne());
    assertEquals(
        "PROFILE_CONTEXT_UNAVAILABLE",
        s.json
            .readTree(
                s.db
                    .sql("SELECT result::text FROM ai_job WHERE id=:id")
                    .param("id", stale)
                    .query(String.class)
                    .single())
            .path("learnerContextNotice")
            .asString());
  }

  @Test
  void mismatchedContextNeverCallsTextProvider() {
    UUID id = UUID.randomUUID();
    when(http.get(contains("/internal/profile/learner-context")))
        .thenReturn(
            Map.of(
                "jobId",
                UUID.randomUUID().toString(),
                "attemptId",
                attempt.toString(),
                "selectedSkillId",
                "writing.task2"));
    controller.enqueue(id, "alice", attempt, null, "COACH", Map.of("question", "Explain"));
    assertTrue(engine.runOne());
    assertEquals(
        "ACCESS_DENIED",
        s.db
            .sql("SELECT error_code FROM ai_job WHERE id=:id")
            .param("id", id)
            .query(String.class)
            .single());
    verify(provider, never()).coach(anyString(), anyString(), anyString(), anyInt());
  }

  @Autowired KnowledgeGenerationService knowledge;

  KnowledgeGenerationService.Request knowledgeRequest(UUID id) {
    return new KnowledgeGenerationService.Request(
        id,
        "grammar.agreement",
        "Academic",
        "Explain agreement",
        List.of(
            new KnowledgeGenerationService.Source(
                chunk, doc, "Plural subjects take plural verbs.")));
  }

  @Test
  void diagnosticSuggestionsUseExistingQuotaWithTheirOwnPromptAndCannotReplayAsKnowledge() {
    var r = knowledgeRequest(UUID.randomUUID());
    var input =
        new KnowledgeGenerationService.Request(
            r.id(), r.skillId(), r.track(), r.objective(), r.sources(), true);
    var result = knowledge.generate(input);
    assertEquals("diagnostic-draft-v1", result.get("promptVersion"));
    assertEquals("SIMULATED", result.get("providerMode"));
    assertTrue(
        s.json.valueToTree(result).path("draft").path("question").asString().contains("___"));
    assertEquals(s.json.valueToTree(result), s.json.valueToTree(knowledge.generate(input)));
    assertThrows(RuntimeException.class, () -> knowledge.generate(r));
    assertEquals(
        "diagnostic-draft-v1",
        s.db
            .sql(
                "SELECT prompt_version FROM ai_call_usage WHERE logical_job_id=:id AND feature='CONTENT_GENERATION'")
            .param("id", r.id())
            .query(String.class)
            .single());
  }

  @Test
  void reusableGenerationIsMeteredIdempotentStructuredDraftOnly() throws Exception {
    UUID id = UUID.randomUUID();
    var request = knowledgeRequest(id);
    var result = knowledge.generate(request);
    assertEquals("SIMULATED", result.get("providerMode"));
    assertEquals("REQUIRED", result.get("semanticReview"));
    assertEquals(s.json.valueToTree(result), s.json.valueToTree(knowledge.generate(request)));
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE logical_job_id=:id")
            .param("id", id)
            .query(Long.class)
            .single());
    var call =
        s.one(
            "SELECT to_jsonb(c)::text FROM ai_call_usage c WHERE logical_job_id=:id",
            Map.of("id", id));
    assertEquals("CONTENT_GENERATION", call.get("feature"));
    assertEquals("knowledge-draft-v1", call.get("prompt_version"));
    assertEquals("system:content", call.get("owner_id"));
    mvc.perform(
            post("/internal/ai/knowledge-generations")
                .with(
                    jwt()
                        .jwt(j -> j.subject("worker").claim("azp", "assessment-worker"))
                        .authorities(new SimpleGrantedAuthority("PERM_KNOWLEDGE_GENERATE")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(request)))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/internal/ai/knowledge-generations")
                .with(
                    jwt()
                        .jwt(j -> j.subject("worker").claim("azp", "content-indexer"))
                        .authorities(new SimpleGrantedAuthority("PERM_KNOWLEDGE_GENERATE")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(request)))
        .andExpect(status().isOk());
  }

  @Test
  void generationChecksQuotaBeforeProviderAndOnlyRetriesZeroCallFailures() {
    UUID id = UUID.randomUUID();
    var input = knowledgeRequest(id);
    s.db.sql("UPDATE ai_quota_policy SET enabled=false WHERE scope='GLOBAL'").update();
    assertEquals(
        "AI_EMERGENCY_PAUSED",
        assertThrows(DomainProblem.class, () -> knowledge.generate(input)).code);
    verify(provider, never()).generateKnowledge(anyString(), anyString(), anyString(), anyInt());
    s.db.sql("UPDATE ai_quota_policy SET enabled=true WHERE scope='GLOBAL'").update();
    assertEquals("SIMULATED", knowledge.generate(input).get("providerMode"));
    UUID timeout = UUID.randomUUID();
    doThrow(new ProviderFailure("AI_PROVIDER_TIMEOUT", null))
        .when(provider)
        .generateKnowledge(anyString(), anyString(), anyString(), anyInt());
    assertThrows(ProviderFailure.class, () -> knowledge.generate(knowledgeRequest(timeout)));
    assertEquals(
        "AI_CALL_OUTCOME_UNKNOWN",
        assertThrows(DomainProblem.class, () -> knowledge.generate(knowledgeRequest(timeout)))
            .code);
    assertEquals(
        "UNKNOWN",
        s.db
            .sql("SELECT state FROM ai_quota_reservation WHERE logical_job_id=:id")
            .param("id", timeout)
            .query(String.class)
            .single());
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE logical_job_id=:id")
            .param("id", timeout)
            .query(Long.class)
            .single());
  }

  @Test
  void malformedUniqueAnswerOrFabricatedEvidenceCannotBecomeReusableDraft() {
    var request = knowledgeRequest(UUID.randomUUID());
    var good =
        provider.generateKnowledge(
            "", s.json(Map.of("sources", request.sources())), "test-text-v1", 2048);
    good.body().answer = 2;
    doReturn(good)
        .when(provider)
        .generateKnowledge(anyString(), anyString(), anyString(), anyInt());
    assertEquals(
        "CONTENT_GENERATION_INVALID",
        assertThrows(DomainProblem.class, () -> knowledge.generate(request)).code);
    assertEquals(
        "FAILED",
        s.db
            .sql("SELECT state FROM knowledge_generation_call WHERE id=:id")
            .param("id", request.id())
            .query(String.class)
            .single());
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE logical_job_id=:id")
            .param("id", request.id())
            .query(Long.class)
            .single());
    good.body().answer = 0;
    good.body().sections.getFirst().quote = "Not present in any supplied source";
    assertEquals(
        "CONTENT_GENERATION_INVALID",
        assertThrows(
                DomainProblem.class,
                () -> KnowledgeGenerationService.validate(good.body(), request.sources()))
            .code);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void interruptedIndexingKeepsUnknownBillingAndBlocksReplay(boolean timeout) {
    String text = "Synthetic reviewed chunk.";
    var command =
        new AiController.Embedding(
            UUID.randomUUID(),
            AiStore.hash(AiStore.hash(text) + ":curated-v1:text-embedding-3-small:1536"),
            text,
            "text-embedding-3-small");
    var lost =
        new com.openai.errors.OpenAIIoException(
            "private details",
            timeout ? new java.net.SocketTimeoutException() : new java.io.EOFException());
    doThrow(lost).when(provider).embedForIndex(anyString(), anyString());
    var failure = assertThrows(DomainProblem.class, () -> controller.embed(command));
    assertEquals(timeout ? "AI_EMBEDDING_TIMEOUT" : "AI_EMBEDDING_IO_UNKNOWN", failure.code);
    assertFalse(failure.getMessage().contains("private details"));
    var sameChunk =
        new AiController.Embedding(UUID.randomUUID(), command.fingerprint(), text, command.model());
    assertEquals(
        "AI_CALL_OUTCOME_UNKNOWN",
        assertThrows(DomainProblem.class, () -> controller.embed(sameChunk)).code);
    verify(provider).embedForIndex(anyString(), anyString());
    assertEquals(
        "AI_CALL_OUTCOME_UNKNOWN",
        s.db
            .sql("SELECT status FROM ai_call_usage WHERE logical_job_id=:id")
            .param("id", command.id())
            .query(String.class)
            .single());
    assertEquals(
        "UNKNOWN",
        s.db
            .sql("SELECT state FROM ai_quota_reservation WHERE logical_job_id=:id")
            .param("id", command.id())
            .query(String.class)
            .single());
  }

  @Test
  void semanticAndSyntheticQueryEmbeddingTagsKeepSystemBudgetAndModelGuards() {
    String text = "plural agreement", model = "text-embedding-3-small";
    for (String chunker : List.of("semantic-v1", "query-preview-v1", "query-eval-v1")) {
      var result =
          controller.embed(
              new AiController.Embedding(
                  UUID.randomUUID(),
                  AiStore.hash(AiStore.hash(text) + ":" + chunker + ":" + model + ":1536"),
                  text,
                  model,
                  chunker));
      assertEquals("SIMULATED", result.get("providerMode"));
      assertNotNull(result.get("accounting"));
    }
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE feature='RAG_PREVIEW_EMBEDDING'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM ai_call_usage WHERE feature='RAG_EVAL_EMBEDDING'")
            .query(Long.class)
            .single());
  }

  @Test
  void incidentsDeduplicateAuthorizeAndRequireSavedVersionWithoutPrivatePayload() throws Exception {
    s.db.sql("TRUNCATE incident_signal,operational_incident").update();
    UUID event = UUID.randomUUID();
    var input =
        new IncidentService.Signal(event, "practice-service", "local", "QUEUE_STALLED", "WARNING");
    var monitor =
        jwt()
            .jwt(j -> j.subject("monitor").claim("azp", "ops-monitor"))
            .authorities(new SimpleGrantedAuthority("PERM_INCIDENT_WRITE"));
    var operator =
        jwt()
            .jwt(j -> j.subject("operator"))
            .authorities(new SimpleGrantedAuthority("PERM_AI_OPERATOR"));
    var viewer =
        jwt()
            .jwt(j -> j.subject("viewer"))
            .authorities(new SimpleGrantedAuthority("PERM_AI_VIEWER"));
    mvc.perform(
            post("/internal/ai/incidents")
                .with(
                    jwt()
                        .jwt(j -> j.claim("azp", "assessment-worker"))
                        .authorities(new SimpleGrantedAuthority("PERM_INCIDENT_WRITE")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(input)))
        .andExpect(status().isForbidden());
    String result =
        mvc.perform(
                post("/internal/ai/incidents")
                    .with(monitor)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(s.json(input)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    var item = s.parse(result);
    String id = item.get("id").toString();
    mvc.perform(
            post("/internal/ai/incidents")
                .with(monitor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(input)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.occurrences").value(1));
    mvc.perform(
            post("/internal/ai/incidents")
                .with(monitor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    s.json(
                        new IncidentService.Signal(
                            UUID.randomUUID(),
                            "practice-service",
                            "local",
                            "QUEUE_STALLED",
                            "CRITICAL"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.occurrences").value(2))
        .andExpect(jsonPath("$.severity").value("CRITICAL"));
    mvc.perform(
            get("/api/v1/admin/incidents")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_LEARNER"))))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/admin/incidents").with(viewer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1));
    String key = UUID.randomUUID().toString(),
        body = "{\"expectedVersion\":1,\"reason\":\"Operator investigated the synthetic queue\"}";
    mvc.perform(
            post("/api/v1/admin/incidents/" + id + "/acknowledge")
                .with(viewer)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isForbidden());
    for (int n = 0; n < 2; n++)
      mvc.perform(
              post("/api/v1/admin/incidents/" + id + "/acknowledge")
                  .with(operator)
                  .header("Idempotency-Key", key)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.state").value("ACKNOWLEDGED"))
          .andExpect(jsonPath("$.version").value(2));
    mvc.perform(
            post("/api/v1/admin/incidents/" + id + "/resolve")
                .with(operator)
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isConflict());
    mvc.perform(
            post("/api/v1/admin/incidents/" + id + "/resolve")
                .with(operator)
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace(":1", ":2")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("RESOLVED"));
    assertFalse(result.contains("owner"));
    assertFalse(result.contains("payload"));
    assertEquals(
        2,
        s.db
            .sql("SELECT count(*) FROM admin_audit_event WHERE action LIKE 'INCIDENT_%'")
            .query(Integer.class)
            .single());
    mvc.perform(
            post("/internal/ai/incidents")
                .with(monitor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    s.json(
                        new IncidentService.Signal(
                            UUID.randomUUID(),
                            "practice-service",
                            "local",
                            "PRIVATE_ESSAY_TEXT",
                            "WARNING"))))
        .andExpect(status().isUnprocessableContent());
  }

  @Test
  void recordedSpeakingUsesPrivateFrozenTranscriptAndOnlySupportedLanguageCriteria()
      throws Exception {
    UUID sid = UUID.randomUUID();
    var voice = new LinkedHashMap<String, Object>();
    voice.put("id", sid.toString());
    voice.put("ownerId", "alice");
    voice.put("phase", "FINAL");
    voice.put("contextAttemptId", null);
    voice.put("transcript", "PRIVATE Many student goes to university.");
    voice.put(
        "cue",
        Map.of(
            "version",
            "personal-topic-v1",
            "prompt",
            "PRIVATE user topic",
            "skillId",
            "grammar.agreement",
            "objective",
            "Subject verb agreement"));
    when(http.get(contains("/internal/practice/voice-snapshots/"))).thenReturn(voice);
    var jwt =
        org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test-only")
            .header("alg", "none")
            .subject("alice")
            .build();
    var speaking = new SpeakingEvaluationController(s, engine);
    speaking.create(jwt, new SpeakingEvaluationController.Start(sid));
    speaking.create(jwt, new SpeakingEvaluationController.Start(sid));
    assertEquals(1L, s.db.sql("SELECT count(*) FROM ai_job").query(Long.class).single());
    assertTrue(engine.runOne());
    var output = s.json.valueToTree(speaking.get(jwt, sid).get("result"));
    var generated = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(provider).generate(anyString(), generated.capture(), anyString(), anyInt());
    assertFalse(generated.getValue().contains("ownerId"));
    assertFalse(generated.getValue().contains(sid.toString()));
    assertEquals(3, output.path("criteria").size());
    assertTrue(output.path("scoreEstimate").isNull());
    assertEquals("grounded-speaking-v1", output.path("promptVersion").asString());
    assertEquals(sid.toString(), output.path("voiceSnapshotId").asString());
    assertFalse(output.has("pronunciationScore"));
    var query = org.mockito.ArgumentCaptor.forClass(Object.class);
    verify(http).call(eq("POST"), endsWith("/retrieval"), query.capture());
    assertFalse(s.json(query.getValue()).contains("PRIVATE"));
    verify(http, never()).get(contains("/learner-context"));
    when(http.call(eq("POST"), endsWith("/retrieval/verify"), any()))
        .thenThrow(AiStore.error(422, "RAG_CITATION_INVALID", "revoked"));
    assertThrows(DomainProblem.class, () -> speaking.get(jwt, sid));
  }

  @Test
  void frozenSpeakingCanRecoverAfterKnownFailureButNeverReplayUnknownBilling() {
    UUID sid = UUID.randomUUID();
    when(http.get(contains("/internal/practice/voice-snapshots/")))
        .thenReturn(
            Map.of(
                "id",
                sid.toString(),
                "ownerId",
                "alice",
                "phase",
                "FINAL",
                "transcript",
                "saved private turn"));
    var jwt =
        org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test-only")
            .header("alg", "none")
            .subject("alice")
            .build();
    var speaking = new SpeakingEvaluationController(s, engine);
    var created = speaking.create(jwt, new SpeakingEvaluationController.Start(sid)).getBody();
    UUID id = UUID.fromString(created.get("id").toString());
    s.db
        .sql(
            "UPDATE ai_job SET state='FAILED',revision=1,error_code='AI_PROVIDER_NOT_CONFIGURED' WHERE id=:id")
        .param("id", id)
        .update();
    UUID key = UUID.randomUUID();
    speaking.retry(jwt, sid, key, new SpeakingEvaluationController.Retry(1));
    speaking.retry(jwt, sid, key, new SpeakingEvaluationController.Retry(1));
    assertEquals("QUEUED", speaking.get(jwt, sid).get("state"));
    s.db.sql("UPDATE ai_job SET state='FAILED' WHERE id=:id").param("id", id).update();
    var held = ledger.reserve(id, "alice", "SPEAKING_AUDIO", "test-text-v1", 10, 10, "TEXT");
    ledger.settle(held.id(), null, "AI_CALL_OUTCOME_UNKNOWN", 1);
    assertThrows(
        DomainProblem.class,
        () ->
            speaking.retry(jwt, sid, UUID.randomUUID(), new SpeakingEvaluationController.Retry(2)));
  }

  @Test
  void identityAuditIsDurableIdempotentAndRequiresFreshSecurityAdmin() throws Exception {
    UUID request = UUID.randomUUID();
    var body =
        new LinkedHashMap<String, Object>(
            Map.of(
                "requestId",
                request,
                "target",
                UUID.randomUUID(),
                "role",
                "KNOWLEDGE_PUBLISHER",
                "granted",
                true,
                "reason",
                "Synthetic local role change",
                "phase",
                "REQUESTED"));
    body.put("observedGranted", false);
    var operator =
        jwt()
            .jwt(j ->
                j.subject("security-operator")
                    .claim("scope", "openid kc-admin-api")
                    .claim("azp", "bandup-bff")
                    .claim("auth_time", java.time.Instant.now().getEpochSecond()))
            .authorities(new SimpleGrantedAuthority("PERM_SECURITY_ADMIN"));
    for (int count = 0; count < 2; count++)
      mvc.perform(
              post("/api/v1/admin/identity-audit")
                  .with(operator)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(s.json(body)))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.phase").value("REQUESTED"));
    assertEquals(
        1L,
        s.db
            .sql("SELECT count(*) FROM admin_audit_event WHERE action='IDENTITY_ROLE_REQUESTED'")
            .query(Long.class)
            .single());
    body.put("phase", "VERIFIED");
    body.put("observedGranted", true);
    mvc.perform(
            post("/api/v1/admin/identity-audit")
                .with(operator)
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(body)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.outcome").value("VERIFIED"));
    body.put("phase", "REQUESTED");
    body.put("observedGranted", false);
    mvc.perform(
            post("/api/v1/admin/identity-audit")
                .with(operator)
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(body)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.outcome").value("VERIFIED"));
    body.put("reason", "Changed input for same key");
    mvc.perform(
            post("/api/v1/admin/identity-audit")
                .with(operator)
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(body)))
        .andExpect(status().isConflict());
    mvc.perform(
            post("/api/v1/admin/identity-audit")
                .with(jwt().authorities(new SimpleGrantedAuthority("PERM_AI_VIEWER")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(body)))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/admin/identity-audit")
                .with(
                    jwt()
                        .jwt(j ->
                            j.claim("azp", "bandup-bff")
                                .claim(
                                    "auth_time",
                                    java.time.Instant.now().minusSeconds(301).getEpochSecond()))
                        .authorities(new SimpleGrantedAuthority("PERM_SECURITY_ADMIN")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(s.json(body)))
        .andExpect(status().isForbidden());
  }

  private void profileUnavailable() {
    when(http.get(contains("/internal/profile/learner-context")))
        .thenThrow(
            AiStore.error(503, "SERVICE_TEMPORARILY_UNAVAILABLE", "Synthetic profile outage"));
  }

  private org.springframework.security.oauth2.jwt.Jwt coachUser(String owner) {
    return org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
        .header("alg", "none")
        .subject(owner)
        .build();
  }

  @Test
  void coachReplayAndPeerIsolation() {
    profileUnavailable();
    var user = coachUser("alice");
    var thread =
        UUID.fromString(
            controller
                .createThread(
                    user, UUID.randomUUID(), new AiController.ThreadInput(attempt, "COACH"))
                .get("id")
                .toString());
    var key = UUID.randomUUID();
    var question = new AiController.Message("Explain subject agreement.");
    var sent = controller.message(user, thread, key, question).getBody();
    assertEquals(
        sent.get("id").toString(),
        controller.message(user, thread, key, question).getBody().get("id").toString());
    assertTrue(engine.runOne());
    assertFalse(engine.runOne());
    verify(provider).coach(anyString(), anyString(), anyString(), anyInt());
    assertThrows(DomainProblem.class, () -> controller.thread(coachUser("bob"), thread));
    assertTrue(engine.messages("bob", thread, null).isEmpty());
  }

  @Test
  void coachEmptyRetrievalBlocksGeneration() {
    profileUnavailable();
    when(http.call(eq("POST"), contains("/retrieval"), any()))
        .thenReturn(Map.of("status", "EMPTY"));
    UUID id = UUID.randomUUID();
    controller.enqueue(
        id, "alice", attempt, null, "COACH", Map.of("question", "How do I improve?"));
    assertTrue(engine.runOne());
    assertEquals("RAG_NO_CONTEXT", controller.ownJob(coachUser("alice"), id).get("errorCode"));
    verify(provider, never()).coach(anyString(), anyString(), anyString(), anyInt());
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
  void coachTopic(int number) throws Exception {
    profileUnavailable();
    CoachTopics.run(this, coachUser("alice"), number);
  }
}
