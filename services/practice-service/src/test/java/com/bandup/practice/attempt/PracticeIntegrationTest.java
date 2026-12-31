package com.bandup.practice.attempt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.practice.client.AiClient;
import com.bandup.practice.client.ContentClient;
import com.bandup.practice.config.StagingSafety;
import com.bandup.practice.exception.PracticeProblem;
import com.bandup.practice.messaging.OutboxRelay;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.serialization.StringDeserializer;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
    properties = {
      "bandup.security.issuer=https://identity.example/realms/bandup",
      "bandup.security.jwk-set-uri=https://identity.example/certs",
      "bandup.outbox.enabled=false"
    })
@AutoConfigureMockMvc
@Testcontainers
class PracticeIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Container static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.2");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("KAFKA_BOOTSTRAP_SERVERS", kafka::getBootstrapServers);
  }

  @Autowired TimedExams exams;
  @Autowired MockMvc mvc;
  @Autowired org.springframework.jdbc.core.simple.JdbcClient db;
  @Autowired tools.jackson.databind.ObjectMapper mapper;
  @Autowired OutboxRelay relay;
  @Autowired org.springframework.transaction.PlatformTransactionManager manager;
  @MockitoBean ContentClient content;
  @MockitoBean AiClient ai;
  final UUID contentId = UUID.randomUUID(), versionId = UUID.randomUUID();

  private RequestPostProcessor learner(String subject) {
    return jwt()
        .jwt(j -> j.subject(subject))
        .authorities(new SimpleGrantedAuthority("ROLE_LEARNER"));
  }

  private static void assertOutsideTransaction() {
    assertFalse(
        org.springframework.transaction.support.TransactionSynchronizationManager
            .isActualTransactionActive(),
        "Content Service must not run inside the Practice transaction");
  }

  @BeforeEach
  void fixture() {
    // Fresh, exclusively owned Testcontainers DB only. Never an existing deployment/volume.
    db.sql("TRUNCATE outbox_event,idempotency_record,response,attempt,practice_session CASCADE")
        .update();
    org.mockito.Mockito.when(
            content.current(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(contentId),
                org.mockito.ArgumentMatchers.eq(versionId)))
        .thenReturn(
            Map.of(
                "id",
                contentId.toString(),
                "versionId",
                versionId.toString(),
                "revision",
                3,
                "skillId",
                "writing.task2",
                "track",
                "Academic",
                "type",
                "WRITING_TASK_2",
                "prompt",
                "Synthetic reviewed practice question",
                "title",
                "Test question",
                "minutes",
                40,
                "minWords",
                250));
  }

  private Map<String, Object> parse(String value) {
    return mapper.readValue(
        value, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  private Map<String, Object> postJson(String path, Object body, String subject, int expected)
      throws Exception {
    return parse(
        mvc.perform(
                post("/api/v1/practice" + path)
                    .with(learner(subject))
                    .header("Idempotency-Key", UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(body)))
            .andExpect(status().is(expected))
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  private Map<String, Object> start(String owner) throws Exception {
    var session = postJson("/sessions", Map.of("mode", "GUIDED", "track", "Academic"), owner, 200);
    return postJson(
        "/attempts",
        Map.of(
            "sessionId", session.get("id"), "contentId", contentId, "contentVersionId", versionId),
        owner,
        200);
  }

  private Map<String, Object> save(String id, String text, long revision, String owner, int status)
      throws Exception {
    return parse(
        mvc.perform(
                patch("/api/v1/practice/attempts/" + id + "/draft")
                    .with(learner(owner))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            Map.of("text", text, "expectedRevision", revision))))
            .andExpect(status().is(status))
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  @Test
  void correctionResultsStayBoundToEachSubmittedRevision() throws Exception {
    var attempt = start("alice");
    var attemptId = attempt.get("id").toString();
    save(attemptId, "A saved response", 0, "alice", 200);
    postJson("/attempts/" + attemptId + "/submit", Map.of("expectedRevision", 1), "alice", 202);
    var session = attempt.get("sessionId");
    var finding = UUID.randomUUID();
    var assessment = UUID.randomUUID();
    var job1 = UUID.randomUUID().toString();
    var job2 = UUID.randomUUID().toString();
    when(ai.call(any(), eq("POST"), eq("/api/v1/ai/revision-checks"), any(), any()))
        .thenReturn(Map.of("id", job1))
        .thenReturn(Map.of("id", job2));
    var revisions = List.of("Many students go.\n", "Many students goes.");
    var ids = new ArrayList<String>();
    for (var revision : revisions) {
      var response =
          postJson(
              "/sessions/" + session + "/steps/" + finding + "/check",
              Map.of(
                  "attemptId",
                  attemptId,
                  "assessmentId",
                  assessment,
                  "findingId",
                  finding,
                  "revision",
                  revision),
              "alice",
              202);
      ids.add(response.get("id").toString());
    }
    var base = "/api/v1/practice/step-checks/";
    mvc.perform(get(base + ids.get(0)).with(learner("bob"))).andExpect(status().isNotFound());
    Map<String, Object> passed =
        Map.of(
            "id",
            job1,
            "attemptId",
            attemptId,
            "feature",
            "REVISION",
            "state",
            "COMPLETED",
            "result",
            Map.of("passed", true));
    var failed = new HashMap<>(passed);
    failed.put("id", job2);
    failed.put("result", Map.of("passed", false));
    var otherAttempt = new HashMap<>(failed);
    otherAttempt.put("attemptId", UUID.randomUUID().toString());
    var otherFeature = new HashMap<>(failed);
    otherFeature.put("feature", "COACH");
    when(ai.call(any(), eq("GET"), eq("/api/v1/ai/jobs/" + job2), isNull(), isNull()))
        .thenReturn(passed)
        .thenReturn(otherAttempt)
        .thenReturn(otherFeature)
        .thenReturn(failed);
    for (int mismatch = 0; mismatch < 3; mismatch++) {
      mvc.perform(get(base + ids.get(1)).with(learner("alice"))).andExpect(status().isBadGateway());
    }
    assertEquals(
        "QUEUED",
        db.sql("SELECT state FROM session_step_attempt WHERE id=:id")
            .param("id", UUID.fromString(ids.get(1)))
            .query(String.class)
            .single());
    when(ai.call(any(), eq("GET"), eq("/api/v1/ai/jobs/" + job1), isNull(), isNull()))
        .thenReturn(passed);
    for (int i : List.of(1, 0, 0)) {
      mvc.perform(get(base + ids.get(i)).with(learner("alice")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.revision").value(revisions.get(i)))
          .andExpect(jsonPath("$.job.result.passed").value(i == 0));
    }
    assertEquals(
        1,
        db.sql("SELECT count(*) FROM outbox_event WHERE event_type LIKE 'correction.completed:%'")
            .query(Integer.class)
            .single());
  }

  @Test
  void ownerAndRoleChecksAreIndependentAndInputsCannotChooseIdentity() throws Exception {
    mvc.perform(get("/api/v1/practice/attempts/" + UUID.randomUUID()))
        .andExpect(status().isUnauthorized());
    for (String role : List.of("ADMIN", "CONTENT_AUTHOR", "CONTENT_REVIEWER"))
      mvc.perform(
              post("/api/v1/practice/sessions")
                  .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role)))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{}"))
          .andExpect(status().isForbidden());
    var attempt = start("alice");
    String id = attempt.get("id").toString();
    mvc.perform(get("/api/v1/practice/attempts/" + id).with(learner("bob")))
        .andExpect(status().isNotFound());
    save(id, "forged edit", 0, "bob", 404);
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 0), "bob", 404);
    mvc.perform(get("/internal/attempts/" + id).with(learner("alice")))
        .andExpect(status().isForbidden());
    postJson("/sessions", Map.of("mode", "EXAM", "track", "Academic"), "alice", 422);
    postJson(
        "/sessions", Map.of("mode", "GUIDED", "track", "Academic", "ownerId", "bob"), "alice", 422);
    mvc.perform(get("/api/v1/practice/attempts/not-a-uuid").with(learner("alice")))
        .andExpect(status().isBadRequest());
  }

  @Test
  void savesAreVersionedRestorableAndSubmittedTextCannotBeRewritten() throws Exception {
    var attempt = start("alice");
    String id = attempt.get("id").toString();
    save(id, "A saved response", 0, "alice", 200);
    save(id, "Stale replacement", 0, "alice", 409);
    mvc.perform(get("/api/v1/practice/attempts/" + id).with(learner("alice")))
        .andExpect(jsonPath("$.text").value("A saved response"))
        .andExpect(jsonPath("$.revision").value(1));
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 1), "alice", 202);
    save(id, "Cannot edit", 2, "alice", 409);
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () ->
            db.sql("UPDATE response SET text='illegal overwrite' WHERE attempt_id=:id")
                .param("id", UUID.fromString(id))
                .update());
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () ->
            db.sql("UPDATE attempt SET revision=99 WHERE id=:id")
                .param("id", UUID.fromString(id))
                .update());
    mvc.perform(get("/api/v1/practice/attempts/" + id).with(learner("alice")))
        .andExpect(jsonPath("$.state").value("SUBMITTED"))
        .andExpect(jsonPath("$.assessmentStatus").value("PENDING_ASSESSMENT"));
  }

  @Test
  void duplicateSubmitReturnsOriginal202AndOneLogicalEvent() throws Exception {
    String id = start("alice").get("id").toString();
    save(id, "A private essay that must not enter Kafka", 0, "alice", 200);
    UUID key = UUID.randomUUID();
    String body = "{\"expectedRevision\":1}";
    String first =
        mvc.perform(
                post("/api/v1/practice/attempts/" + id + "/submit")
                    .with(learner("alice"))
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse()
            .getContentAsString();
    mvc.perform(
            post("/api/v1/practice/attempts/" + id + "/submit")
                .with(learner("alice"))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.eventId").value(parse(first).get("eventId")));
    mvc.perform(
            post("/api/v1/practice/attempts/" + id + "/submit")
                .with(learner("alice"))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedRevision\":2}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PRACTICE_IDEMPOTENCY_CONFLICT"));
    assertEquals(1L, db.sql("SELECT count(*) FROM outbox_event").query(Long.class).single());
    String event = db.sql("SELECT envelope::text FROM outbox_event").query(String.class).single();
    assertFalse(event.contains("private essay"));
    assertFalse(event.contains("prompt"));
    assertFalse(event.contains("text"));
    var envelope = mapper.readTree(event);
    var schema =
        mapper.readTree(
            java.nio.file.Files.readString(
                java.nio.file.Path.of("../../contracts/events/attempt-submitted-v1.json")));
    assertEquals(
        new HashSet<>(schema.get("properties").propertyNames()),
        new HashSet<>(envelope.propertyNames()));
    assertEquals(
        new HashSet<>(schema.get("properties").get("payload").get("properties").propertyNames()),
        new HashSet<>(envelope.get("payload").propertyNames()));
    assertEquals("attempt.submitted", envelope.get("type").asString());
    assertEquals(3, envelope.get("payload").get("contentVersion").asInt());
  }

  @Test
  void concurrentSaveAndSubmitHaveOneWinnerAndNoPartialMutation() throws Exception {
    String id = start("alice").get("id").toString();
    save(id, "Original response", 0, "alice", 200);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var gate = new CountDownLatch(1);
      var saving =
          pool.submit(() -> {
            gate.await();
            return mvc.perform(
                    patch("/api/v1/practice/attempts/" + id + "/draft")
                        .with(learner("alice"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"New response\",\"expectedRevision\":1}"))
                .andReturn()
                .getResponse()
                .getStatus();
          });
      var submitting =
          pool.submit(() -> {
            gate.await();
            return mvc.perform(
                    post("/api/v1/practice/attempts/" + id + "/submit")
                        .with(learner("alice"))
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1}"))
                .andReturn()
                .getResponse()
                .getStatus();
          });
      gate.countDown();
      int s = saving.get(), t = submitting.get();
      assertTrue(s == 200 && t == 409 || s == 409 && t == 202);
      String state =
          db.sql("SELECT state FROM attempt WHERE id=:id")
              .param("id", UUID.fromString(id))
              .query(String.class)
              .single();
      assertEquals(t == 202 ? "SUBMITTED" : "DRAFT", state);
      assertEquals(
          t == 202 ? 1L : 0L,
          db.sql("SELECT count(*) FROM outbox_event").query(Long.class).single());
    }
  }

  @Test
  void failureBeforeSubmissionRollsBackAndPreservesOwnedDraft() throws Exception {
    String id = start("alice").get("id").toString();
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 0), "alice", 422);
    save(id, "Saved before rights failure", 0, "alice", 200);
    org.mockito.Mockito.when(
            content.current(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(contentId),
                org.mockito.ArgumentMatchers.eq(versionId)))
        .thenThrow(
            new PracticeProblem(
                org.springframework.http.HttpStatus.NOT_FOUND,
                "CONTENT_NOT_AVAILABLE",
                "The source is unavailable.",
                null));
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 1), "alice", 404);
    mvc.perform(get("/api/v1/practice/attempts/" + id).with(learner("alice")))
        .andExpect(jsonPath("$.text").value("Saved before rights failure"))
        .andExpect(jsonPath("$.state").value("DRAFT"));
    assertEquals(0L, db.sql("SELECT count(*) FROM outbox_event").query(Long.class).single());
  }

  @Test
  void draftUpdatedDuringContentLookupCannotBeSubmitted() throws Exception {
    org.mockito.Mockito.doAnswer(
            call -> {
              assertOutsideTransaction();
              return null;
            })
        .when(content)
        .readiness(any(), any());
    var snapshot = content.current(null, contentId, versionId);
    when(content.current(any(), eq(contentId), eq(versionId)))
        .thenAnswer(call -> {
          assertOutsideTransaction();
          return snapshot;
        });
    String id = start("alice").get("id").toString();
    save(id, "Original", 0, "alice", 200);
    when(content.current(any(), eq(contentId), eq(versionId)))
        .thenAnswer(call -> {
          assertOutsideTransaction();
          save(id, "Newer draft", 1, "alice", 200);
          return snapshot;
        });
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 1), "alice", 409);
    mvc.perform(get("/api/v1/practice/attempts/" + id).with(learner("alice")))
        .andExpect(jsonPath("$.state").value("DRAFT"))
        .andExpect(jsonPath("$.text").value("Newer draft"));
    assertEquals(0L, db.sql("SELECT count(*) FROM outbox_event").query(Long.class).single());
  }

  @Test
  void linkedReattemptPreservesOriginalAndCannotUseAnotherOwnerSession() throws Exception {
    var original = start("alice");
    String id = original.get("id").toString();
    save(id, "Original", 0, "alice", 200);
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 1), "alice", 202);
    var session =
        postJson("/sessions", Map.of("mode", "INDEPENDENT", "track", "Academic"), "alice", 200);
    var next =
        postJson(
            "/attempts",
            Map.of(
                "sessionId",
                session.get("id"),
                "contentId",
                contentId,
                "contentVersionId",
                versionId,
                "previousAttemptId",
                id),
            "alice",
            200);
    assertNotEquals(id, next.get("id"));
    assertEquals(id, next.get("previousAttemptId"));
    assertEquals("INDEPENDENT", next.get("mode"));
    assertEquals("", next.get("text"));
    postJson(
        "/attempts",
        Map.of(
            "sessionId", session.get("id"), "contentId", contentId, "contentVersionId", versionId),
        "bob",
        404);
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () ->
            db.sql("UPDATE practice_session SET mode='GUIDED' WHERE id=:id")
                .param("id", UUID.fromString(session.get("id").toString()))
                .update());
  }

  @Test
  void realBrokerOutageRecoversWithStableEventIdAndDuplicateDeliveryIsDetectable()
      throws Exception {
    String id = start("alice").get("id").toString();
    save(id, "Essay remains private", 0, "alice", 200);
    var accepted =
        postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 1), "alice", 202);
    kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
    try {
      assertTrue(relay.publishOne());
      assertEquals(
          "PENDING", db.sql("SELECT state FROM outbox_event").query(String.class).single());
      assertEquals(1, db.sql("SELECT attempts FROM outbox_event").query(Integer.class).single());
    } finally {
      kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
    }
    db.sql("UPDATE outbox_event SET next_attempt_at=now()").update();
    assertTrue(relay.publishOne());
    assertEquals(
        "DELIVERED", db.sql("SELECT state FROM outbox_event").query(String.class).single());
    // Simulate crash after broker ACK but before DB mark: resend the same immutable envelope.
    db.sql("UPDATE outbox_event SET state='PENDING',next_attempt_at=now(),delivered_at=NULL")
        .update();
    assertTrue(relay.publishOne());
    var config = new Properties();
    config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
    config.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
    config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
    config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    try (var consumer = new KafkaConsumer<String, String>(config)) {
      consumer.subscribe(List.of(OutboxRelay.TOPIC));
      var ids = new HashSet<String>();
      int copies = 0;
      long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
      while (System.nanoTime() < deadline && copies < 2)
        for (var record : consumer.poll(Duration.ofMillis(500))) {
          var event = mapper.readTree(record.value());
          if (event.get("aggregateId").asString().equals(id)) {
            ids.add(event.get("eventId").asString());
            copies++;
            assertFalse(record.value().contains("Essay remains private"));
          }
        }
      assertTrue(copies >= 2);
      assertEquals(Set.of(accepted.get("eventId").toString()), ids);
    }
  }

  @Test
  void stagingRejectsUnauthenticatedBrokerAndUnreviewedAcls() {
    assertThrows(IllegalStateException.class, () -> StagingSafety.validate("PLAINTEXT", "", false));
    assertThrows(
        IllegalStateException.class,
        () -> StagingSafety.validate("SASL_SSL", "test-only-placeholder", false));
    assertDoesNotThrow(() -> StagingSafety.validate("SASL_SSL", "test-only-placeholder", true));
  }

  @Test
  void internalSnapshotRequiresServicePurposeOwnerAndExactSubmittedRevision() throws Exception {
    String id = start("alice").get("id").toString(), path = "/internal/practice/attempts/" + id;
    var ai =
        jwt()
            .jwt(j -> j.subject("service-ai").claim("azp", "ai-tutor-worker"))
            .authorities(new SimpleGrantedAuthority("PERM_READ_SUBMISSION"));
    mvc.perform(
            get(path).param("ownerId", "alice").param("purpose", "COACH").with(learner("alice")))
        .andExpect(status().isForbidden());
    mvc.perform(get(path).param("ownerId", "alice").param("purpose", "ASSESSMENT").with(ai))
        .andExpect(status().isNotFound());
    mvc.perform(get(path).param("ownerId", "alice").param("purpose", "COACH").with(ai))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.ownerId").value("alice"));
    mvc.perform(get(path).param("ownerId", "bob").param("purpose", "COACH").with(ai))
        .andExpect(status().isNotFound());
    save(id, "Synthetic submission", 0, "alice", 200);
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 1), "alice", 202);
    mvc.perform(
            get(path)
                .param("ownerId", "alice")
                .param("purpose", "ASSESSMENT")
                .param("revision", "2")
                .with(ai))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.text").value("Synthetic submission"));
    mvc.perform(
            get(path)
                .param("ownerId", "alice")
                .param("purpose", "ASSESSMENT")
                .param("revision", "1")
                .with(ai))
        .andExpect(status().isNotFound());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"DIAGNOSTIC", "READING", "LISTENING"})
  void diagnosticAnswersAreBlankOwnedVersionedAndSubmittedExactlyOnce(String type)
      throws Exception {
    var bank = new LinkedHashMap<String, Object>();
    bank.putAll(
        Map.of(
            "id",
            contentId.toString(),
            "versionId",
            versionId.toString(),
            "revision",
            1,
            "skillId",
            type.equals("DIAGNOSTIC")
                ? "grammar.agreement"
                : type.toLowerCase(java.util.Locale.ROOT),
            "track",
            "Academic",
            "type",
            type,
            "prompt",
            "Synthetic check",
            "title",
            "Synthetic diagnostic",
            "minutes",
            5,
            "minWords",
            0));
    bank.put(
        "questions",
        List.of(Map.of("id", "q1", "prompt", "Synthetic question", "choices", List.of("A", "B"))));
    bank.put("writingTask", null);
    bank.put("contentHash", "synthetic");
    org.mockito.Mockito.when(
            content.current(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(contentId),
                org.mockito.ArgumentMatchers.eq(versionId)))
        .thenReturn(bank);
    var session =
        postJson("/sessions", Map.of("mode", "INDEPENDENT", "track", "Academic"), "alice", 200);
    var a =
        postJson(
            "/attempts",
            Map.of(
                "sessionId",
                session.get("id"),
                "contentId",
                contentId,
                "contentVersionId",
                versionId),
            "alice",
            200);
    String id = a.get("id").toString();
    assertEquals("", a.get("text"));
    var body =
        Map.of("answers", Map.of("q1", 0), "assisted", true, "writing", "", "expectedRevision", 0);
    mvc.perform(
            patch("/api/v1/practice/attempts/" + id + "/answers")
                .with(learner("bob"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)))
        .andExpect(status().isNotFound());
    mvc.perform(
            patch("/api/v1/practice/attempts/" + id + "/answers")
                .with(learner("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.revision").value(1));
    mvc.perform(
            patch("/api/v1/practice/attempts/" + id + "/answers")
                .with(learner("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)))
        .andExpect(status().isConflict());
    save(id, "forged JSON answer key", 1, "alice", 422);
    postJson("/attempts/" + id + "/submit", Map.of("expectedRevision", 1), "alice", 202);
    assertEquals(
        type.equals("LISTENING") ? 4 : type.equals("READING") ? 3 : 2,
        db.sql("SELECT (envelope->>'schemaVersion')::int FROM outbox_event")
            .query(Integer.class)
            .single());
    assertEquals(1L, db.sql("SELECT count(*) FROM diagnostic_answer").query(Long.class).single());
    assertTrue(db.sql("SELECT assisted FROM diagnostic_attempt").query(Boolean.class).single());
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () -> db.sql("UPDATE diagnostic_answer SET choice=1").update());
    assertFalse(
        db.sql("SELECT envelope::text FROM outbox_event")
            .query(String.class)
            .single()
            .contains("answers"));
    mvc.perform(
            get("/internal/practice/relationships/" + id)
                .param("ownerId", "alice")
                .with(learner("alice")))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/internal/practice/relationships/" + id)
                .param("ownerId", "bob")
                .with(
                    jwt()
                        .jwt(j -> j.claim("azp", "profile-worker"))
                        .authorities(new SimpleGrantedAuthority("PERM_READ_RELATIONSHIP"))))
        .andExpect(status().isNotFound());
  }

  @Test
  void forwardDiagnosticMigrationPreservesM5SubmittedText() throws Exception {
    var config =
        org.flywaydb.core.Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .schemas("m6_upgrade")
            .defaultSchema("m6_upgrade");
    config.target("2").load().migrate();
    UUID session = UUID.randomUUID(), attempt = UUID.randomUUID();
    try (var connection =
            java.sql.DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        var sql = connection.createStatement()) {
      sql.execute(
          "INSERT INTO m6_upgrade.practice_session(id,owner_id,mode,track) VALUES('"
              + session
              + "','existing','GUIDED','Academic')");
      sql.execute(
          "INSERT INTO m6_upgrade.attempt(id,session_id,owner_id,content_id,content_version_id,content_version,skill_id,track,content_type,content_snapshot,state,revision,submitted_at) VALUES('"
              + attempt
              + "','"
              + session
              + "','existing','"
              + contentId
              + "','"
              + versionId
              + "',1,'writing.task2','Academic','WRITING_TASK_2','{}','SUBMITTED',2,now())");
      sql.execute(
          "INSERT INTO m6_upgrade.response(attempt_id,text) VALUES('"
              + attempt
              + "','Existing immutable submission')");
      config.target(org.flywaydb.core.api.MigrationVersion.LATEST).load().migrate();
      try (var row =
          sql.executeQuery(
              "SELECT a.state,r.text FROM m6_upgrade.attempt a JOIN m6_upgrade.response r ON r.attempt_id=a.id")) {
        assertTrue(row.next());
        assertEquals("SUBMITTED", row.getString(1));
        assertEquals("Existing immutable submission", row.getString(2));
      }
    }
  }

  @Test
  void recentWritingIsOwnedBoundedCursorStableAndBackwardsCompatible() throws Exception {
    var other = start("bob");
    // Transaction timestamp is shared at insertion; immutable attempt identity is never rewritten.
    new org.springframework.transaction.support.TransactionTemplate(manager)
        .executeWithoutResult(status -> {
          try {
            start("alice");
            start("alice");
          } catch (Exception ex) {
            throw new IllegalStateException(ex);
          }
        });
    var response =
        mvc.perform(
                get("/api/v1/practice/attempts")
                    .param("writingOnly", "true")
                    .param("limit", "1")
                    .with(learner("alice")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    var page = mapper.readTree(response);
    assertEquals(1, page.size());
    assertEquals("Test question", page.get(0).path("title").asString());
    assertEquals(contentId.toString(), page.get(0).path("contentId").asString());
    assertEquals("GUIDED", page.get(0).path("mode").asString());
    assertFalse(response.contains("owner_id"));
    assertFalse(response.contains("content_snapshot"));
    assertFalse(response.contains("text"));
    String cursor = page.get(0).path("id").asString();
    var next =
        mvc.perform(
                get("/api/v1/practice/attempts")
                    .param("writingOnly", "true")
                    .param("limit", "1")
                    .param("cursor", cursor)
                    .with(learner("alice")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertEquals(1, mapper.readTree(next).size());
    assertNotEquals(cursor, mapper.readTree(next).get(0).path("id").asString());
    mvc.perform(
            get("/api/v1/practice/attempts")
                .param("cursor", other.get("id").toString())
                .with(learner("alice")))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/practice/attempts")
                .param("contentVersionId", versionId.toString())
                .with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2));
    mvc.perform(get("/api/v1/practice/attempts").param("limit", "51").with(learner("alice")))
        .andExpect(status().is(422));
    mvc.perform(get("/api/v1/practice/attempts").with(learner("new-owner")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void timedExam(boolean timeout) throws Exception {
    runExam(timeout, false);
  }

  @org.junit.jupiter.api.Test
  void fourSkillsLockBeforeScoring() throws Exception {
    runExam(false, true);
  }

  private void runExam(boolean timeout, boolean full) throws Exception {
    UUID blueprint = UUID.randomUUID();
    var refs = new ArrayList<Map<String, Object>>();
    for (String type :
        List.of("LISTENING", "READING", "WRITING", "SPEAKING").subList(0, full ? 4 : 2)) {
      UUID item = UUID.randomUUID(), version = UUID.randomUUID();
      refs.add(Map.of("id", item, "versionId", version, "type", type));
      var snap =
          new HashMap<String, Object>(
              Map.of(
                  "id",
                  item.toString(),
                  "versionId",
                  version.toString(),
                  "revision",
                  1,
                  "title",
                  type,
                  "track",
                  "Academic",
                  "minutes",
                  1,
                  "skillId",
                  type.toLowerCase(Locale.ROOT),
                  "type",
                  type,
                  "prompt",
                  "test"));
      if (refs.size() > 2) snap.put("type", "WRITING_TASK_2");
      else snap.put("questions", List.of(Map.of("id", "q1", "choices", List.of("A", "B"))));
      when(content.current(any(), eq(item), eq(version)))
          .thenAnswer(call -> {
            assertOutsideTransaction();
            return snap;
          });
    }
    when(content.exam(any(), eq("Academic"), eq(blueprint)))
        .thenAnswer(call -> {
          assertOutsideTransaction();
          return mapper.valueToTree(
              Map.of("title", "Test", "sections", refs, "minutes", full ? 7 : 2));
        });
    var input = Map.of("blueprintId", blueprint, "track", "Academic");
    var exam = postJson("/exams", input, "alice", 200);
    var id =
        db.sql("SELECT attempt_id FROM exam_section_attempt WHERE exam_id=:exam AND position=1")
            .param("exam", UUID.fromString(exam.get("id").toString()))
            .query(UUID.class)
            .single();
    var ai =
        jwt()
            .jwt(j -> j.subject("service-ai").claim("azp", "ai-tutor-worker"))
            .authorities(new SimpleGrantedAuthority("PERM_READ_SUBMISSION"));
    mvc.perform(
            get("/internal/practice/attempts/" + id)
                .param("ownerId", "alice")
                .param("purpose", "COACH")
                .with(ai))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.text").doesNotExist());
    String path = "/exams/" + exam.get("id"), url = "/api/v1/practice" + path;
    postJson("/exams", input, "alice", 409);
    mvc.perform(get(url).with(learner("bob"))).andExpect(status().isNotFound());
    var form = Map.of("answers", Map.of("q1", 1), "expectedRevision", 0);
    postJson(path + "/sections/2/submit", form, "alice", 409);
    mvc.perform(
            patch(url + "/sections/1")
                .with(learner("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(form)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.section.revision").value(1));
    postJson(path + "/sections/1/submit", form, "alice", 409);
    mvc.perform(get(url).with(learner("alice")))
        .andExpect(jsonPath("$.expiresAt").value(exam.get("expiresAt")))
        .andExpect(jsonPath("$.section.answers.q1").value(1))
        .andExpect(jsonPath("$.results").doesNotExist());
    var saved = Map.of("answers", Map.of("q1", 1), "expectedRevision", 1);
    if (timeout) {
      db.sql(
              "UPDATE exam_simulation SET started_at=now()-interval '5 minutes', expires_at=now()-interval '1 second'")
          .update();
      postJson(path + "/sections/1/submit", saved, "alice", 409);
      exams.expire();
      exams.expire();
      mvc.perform(get("/api/v1/practice/exams").with(learner("alice")))
          .andExpect(jsonPath("$[0].state").value("EXPIRED"))
          .andExpect(jsonPath("$[0].mode").value("EXAM"));
    } else {
      UUID key = UUID.randomUUID();
      for (int i = 0; i < 2; i++)
        mvc.perform(
                post(url + "/sections/1/submit")
                    .with(learner("alice"))
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(saved)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.section.position").value(2));
      assertEquals(0, db.sql("SELECT count(*) FROM outbox_event").query(Integer.class).single());
      postJson(
          path + "/sections/2/submit",
          Map.of("answers", Map.of(), "expectedRevision", 0),
          "alice",
          200);
      if (full) {
        var essay =
            Map.of(
                "answers", Map.of(), "expectedRevision", 0, "writing", "An independent response.");
        postJson(path + "/sections/3/submit", form, "alice", 409);
        postJson(path + "/sections/3/submit", essay, "alice", 200);
        assertEquals(0, db.sql("SELECT count(*) FROM outbox_event").query(Integer.class).single());
        postJson(
            path + "/sections/4/submit",
            Map.of("answers", Map.of(), "expectedRevision", 0, "mediaId", UUID.randomUUID()),
            "alice",
            409);
        postJson(
            path + "/sections/4/submit",
            Map.of("answers", Map.of(), "expectedRevision", 0),
            "alice",
            200);
        mvc.perform(get(url).with(learner("alice")))
            .andExpect(jsonPath("$.results[2].answered").value(1))
            .andExpect(jsonPath("$.results[3].answered").value(0));
      }
    }
    mvc.perform(get(url).with(learner("alice")))
        .andExpect(jsonPath("$.state").value(timeout ? "EXPIRED" : "SUBMITTED"))
        .andExpect(jsonPath("$.section").doesNotExist())
        .andExpect(jsonPath("$.results[0].answered").value(1))
        .andExpect(jsonPath("$.results[1].answered").value(0));
    assertEquals(2, db.sql("SELECT count(*) FROM outbox_event").query(Integer.class).single());
  }
}
