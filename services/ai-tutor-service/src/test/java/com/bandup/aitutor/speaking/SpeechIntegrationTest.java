package com.bandup.aitutor.speaking;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.aitutor.client.ServiceHttp;
import com.bandup.aitutor.persistence.AiStore;
import com.bandup.aitutor.usage.AudioLedger;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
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
      "bandup.ai.worker.enabled=false",
      "bandup.speech.worker.enabled=false",
      "SPEECH_USER_SECONDS_PER_DAY=3",
      "bandup.security.issuer=https://identity.example",
      "bandup.security.jwk-set-uri=https://identity.example/jwks"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Testcontainers
class SpeechIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Autowired AiStore s;
  @Autowired SpeechJobs jobs;
  @Autowired AudioLedger ledger;
  @Autowired MockMvc mvc;
  @MockitoBean ServiceHttp http;
  @MockitoBean SpeechToText provider;
  final UUID id = UUID.randomUUID();
  final byte[] audio = {1, 2, 3};

  @BeforeEach
  void setup() throws Exception {
    s.db
        .sql(
            "TRUNCATE speech_job,ai_command,ai_job,ai_call_usage,ai_quota_reservation,ai_rate_card,ai_quota_policy,privacy_tombstone CASCADE")
        .update();
    for (String[] policy : new String[][] {{"GLOBAL", "*"}, {"PLAN", "DEFAULT"}})
      s.db
          .sql(
              "INSERT INTO ai_quota_policy(id,scope,scope_key,enabled,max_requests,max_tokens,max_input_tokens,max_output_tokens,max_concurrent) VALUES(:id,:scope,:key,true,100,100000,10000,2000,5)")
          .param("id", UUID.randomUUID())
          .param("scope", policy[0])
          .param("key", policy[1])
          .update();
    String sha =
        HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(audio));
    when(http.get(contains("/internal/practice/media/")))
        .thenAnswer(a -> {
          String url = a.getArgument(0);
          if (!url.endsWith("ownerId=alice"))
            throw AiStore.error(404, "RESOURCE_NOT_FOUND", "unavailable");
          return Map.of(
              "id",
              id.toString(),
              "ownerId",
              "alice",
              "bytes",
              audio.length,
              "sha256",
              sha,
              "durationSeconds",
              2.0,
              "snapshotIds",
              List.of());
        });
    when(http.audio(anyString())).thenReturn(audio);
    when(provider.configured()).thenReturn(true);
    when(provider.model()).thenReturn("nova-3");
    when(provider.transcribe(any(), eq(2.0)))
        .thenReturn(
            new SpeechToText.Transcript(
                "Many students goes.",
                List.of(new SpeechToText.Word("Many", 0, 0.4, 0.5)),
                0.7,
                2,
                "test-only-request",
                "nova-3",
                true));
  }

  Map<String, Object> row() {
    return s.one("SELECT to_jsonb(j)::text FROM speech_job j WHERE id=:id", Map.of("id", id));
  }

  @Test
  void exactTranscriptionIsOwnedIdempotentAndMeteredInSeconds() {
    jobs.create("alice", id);
    jobs.create("alice", id);
    assertTrue(jobs.runOne());
    assertFalse(jobs.runOne());
    var result = s.json.valueToTree(jobs.get("alice", id).get("result"));
    assertEquals("Many students goes.", result.path("transcript").asString());
    assertTrue(result.path("uncertain").asBoolean());
    assertEquals(0.5, result.path("words").path(0).path("confidence").asDouble());
    assertFalse(result.has("pronunciationScore"));
    assertThrows(com.bandup.aitutor.exception.DomainProblem.class, () -> jobs.get("bob", id));
    assertThrows(com.bandup.aitutor.exception.DomainProblem.class, () -> jobs.create("bob", id));
    verify(provider, times(1)).transcribe(any(), anyDouble());
    var usage = s.one("SELECT to_jsonb(u)::text FROM ai_call_usage u", Map.of());
    assertEquals("SECONDS", usage.get("billing_unit"));
    assertEquals("SIMULATED", usage.get("usage_quality"));
    assertNull(usage.get("input_tokens"));
    assertNull(usage.get("estimated_cost"));
    assertEquals(2, ((Number) usage.get("audio_seconds")).doubleValue());
  }

  @Test
  void atomicSecondsQuotaDeniesConcurrentCallsBeforeProviderInvocation() throws Exception {
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var a =
          pool.submit(() -> {
            try {
              ledger.reserve(UUID.randomUUID(), "alice", "nova-3", 2);
              return true;
            } catch (com.bandup.aitutor.exception.DomainProblem ex) {
              return false;
            }
          });
      var b =
          pool.submit(() -> {
            try {
              ledger.reserve(UUID.randomUUID(), "alice", "nova-3", 2);
              return true;
            } catch (com.bandup.aitutor.exception.DomainProblem ex) {
              return false;
            }
          });
      assertNotEquals(a.get(), b.get());
    }
    jobs.create("alice", id);
    jobs.runOne();
    assertEquals("SPEECH_DAILY_QUOTA_EXCEEDED", row().get("error_code"));
    verify(provider, never()).transcribe(any(), anyDouble());
  }

  @Test
  void unknownBillingIsHeldAndCannotBeRetriedWhileKnownRejectionCan() {
    when(provider.transcribe(any(), anyDouble()))
        .thenThrow(new SpeechToText.Failure("AI_CALL_OUTCOME_UNKNOWN", true, false));
    jobs.create("alice", id);
    jobs.runOne();
    assertEquals("UNKNOWN", row().get("state"));
    assertEquals(
        "UNKNOWN", s.db.sql("SELECT state FROM ai_quota_reservation").query(String.class).single());
    assertThrows(
        com.bandup.aitutor.exception.DomainProblem.class,
        () ->
            jobs.retry(
                "alice", id, UUID.randomUUID(), ((Number) row().get("revision")).longValue()));
    assertFalse(jobs.runOne());
    s.db.sql("UPDATE speech_job SET state='FAILED' WHERE id=:id").param("id", id).update();
    assertThrows(
        com.bandup.aitutor.exception.DomainProblem.class,
        () ->
            jobs.retry(
                "alice", id, UUID.randomUUID(), ((Number) row().get("revision")).longValue()));
    verify(provider, times(1)).transcribe(any(), anyDouble());
  }

  @Test
  void knownRejectedCallReleasesBudgetAndExplicitRetryCanRecover() {
    when(provider.transcribe(any(), anyDouble()))
        .thenThrow(new SpeechToText.Failure("AI_PROVIDER_RATE_LIMITED", false, true))
        .thenReturn(
            new SpeechToText.Transcript(
                "Hello.",
                List.of(new SpeechToText.Word("Hello", 0, 0.5, 0.9)),
                0.9,
                2,
                "test-only",
                "nova-3",
                true));
    jobs.create("alice", id);
    jobs.runOne();
    assertEquals(
        "RELEASED",
        s.db.sql("SELECT state FROM ai_quota_reservation").query(String.class).single());
    long revision = ((Number) row().get("revision")).longValue();
    UUID key = UUID.randomUUID();
    jobs.retry("alice", id, key, revision);
    jobs.retry("alice", id, key, revision);
    jobs.runOne();
    assertEquals("COMPLETED", row().get("state"));
    verify(provider, times(2)).transcribe(any(), anyDouble());
  }

  @Test
  void silenceConsumesReportedSecondsWithoutInventingTranscriptOrScore() {
    when(provider.transcribe(any(), anyDouble()))
        .thenReturn(new SpeechToText.Transcript("", List.of(), 0, 2, "test-only", "nova-3", true));
    jobs.create("alice", id);
    jobs.runOne();
    assertEquals("FAILED", row().get("state"));
    assertEquals("SPEECH_NO_SPEECH", row().get("error_code"));
    assertNull(row().get("result"));
    assertEquals(
        "SETTLED", s.db.sql("SELECT state FROM ai_quota_reservation").query(String.class).single());
  }

  @Test
  void deletingDuringAProviderCallCannotResurrectTranscript() throws Exception {
    var started = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    when(provider.transcribe(any(), anyDouble()))
        .thenAnswer(a -> {
          started.countDown();
          assertTrue(release.await(5, TimeUnit.SECONDS));
          return new SpeechToText.Transcript(
              "private",
              List.of(new SpeechToText.Word("private", 0, 1, 0.8)),
              0.8,
              2,
              "test-only",
              "nova-3",
              true);
        });
    jobs.create("alice", id);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var running = pool.submit(() -> jobs.runOne());
      assertTrue(started.await(5, TimeUnit.SECONDS));
      jobs.delete("alice", id);
      release.countDown();
      assertTrue(running.get(5, TimeUnit.SECONDS));
    } finally {
      release.countDown();
    }
    assertEquals("DELETED", row().get("state"));
    assertNull(row().get("result"));
    assertEquals(
        "SETTLED", s.db.sql("SELECT state FROM ai_quota_reservation").query(String.class).single());
  }

  @Test
  void audioUnknownUsageNeedsBudgetPermissionAndCannotUseTokenReconciliation() throws Exception {
    when(provider.transcribe(any(), anyDouble()))
        .thenThrow(new SpeechToText.Failure("AI_CALL_OUTCOME_UNKNOWN", true, false));
    jobs.create("alice", id);
    jobs.runOne();
    String call = row().get("call_id").toString();
    var body =
        "{\"audioSeconds\":2,\"evidenceRef\":\"synthetic-provider-receipt\",\"reason\":\"verified test seconds\"}";
    mvc.perform(
            post("/api/v1/admin/ai/reservations/" + call + "/reconcile-audio")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_LEARNER")))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/admin/ai/reservations/" + call + "/reconcile-audio")
                .with(jwt().authorities(new SimpleGrantedAuthority("PERM_AI_BUDGET_MANAGER")))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.billingUnit").value("SECONDS"));
  }

  @Test
  void reviewedHistoricalSecondsRateControlsSpendAndSurvivesPriceChanges() {
    s.db
        .sql(
            "INSERT INTO ai_rate_card(id,model,kind,input_per_million,output_per_million,cached_per_million,audio_per_second,effective_at,source_ref) VALUES(:id,'nova-3','SPEECH',0,0,0,0.01,now()-interval '1 minute','synthetic-review')")
        .param("id", UUID.randomUUID())
        .update();
    s.db.sql("UPDATE ai_quota_policy SET spend_usd=0.019 WHERE scope='GLOBAL'").update();
    assertThrows(
        com.bandup.aitutor.exception.DomainProblem.class,
        () -> ledger.reserve(UUID.randomUUID(), "alice", "nova-3", 2));
    s.db.sql("UPDATE ai_quota_policy SET spend_usd=0.03 WHERE scope='GLOBAL'").update();
    UUID call = ledger.reserve(UUID.randomUUID(), "alice", "nova-3", 2);
    s.db
        .sql(
            "INSERT INTO ai_rate_card(id,model,kind,input_per_million,output_per_million,cached_per_million,audio_per_second,effective_at,source_ref) VALUES(:id,'nova-3','SPEECH',0,0,0,0.5,now(),'synthetic-new-price')")
        .param("id", UUID.randomUUID())
        .update();
    ledger.settle(call, 2.0, "test-only", "nova-3", false, "COMPLETED", 1, false);
    assertEquals(
        0,
        new java.math.BigDecimal("0.02")
            .compareTo(
                s.db
                    .sql("SELECT actual_cost FROM ai_quota_reservation WHERE id=:id")
                    .param("id", call)
                    .query(java.math.BigDecimal.class)
                    .single()));
  }
}
