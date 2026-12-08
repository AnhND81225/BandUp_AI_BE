package com.bandup.practice.media;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.practice.client.AiClient;
import com.bandup.practice.client.ContentClient;
import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.*;

@SpringBootTest(
    properties = {
      "MEDIA_SIGNING_KEY=test-only-signing-key-at-least32characters",
      "bandup.security.issuer=https://identity.example",
      "bandup.security.jwk-set-uri=https://identity.example/jwks"
    })
@AutoConfigureMockMvc
@Testcontainers
class MediaIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired MediaErasure erasure;
  @Autowired MediaExport export;
  @MockitoBean MediaStorage storage;
  @MockitoBean AiClient ai;
  @MockitoBean ContentClient content;
  @MockitoSpyBean MediaService media;
  final Map<String, byte[]> objects = new ConcurrentHashMap<>();

  @BeforeEach
  void setup() {
    db.sql(
            "TRUNCATE voice_command,voice_snapshot,voice_turn,media_upload,voice_session,media_erasure_queue,privacy_tombstone CASCADE")
        .update();
    objects.clear();
    when(content.skills(any()))
        .thenReturn(
            List.of(
                Map.of(
                    "id",
                    "grammar.agreement",
                    "label",
                    "Agreement",
                    "objective",
                    "Match subjects and finite verbs")));
    doAnswer(
            a -> {
              objects.put(a.getArgument(0), ((byte[]) a.getArgument(1)).clone());
              return null;
            })
        .when(storage)
        .put(anyString(), any());
    when(storage.read(anyString()))
        .thenAnswer(a -> {
          var b = objects.get(a.getArgument(0));
          if (b == null) throw MediaService.problem(409, "MEDIA_UPLOAD_MISSING", "No audio.");
          return b.clone();
        });
    when(storage.range(anyString(), anyInt(), anyInt()))
        .thenAnswer(a ->
            Arrays.copyOfRange(
                objects.get(a.getArgument(0)), a.getArgument(1), (int) a.getArgument(2) + 1));
    doAnswer(
            a -> {
              objects.remove(a.getArgument(0));
              return null;
            })
        .when(storage)
        .delete(anyString());
    when(ai.call(any(), eq("DELETE"), anyString(), isNull(), isNull())).thenReturn(Map.of());
  }

  RequestPostProcessor owner(String who) {
    return jwt().jwt(j -> j.subject(who)).authorities(new SimpleGrantedAuthority("ROLE_LEARNER"));
  }

  JsonNode start(String who) throws Exception {
    return json.readTree(
        mvc.perform(
                post("/api/v1/practice/speaking/voice-sessions")
                    .with(owner(who))
                    .header("Idempotency-Key", UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"topic\":\"Describe a place you enjoy visiting\",\"skillId\":\"grammar.agreement\"}"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  JsonNode init(String who, String session, UUID id, byte[] bytes) throws Exception {
    return json.readTree(
        mvc.perform(
                post("/api/v1/practice/media")
                    .with(owner(who))
                    .header("Idempotency-Key", id)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "sessionId",
                                session,
                                "bytes",
                                bytes.length,
                                "sha256",
                                MediaService.hash(bytes),
                                "consentVersion",
                                "voice-consent-v1"))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  JsonNode ready(String who, String session, UUID id, byte[] bytes) throws Exception {
    var m = init(who, session, id, bytes);
    mvc.perform(
            put(m.path("uploadUrl").asString())
                .with(owner(who))
                .contentType("audio/wav")
                .content(bytes))
        .andExpect(status().isOk());
    return json.readTree(
        mvc.perform(post("/api/v1/practice/media/" + id + "/complete").with(owner(who)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  void transcription(UUID id) {
    when(ai.call(any(), eq("GET"), eq("/api/v1/ai/speech/jobs/" + id), isNull(), isNull()))
        .thenReturn(
            Map.of(
                "state",
                "COMPLETED",
                "result",
                Map.of(
                    "transcript",
                    "Many students goes to school.",
                    "words",
                    List.of(Map.of("text", "Many", "start", 0, "end", 0.4, "confidence", 0.7)),
                    "confidence",
                    0.7)));
  }

  void confirm(String who, String session, UUID id) throws Exception {
    transcription(id);
    mvc.perform(
            post("/api/v1/practice/speaking/voice-sessions/" + session + "/turns")
                .with(owner(who))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "mediaId",
                            id,
                            "expectedVersion",
                            0,
                            "transcript",
                            "Many students go to school."))))
        .andExpect(status().isOk());
  }

  @Test
  void consentActualAudioAndSignedOwnershipAreIndependentGuards() throws Exception {
    String session = start("one").path("id").asString();
    UUID id = UUID.randomUUID();
    byte[] bytes = WaveAudioTest.wave(32000);
    mvc.perform(
            post("/api/v1/practice/media")
                .with(owner("one"))
                .header("Idempotency-Key", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "sessionId",
                            session,
                            "bytes",
                            bytes.length,
                            "sha256",
                            MediaService.hash(bytes),
                            "consentVersion",
                            "no-consent"))))
        .andExpect(status().is(422));
    var m = init("one", session, id, bytes);
    String upload = m.path("uploadUrl").asString();
    mvc.perform(put(upload).with(owner("two")).contentType("audio/wav").content(bytes))
        .andExpect(status().isNotFound());
    byte[] invalid = bytes.clone();
    invalid[0] = 'X';
    mvc.perform(put(upload).with(owner("one")).contentType("audio/wav").content(invalid))
        .andExpect(status().is(422));
    verify(storage, never()).put(anyString(), any());
    var saved = ready("one", session, id, bytes);
    String playback = saved.path("playbackUrl").asString();
    mvc.perform(get(playback).with(owner("two"))).andExpect(status().isNotFound());
    mvc.perform(get(playback).with(owner("one")))
        .andExpect(status().isOk())
        .andExpect(content().bytes(bytes));
    mvc.perform(
            get(URI.create(playback).getPath())
                .with(owner("one"))
                .param("expires", "1")
                .param("signature", "0".repeat(64)))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/practice/speaking/voice-sessions/" + session).with(owner("two")))
        .andExpect(status().isNotFound());
  }

  @Test
  void completionCanReconcileAnUnknownUploadWithoutReplayingIt() throws Exception {
    String session = start("one").path("id").asString();
    UUID id = UUID.randomUUID();
    byte[] bytes = WaveAudioTest.wave(32000);
    init("one", session, id, bytes);
    // Represents an S3 write that succeeded before its acknowledgment/DB commit was lost.
    String key =
        db.sql("SELECT object_key FROM media_upload WHERE id=:id")
            .param("id", id)
            .query(String.class)
            .single();
    objects.put(key, bytes);
    var saved =
        json.readTree(
            mvc.perform(post("/api/v1/practice/media/" + id + "/complete").with(owner("one")))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertEquals("READY", saved.path("state").asString());
    assertEquals(2, saved.path("duration_seconds").asDouble());
    verify(storage, never()).put(anyString(), any());
  }

  @Test
  void freezesRawEditedEvidenceAndRejectsLateTurns() throws Exception {
    String session = start("one").path("id").asString();
    UUID id = UUID.randomUUID();
    ready("one", session, id, WaveAudioTest.wave(32000));
    confirm("one", session, id);
    String key = UUID.randomUUID().toString(), body = "{\"expectedVersion\":1,\"phase\":\"FINAL\"}";
    String result =
        mvc.perform(
                post("/api/v1/practice/speaking/voice-sessions/" + session + "/snapshots")
                    .with(owner("one"))
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    mvc.perform(
            post("/api/v1/practice/speaking/voice-sessions/" + session + "/snapshots")
                .with(owner("one"))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(content().json(result));
    var state =
        json.readTree(
            mvc.perform(
                    get("/api/v1/practice/speaking/voice-sessions/" + session).with(owner("one")))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertEquals("COMPLETED", state.path("state").asString());
    assertTrue(state.path("turns").path(0).path("edited").asBoolean());
    assertEquals(
        "Many students goes to school.",
        state.path("turns").path(0).path("rawTranscript").asString());
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () ->
            db.sql("UPDATE voice_turn SET transcript='rewritten' WHERE id=:id")
                .param("id", id)
                .update());
    mvc.perform(
            post("/api/v1/practice/media")
                .with(owner("one"))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "sessionId",
                            session,
                            "bytes",
                            64044,
                            "sha256",
                            MediaService.hash(WaveAudioTest.wave(32000)),
                            "consentVersion",
                            "voice-consent-v1"))))
        .andExpect(status().isNotFound());
  }

  @Test
  void controlledAccountErasureQueuesObjectsAndBlocksResurrection() throws Exception {
    String session = start("one").path("id").asString();
    UUID id = UUID.randomUUID();
    ready("one", session, id, WaveAudioTest.wave(32000));
    confirm("one", session, id);
    UUID request = UUID.randomUUID();
    String receipt =
        db.sql("SELECT erase_privacy_subject(:request,:owner)::text")
            .param("request", request)
            .param("owner", "one")
            .query(String.class)
            .single();
    assertEquals("REVIEW_REQUIRED", json.readTree(receipt).path("state").asString());
    assertEquals(0L, db.sql("SELECT count(*) FROM voice_turn").query(Long.class).single());
    assertFalse(objects.isEmpty());
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () ->
            db.sql("INSERT INTO voice_session(id,owner_id,cue) VALUES(:id,'one','{}'::jsonb)")
                .param("id", UUID.randomUUID())
                .update());
    erasure.runOne();
    assertTrue(objects.isEmpty());
    receipt =
        db.sql("SELECT erase_privacy_subject(:request,:owner)::text")
            .param("request", request)
            .param("owner", "one")
            .query(String.class)
            .single();
    assertEquals("ERASED", json.readTree(receipt).path("state").asString());
  }

  @Test
  void exportIncludesOnlyOwnedAudioInBoundedSegments() throws Exception {
    String session = start("one").path("id").asString();
    UUID id = UUID.randomUUID();
    byte[] bytes = WaveAudioTest.wave(16000 * 12);
    ready("one", session, id, bytes);
    var first = export.page("one", null);
    assertNotNull(first.get("nextCursor"));
    var second = export.page("one", first.get("nextCursor").toString());
    assertNull(second.get("nextCursor"));
    var firstJson = json.valueToTree(first);
    var secondJson = json.valueToTree(second);
    byte[] a = Base64.getDecoder().decode(firstJson.path("items").path(0).path("audio").asString()),
        b = Base64.getDecoder().decode(secondJson.path("items").path(0).path("audio").asString());
    byte[] joined = Arrays.copyOf(a, a.length + b.length);
    System.arraycopy(b, 0, joined, a.length, b.length);
    assertArrayEquals(bytes, joined);
    assertTrue(json.valueToTree(export.page("two", null)).path("items").isEmpty());
  }

  @Test
  void deletionCannotRaceConfirmedTextBackIntoExistence() throws Exception {
    String session = start("one").path("id").asString();
    UUID id = UUID.randomUUID();
    ready("one", session, id, WaveAudioTest.wave(32000));
    transcription(id);
    var locked = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    doAnswer(
            a -> {
              Object result = a.callRealMethod();
              locked.countDown();
              assertTrue(release.await(5, TimeUnit.SECONDS));
              return result;
            })
        .when(media)
        .readyForTurn(eq("one"), eq(id));
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var confirmation =
          executor.submit(() -> {
            try {
              confirm("one", session, id);
            } catch (Exception ex) {
              throw new RuntimeException(ex);
            }
          });
      assertTrue(locked.await(5, TimeUnit.SECONDS));
      Jwt jwt = Jwt.withTokenValue("test-only").header("alg", "none").subject("one").build();
      var deletion = executor.submit(() -> media.delete(jwt, id));
      assertThrows(TimeoutException.class, () -> deletion.get(150, TimeUnit.MILLISECONDS));
      release.countDown();
      confirmation.get(5, TimeUnit.SECONDS);
      deletion.get(5, TimeUnit.SECONDS);
    } finally {
      release.countDown();
    }
    assertEquals(0L, db.sql("SELECT count(*) FROM voice_turn").query(Long.class).single());
    assertTrue(objects.isEmpty());
  }

  @Test
  void alreadyDeletedObjectsDoNotCreateFalsePendingAccountErasure() throws Exception {
    String session = start("one").path("id").asString();
    UUID id = UUID.randomUUID();
    ready("one", session, id, WaveAudioTest.wave(32000));
    var jwt = Jwt.withTokenValue("test-only").header("alg", "none").subject("one").build();
    media.delete(jwt, id);
    String receipt =
        db.sql("SELECT erase_privacy_subject(:request,:owner)::text")
            .param("request", UUID.randomUUID())
            .param("owner", "one")
            .query(String.class)
            .single();
    assertEquals("ERASED", json.readTree(receipt).path("state").asString());
    assertEquals(0L, db.sql("SELECT count(*) FROM media_erasure_queue").query(Long.class).single());
  }

  @Test
  void confirmedContextLimitIncludesSeparatorsSoFinalSnapshotsAlwaysFit() throws Exception {
    for (String[] pair :
        new String[][] {
          {"a".repeat(4998), "b"},
          {"a".repeat(4999), "b"},
          {"😀".repeat(1500), "😀".repeat(1500)},
          {"😀".repeat(1249), "😀".repeat(1250) + "b"}
        }) {
      String firstText = pair[0], secondText = pair[1];
      boolean fits = firstText.length() + 1 + secondText.length() <= 5000;
      String session = start("one").path("id").asString();
      UUID first = UUID.randomUUID(), second = UUID.randomUUID();
      ready("one", session, first, WaveAudioTest.wave(32000));
      ready("one", session, second, WaveAudioTest.wave(32000));
      transcription(first);
      transcription(second);
      mvc.perform(
              post("/api/v1/practice/speaking/voice-sessions/" + session + "/turns")
                  .with(owner("one"))
                  .header("Idempotency-Key", UUID.randomUUID())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      json.writeValueAsString(
                          Map.of("mediaId", first, "expectedVersion", 0, "transcript", firstText))))
          .andExpect(status().isOk());
      mvc.perform(
              post("/api/v1/practice/speaking/voice-sessions/" + session + "/turns")
                  .with(owner("one"))
                  .header("Idempotency-Key", UUID.randomUUID())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      json.writeValueAsString(
                          Map.of(
                              "mediaId", second, "expectedVersion", 1, "transcript", secondText))))
          .andExpect(status().is(fits ? 200 : 422));
      var frozen =
          json.readTree(
              mvc.perform(
                      post("/api/v1/practice/speaking/voice-sessions/" + session + "/snapshots")
                          .with(owner("one"))
                          .header("Idempotency-Key", UUID.randomUUID())
                          .contentType(MediaType.APPLICATION_JSON)
                          .content(
                              json.writeValueAsString(
                                  Map.of("expectedVersion", fits ? 2 : 1, "phase", "FINAL"))))
                  .andExpect(status().isOk())
                  .andReturn()
                  .getResponse()
                  .getContentAsString());
      String text =
          db.sql("SELECT body->>'transcript' FROM voice_snapshot WHERE id=:id")
              .param("id", UUID.fromString(frozen.path("id").asString()))
              .query(String.class)
              .single();
      assertEquals(
          fits ? firstText.length() + 1 + secondText.length() : firstText.length(), text.length());
    }
  }
}
