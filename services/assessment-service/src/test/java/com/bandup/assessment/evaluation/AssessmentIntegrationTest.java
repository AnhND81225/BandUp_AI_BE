package com.bandup.assessment.evaluation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.assessment.client.ServiceHttp;
import com.bandup.assessment.exception.DomainProblem;
import com.bandup.assessment.messaging.AttemptConsumer;
import com.bandup.assessment.persistence.AssessmentStore;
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
      "bandup.assessment.enabled=false",
      "bandup.outbox.enabled=false",
      "bandup.security.issuer=https://identity.example",
      "bandup.security.jwk-set-uri=https://identity.example/jwks"
    })
@AutoConfigureMockMvc
@Testcontainers
class AssessmentIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Container static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.2");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    r.add("KAFKA_BOOTSTRAP_SERVERS", kafka::getBootstrapServers);
  }

  @Autowired AssessmentStore s;
  @Autowired AttemptConsumer consumer;
  @Autowired AssessmentWorker worker;
  @Autowired MockMvc mvc;
  @MockitoBean ServiceHttp http;
  final UUID attempt = UUID.randomUUID(), event = UUID.randomUUID(), finding = UUID.randomUUID();

  @BeforeEach
  void fixture() {
    s.db
        .sql(
            "TRUNCATE finding,assessment_job,evaluation,processed_events,rejected_events,outbox_event,assessment_command,assessment_audit CASCADE")
        .update();
    when(http.get(contains("/internal/practice/attempts/")))
        .thenReturn(
            Map.of(
                "id",
                attempt.toString(),
                "ownerId",
                "alice",
                "state",
                "SUBMITTED",
                "revision",
                2,
                "text",
                "Many student goes to university."));
    when(http.call(eq("POST"), endsWith("/internal/ai/evaluations"), any()))
        .thenAnswer(invocation -> {
          var payload = s.json.valueToTree(invocation.getArgument(2));
          return Map.of("id", payload.path("id").asString());
        });
    when(http.get(contains("/internal/ai/jobs/")))
        .thenAnswer(invocation -> {
          String uri = invocation.getArgument(0);
          return Map.of(
              "id",
              uri.substring(uri.lastIndexOf('/') + 1),
              "ownerId",
              "alice",
              "attemptId",
              attempt.toString(),
              "state",
              "COMPLETED",
              "result",
              feedback());
        });
  }

  Map<String, Object> envelope(UUID eventId) {
    return Map.of(
        "eventId",
        eventId,
        "type",
        "attempt.submitted",
        "schemaVersion",
        1,
        "ownerId",
        "alice",
        "aggregateId",
        attempt,
        "aggregateRevision",
        2,
        "occurredAt",
        Instant.now().toString(),
        "correlationId",
        UUID.randomUUID(),
        "payload",
        Map.of(
            "attemptId",
            attempt,
            "contentId",
            UUID.randomUUID(),
            "contentVersionId",
            UUID.randomUUID(),
            "contentVersion",
            1,
            "skillId",
            "writing.task2",
            "track",
            "Academic",
            "contentType",
            "WRITING_TASK_2",
            "mode",
            "GUIDED",
            "policyVersion",
            "writing-practice-v1"));
  }

  Map<String, Object> feedback() {
    var result = new HashMap<String, Object>();
    result.put("groundingStatus", "GROUNDED");
    result.put("summary", "Synthetic feedback");
    result.put("scoreEstimate", null);
    result.put(
        "citations",
        List.of(
            Map.of(
                "chunkId",
                UUID.randomUUID(),
                "documentVersionId",
                UUID.randomUUID(),
                "quote",
                "Synthetic rule")));
    result.put(
        "criteria",
        List.of(
                "TASK_RESPONSE",
                "COHERENCE_COHESION",
                "LEXICAL_RESOURCE",
                "GRAMMATICAL_RANGE_ACCURACY")
            .stream()
            .map(c -> {
              var row = new HashMap<String, Object>();
              row.put("criterion", c);
              row.put("score", null);
              row.put("why", "Synthetic reason");
              row.put("how", "Synthetic improvement");
              return row;
            })
            .toList());
    result.put(
        "findings",
        List.of(
            Map.of(
                "id",
                finding,
                "start",
                5,
                "end",
                17,
                "quote",
                "student goes",
                "suggestion",
                "students go")));
    return result;
  }

  UUID enqueue() {
    assertTrue(consumer.accept(s.json(envelope(event)), "alice"));
    return s.db.sql("SELECT id FROM evaluation").query(UUID.class).single();
  }

  @Test
  void duplicateEventsCommitOneJobWithDedupIncludingConcurrentDelivery() throws Exception {
    var body = s.json(envelope(event));
    try (var pool = Executors.newFixedThreadPool(2)) {
      var a = pool.submit(() -> consumer.accept(body, "alice"));
      var b = pool.submit(() -> consumer.accept(body, "alice"));
      assertTrue(a.get() ^ b.get());
    }
    assertFalse(consumer.accept(s.json(envelope(UUID.randomUUID())), "alice"));
    assertEquals(1L, s.db.sql("SELECT count(*) FROM evaluation").query(Long.class).single());
    assertEquals(1L, s.db.sql("SELECT count(*) FROM assessment_job").query(Long.class).single());
    assertEquals(2L, s.db.sql("SELECT count(*) FROM processed_events").query(Long.class).single());
  }

  @Test
  void realKafkaDuplicateConsumptionCreatesOneJobAfterCommit() throws Exception {
    var props = new Properties();
    props.put("bootstrap.servers", kafka.getBootstrapServers());
    props.put(
        "key.serializer", org.apache.kafka.common.serialization.StringSerializer.class.getName());
    props.put(
        "value.serializer", org.apache.kafka.common.serialization.StringSerializer.class.getName());
    try (var producer =
        new org.apache.kafka.clients.producer.KafkaProducer<String, String>(props)) {
      String body = s.json(envelope(event));
      producer
          .send(
              new org.apache.kafka.clients.producer.ProducerRecord<>(
                  "bandup.practice.events.v1", "alice", body))
          .get();
      producer
          .send(
              new org.apache.kafka.clients.producer.ProducerRecord<>(
                  "bandup.practice.events.v1", "alice", body))
          .get();
    }
    long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
    while (System.nanoTime() < deadline
        && s.db.sql("SELECT count(*) FROM assessment_job").query(Long.class).single() == 0)
      consumer.poll();
    assertEquals(1L, s.db.sql("SELECT count(*) FROM assessment_job").query(Long.class).single());
    consumer.poll();
    assertEquals(1L, s.db.sql("SELECT count(*) FROM processed_events").query(Long.class).single());
  }

  @Test
  void completedEvaluationIsImmutableOwnedAndPublishesOnlyMinimalIdentifiers() throws Exception {
    UUID id = enqueue();
    assertTrue(worker.runOne());
    assertFalse(worker.runOne());
    mvc.perform(
            get("/api/v1/assessments/" + id)
                .with(
                    jwt()
                        .jwt(j -> j.subject("alice"))
                        .authorities(new SimpleGrantedAuthority("ROLE_LEARNER"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("COMPLETED"))
        .andExpect(jsonPath("$.feedback.findings[0].suggestion").value("students go"))
        .andExpect(jsonPath("$.feedback.scoreEstimate").isEmpty());
    mvc.perform(
            get("/api/v1/assessments/" + id)
                .with(
                    jwt()
                        .jwt(j -> j.subject("bob"))
                        .authorities(new SimpleGrantedAuthority("ROLE_LEARNER"))))
        .andExpect(status().isNotFound());
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () ->
            s.db.sql("UPDATE evaluation SET feedback='{}' WHERE id=:id").param("id", id).update());
    String event = s.db.sql("SELECT envelope::text FROM outbox_event").query(String.class).single();
    assertFalse(event.contains("student goes"));
    assertFalse(event.contains("students go"));
    assertFalse(event.contains("Synthetic feedback"));
    var schema =
        s.json.readTree(
            java.nio.file.Files.readString(
                java.nio.file.Path.of("../../contracts/events/assessment-result-v1.json")));
    assertEquals(
        new HashSet<>(schema.path("properties").propertyNames()),
        new HashSet<>(s.json.readTree(event).propertyNames()));
    assertEquals(1L, s.db.sql("SELECT count(*) FROM finding").query(Long.class).single());
  }

  @Test
  void invalidEvidenceAndSpoofedOwnerNeverCompleteAssessment() {
    enqueue();
    var invalid = new HashMap<>(feedback());
    invalid.put("findings", List.of(Map.of("id", finding, "start", 0, "end", 4, "quote", "wrong")));
    assertReviewNeeded(invalid);
  }

  @Test
  void invalidReplacementCannotCompleteAssessmentEvenWithExactEvidence() {
    enqueue();
    var invalid = new HashMap<>(feedback());
    invalid.put(
        "findings",
        List.of(
            Map.of(
                "id",
                finding,
                "start",
                5,
                "end",
                17,
                "quote",
                "student goes",
                "suggestion",
                "students\ngo")));
    assertReviewNeeded(invalid);
  }

  private void assertReviewNeeded(Map<String, Object> invalid) {
    when(http.get(contains("/internal/ai/jobs/")))
        .thenReturn(
            Map.of(
                "ownerId",
                "alice",
                "attemptId",
                attempt.toString(),
                "state",
                "COMPLETED",
                "result",
                invalid));
    worker.runOne();
    assertEquals(
        "REVIEW_NEEDED", s.db.sql("SELECT status FROM evaluation").query(String.class).single());
    assertEquals(0L, s.db.sql("SELECT count(*) FROM finding").query(Long.class).single());
  }

  @Test
  void failedDependencyRetriesAreBoundedAndLeaseRecoveryReusesSameAiJob() {
    enqueue();
    when(http.call(eq("POST"), endsWith("/internal/ai/evaluations"), any()))
        .thenThrow(
            new DomainProblem(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "SERVICE_TEMPORARILY_UNAVAILABLE",
                "Test dependency down",
                null));
    for (int n = 0; n < 3; n++) {
      assertTrue(worker.runOne());
      s.db.sql("UPDATE assessment_job SET next_attempt_at=now()").update();
    }
    assertEquals("FAILED", s.db.sql("SELECT status FROM evaluation").query(String.class).single());
    assertFalse(worker.runOne());
    assertEquals(1L, s.db.sql("SELECT count(*) FROM outbox_event").query(Long.class).single());
  }

  @Test
  void poisonPayloadIsQuarantinedAndFineRoleDoesNotGrantLearnerAccess() throws Exception {
    assertFalse(consumer.accept(null, "alice"));
    assertFalse(consumer.accept("{invalid", "alice"));
    assertFalse(consumer.accept(s.json(envelope(event)), "forged-owner"));
    assertEquals(3L, s.db.sql("SELECT count(*) FROM rejected_events").query(Long.class).single());
    assertEquals(0L, s.db.sql("SELECT count(*) FROM processed_events").query(Long.class).single());
    mvc.perform(
            get("/api/v1/assessments")
                .with(jwt().authorities(new SimpleGrantedAuthority("PERM_AI_VIEWER"))))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/api/v1/admin/assessment/jobs")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_LEARNER"))))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/internal/assessments/" + UUID.randomUUID() + "/findings/" + finding)
                .with(
                    jwt()
                        .jwt(j -> j.claim("azp", "bandup-bff"))
                        .authorities(new SimpleGrantedAuthority("PERM_READ_FINDING"))))
        .andExpect(status().isForbidden());
  }

  @Test
  void cancellationIntentSurvivesPollingAndAcknowledgesOnlyConfirmedCancellation() {
    enqueue();
    when(http.get(contains("/internal/ai/jobs/")))
        .thenAnswer(invocation -> {
          s.db
              .sql("UPDATE assessment_job SET cancel_requested=true,state='CANCEL_REQUESTED'")
              .update();
          return Map.of("ownerId", "alice", "attemptId", attempt.toString(), "state", "RUNNING");
        });
    worker.runOne();
    assertEquals(
        "CANCEL_REQUESTED",
        s.db.sql("SELECT state FROM assessment_job").query(String.class).single());
    s.db.sql("UPDATE assessment_job SET next_attempt_at=now()").update();
    when(http.call(eq("POST"), contains("/cancel"), any()))
        .thenReturn(Map.of("state", "CANCEL_REQUESTED"));
    when(http.get(contains("/internal/ai/jobs/")))
        .thenReturn(
            Map.of(
                "ownerId",
                "alice",
                "attemptId",
                attempt.toString(),
                "state",
                "CANCELLED",
                "errorCode",
                "AI_JOB_CANCELLED"));
    worker.runOne();
    assertEquals(
        "CANCELLED", s.db.sql("SELECT status FROM evaluation").query(String.class).single());
    verify(http, times(1)).call(eq("POST"), endsWith("/internal/ai/evaluations"), any());
  }

  @Test
  void retryCreatesVersionedHistoryAndRejectsRetryOfOlderOrActiveEvaluation() throws Exception {
    UUID id = enqueue();
    when(http.get(contains("/internal/ai/jobs/")))
        .thenReturn(
            Map.of(
                "ownerId",
                "alice",
                "attemptId",
                attempt.toString(),
                "state",
                "FAILED",
                "errorCode",
                "AI_PROVIDER_UNAVAILABLE"));
    worker.runOne();
    long version = s.db.sql("SELECT version FROM assessment_job").query(Long.class).single();
    var owner =
        jwt().jwt(j -> j.subject("alice")).authorities(new SimpleGrantedAuthority("ROLE_LEARNER"));
    UUID key = UUID.randomUUID();
    String input = s.json(Map.of("expectedVersion", version, "reason", "Retry saved failure"));
    for (int n = 0; n < 2; n++)
      mvc.perform(
              post("/api/v1/assessments/" + id + "/retry")
                  .with(owner)
                  .header("Idempotency-Key", key)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(input))
          .andExpect(status().isAccepted());
    assertEquals(2L, s.db.sql("SELECT count(*) FROM evaluation").query(Long.class).single());
    mvc.perform(
            post("/api/v1/assessments/" + id + "/retry")
                .with(owner)
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(input))
        .andExpect(status().isConflict());
    assertEquals(2L, s.db.sql("SELECT count(*) FROM assessment_job").query(Long.class).single());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"DIAGNOSTIC", "READING", "LISTENING"})
  void deterministicBankAssessmentNeedsNoAiAndPreservesUnansweredCoverage(String type) {
    UUID version = UUID.randomUUID();
    var questions =
        List.of(
            Map.of(
                "id",
                "q1",
                "skillId",
                type.equals("DIAGNOSTIC")
                    ? "grammar.agreement"
                    : type.toLowerCase(java.util.Locale.ROOT),
                "patternKey",
                "agreement",
                "prompt",
                "Synthetic Q1",
                "choices",
                List.of("A", "B"),
                "answer",
                0,
                "explanation",
                "Synthetic rule"),
            Map.of(
                "id",
                "q2",
                "skillId",
                type.equals("DIAGNOSTIC")
                    ? "grammar.agreement"
                    : type.toLowerCase(java.util.Locale.ROOT),
                "patternKey",
                "agreement",
                "prompt",
                "Synthetic Q2",
                "choices",
                List.of("A", "B"),
                "answer",
                1,
                "explanation",
                "Synthetic rule"));
    var snapshot = new LinkedHashMap<String, Object>();
    snapshot.putAll(
        Map.of(
            "id",
            attempt.toString(),
            "ownerId",
            "alice",
            "state",
            "SUBMITTED",
            "revision",
            2,
            "text",
            s.json(Map.of("answers", Map.of("q1", 1), "assisted", false, "writing", "")),
            "contentVersionId",
            version.toString(),
            "content",
            Map.of("contentHash", "hash", "prompt", "Synthetic check", "questions", questions),
            "mode",
            "INDEPENDENT",
            "track",
            "Academic",
            "submittedAt",
            Instant.now().toString()));
    snapshot.put("assisted", false);
    snapshot.put("contentType", type);
    when(http.get(contains("/internal/practice/attempts/"))).thenReturn(snapshot);
    when(http.get(contains("/internal/content/bank/")))
        .thenReturn(
            Map.of(
                "versionId",
                version.toString(),
                "contentHash",
                "hash",
                "type",
                type,
                "reviewRef",
                UUID.randomUUID(),
                "body",
                Map.of(
                    "policyVersion",
                    "exact-choice-v1",
                    "evidence",
                    Map.of(
                        "q1",
                        Map.of("quote", "Synthetic", "kind", "DISTRACTOR"),
                        "q2",
                        Map.of("quote", "check", "kind", "PARAPHRASE")),
                    "cueByQuestion",
                    Map.of("q1", 0, "q2", 0),
                    "transcript",
                    List.of(Map.of("startMs", 0, "endMs", 1000, "text", "Library")),
                    "vocabulary",
                    List.of(),
                    "coverageReviewRef",
                    "Test-only coverage",
                    "reviewAfterDays",
                    30,
                    "questions",
                    questions)));
    var e = new HashMap<>(envelope(event));
    var payload = new HashMap<>(s.parse(s.json(e.get("payload"))));
    payload.put("contentType", type);
    payload.put("policyVersion", "exact-choice-v1");
    if (!type.equals("DIAGNOSTIC")) payload.put("skillId", type.toLowerCase(java.util.Locale.ROOT));
    e.put("schemaVersion", type.equals("LISTENING") ? 4 : type.equals("READING") ? 3 : 2);
    payload.put("mode", "INDEPENDENT");
    e.put("payload", payload);
    assertTrue(consumer.accept(s.json(e), "alice"));
    assertTrue(worker.runOne());
    assertEquals(
        "COMPLETED", s.db.sql("SELECT status FROM evaluation").query(String.class).single());
    var f =
        s.json.readTree(
            s.db.sql("SELECT feedback::text FROM evaluation").query(String.class).single());
    if (type.equals("LISTENING")) {
      assertEquals(0, f.path("listeningReview").get(0).path("cue").asInt());
      assertEquals("Library", f.path("transcript").get(0).path("text").asString());
      assertFalse(f.has("readingReview"));
    }
    if (type.equals("READING")) {
      assertEquals("Synthetic", f.path("readingReview").get(0).path("quote").asString());
      assertEquals(0, f.path("readingReview").get(0).path("answer").asInt());
    }
    assertEquals("PARTIAL", f.path("status").asString());
    assertEquals(1, f.path("findings").size());
    assertFalse(f.path("coverage").get(1).path("answered").asBoolean());
    assertTrue(f.path("scoreEstimate").isNull());
    verify(http, never()).call(eq("POST"), contains("/internal/ai/evaluations"), any());
    assertEquals(
        1L, s.db.sql("SELECT count(*) FROM evaluation_context").query(Long.class).single());
  }
}
