package com.bandup.profile.privacy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.profile.client.ServiceHttp;
import com.bandup.profile.exception.ProfileProblem;
import com.bandup.profile.messaging.AssessmentConsumer;
import com.bandup.profile.persistence.AdaptiveStore;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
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
class PrivacyIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Autowired PrivacyService privacy;
  @Autowired AssessmentConsumer consumer;
  @Autowired PrivacyDownloadController download;
  @Autowired AdaptiveStore s;
  @Autowired MockMvc mvc;
  @MockitoBean ServiceHttp http;

  Jwt actor(String subject, long seconds) {
    return Jwt.withTokenValue("synthetic")
        .header("alg", "RS256")
        .subject(subject)
        .claim("auth_time", Instant.now().plusSeconds(seconds).getEpochSecond())
        .build();
  }

  UUID id(Map<String, Object> row) {
    return UUID.fromString(row.get("id").toString());
  }

  @Test
  void confirmedOwnedRequestsAreIdempotentReauthenticatedAndVersioned() throws Exception {
    var owner = actor("privacy-owner", 0);
    var key = UUID.randomUUID();
    assertThrows(
        ProfileProblem.class,
        () -> privacy.create(actor("privacy-owner", -301), key, "EXPORT", "EXPORT MY DATA"));
    assertThrows(
        ProfileProblem.class,
        () -> privacy.create(actor("privacy-owner", 31), key, "EXPORT", "EXPORT MY DATA"));
    assertThrows(ProfileProblem.class, () -> privacy.create(owner, key, "DELETE", "yes"));
    var row = privacy.create(owner, key, "DELETE", "DELETE MY ACCOUNT");
    var request = id(row);
    assertEquals(row, privacy.create(owner, key, "DELETE", "DELETE MY ACCOUNT"));
    assertThrows(
        ProfileProblem.class, () -> privacy.create(owner, key, "EXPORT", "EXPORT MY DATA"));
    assertThrows(ProfileProblem.class, () -> privacy.owned("someone-else", request));
    assertEquals(10, ((List<?>) row.get("steps")).size());
    mvc.perform(
            post("/api/v1/admin/privacy/requests/" + request + "/approve")
                .with(
                    jwt()
                        .jwt(j -> j.subject("viewer"))
                        .authorities(new SimpleGrantedAuthority("PERM_AI_VIEWER")))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json")
                .content("{\"expectedVersion\":0,\"reason\":\"Controlled processing\"}"))
        .andExpect(status().isForbidden());
    privacy.approve(
        actor("privacy-reviewer", 0),
        request,
        UUID.randomUUID(),
        0,
        "Controlled synthetic request review");
    assertThrows(ProfileProblem.class, () -> privacy.cancel(owner, request, UUID.randomUUID(), 0));
    assertEquals("CANCELLED", privacy.cancel(owner, request, UUID.randomUUID(), 1).get("state"));
    assertEquals(
        0L,
        s.db
            .sql("SELECT count(*) FROM learner_preference WHERE owner_id='privacy-reviewer'")
            .query(Long.class)
            .single());
  }

  @Test
  @org.springframework.security.test.context.support.WithMockUser(roles = "LEARNER")
  void leasedExportNeverReturnsACompletionMarkerOnDependencyFailure() throws Exception {
    var owner = actor("export-owner", 0);
    var request = id(privacy.create(owner, UUID.randomUUID(), "EXPORT", "EXPORT MY DATA"));
    var lease = privacy.beginExport(owner, request);
    assertEquals("export-owner", privacy.binding(request, lease).get("ownerId"));
    assertThrows(ProfileProblem.class, () -> privacy.binding(request, UUID.randomUUID()));
    assertThrows(ProfileProblem.class, () -> privacy.beginExport(owner, request));
    privacy.releaseExport(request, lease);
    when(http.call(eq("POST"), anyString(), any())).thenReturn(Map.of("resources", List.of()));
    var bytes = new ByteArrayOutputStream();
    download.download(owner, request).getBody().writeTo(bytes);
    assertTrue(bytes.toString().contains("\"exportComplete\":true"));
    when(http.call(eq("POST"), anyString(), any()))
        .thenThrow(new IllegalStateException("Synthetic private failure"));
    var partial = new ByteArrayOutputStream();
    assertThrows(
        java.io.IOException.class,
        () -> download.download(owner, request).getBody().writeTo(partial));
    assertFalse(partial.toString().contains("exportComplete"));
    assertFalse(partial.toString().contains("Synthetic private failure"));
    when(http.call(eq("POST"), anyString(), any())).thenReturn(Map.of("resources", List.of()));
    download.download(owner, request).getBody().writeTo(new ByteArrayOutputStream());
    var expired = privacy.beginExport(owner, request);
    s.db
        .sql("UPDATE privacy_request SET export_until=now()-interval '1 second' WHERE id=:id")
        .param("id", request)
        .update();
    assertThrows(
        ProfileProblem.class, () -> privacy.exportGenerated(owner.getSubject(), request, expired));
    privacy.releaseExport(request, expired);
  }

  @Test
  void erasedSubjectsCannotRecreatePreferencesOrCallOwnedRoutes() throws Exception {
    var owner = "erasure-owner";
    var request = UUID.randomUUID();
    s.db
        .sql("INSERT INTO learner_preference(owner_id) VALUES(:owner)")
        .param("owner", owner)
        .update();
    String insert =
        "INSERT INTO vocabulary_card(owner_id,lemma,sense,language,context,evaluation_id,content_version_id) VALUES(:owner,'book','volume','en','a book',gen_random_uuid(),gen_random_uuid())";
    s.db.sql(insert).param("owner", owner).update();
    s.db
        .sql("INSERT INTO study_clock VALUES(:owner,gen_random_uuid(),now())")
        .param("owner", owner)
        .update();
    s.db
        .sql("INSERT INTO study_time_day VALUES(:owner,current_date,10000)")
        .param("owner", owner)
        .update();
    s.db
        .sql("SELECT erase_privacy_subject(:id,:owner)")
        .param("id", request)
        .param("owner", owner)
        .query(String.class)
        .single();
    assertEquals(
        0,
        s.db
            .sql(
                "SELECT (SELECT count(*) FROM study_clock WHERE owner_id=:owner)+(SELECT count(*) FROM study_time_day WHERE owner_id=:owner)")
            .param("owner", owner)
            .query(Integer.class)
            .single());
    assertEquals(
        0L,
        s.db
            .sql("SELECT count(*) FROM vocabulary_card WHERE owner_id=:owner")
            .param("owner", owner)
            .query(Long.class)
            .single());
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () -> s.db.sql(insert).param("owner", owner).update());
    assertFalse(
        s.db
            .sql("SELECT EXISTS(SELECT FROM learner_preference WHERE owner_id=:owner)")
            .param("owner", owner)
            .query(Boolean.class)
            .single());
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () ->
            s.db
                .sql("INSERT INTO learner_preference(owner_id) VALUES(:owner)")
                .param("owner", owner)
                .update());
    mvc.perform(
            get("/api/v1/profile/preferences")
                .with(
                    jwt()
                        .jwt(j -> j.subject(owner))
                        .authorities(new SimpleGrantedAuthority("ROLE_LEARNER"))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ACCOUNT_DELETING"));
    var event =
        Map.of(
            "eventId",
            UUID.randomUUID(),
            "type",
            "correction.completed",
            "schemaVersion",
            1,
            "occurredAt",
            Instant.now().toString(),
            "ownerId",
            owner,
            "aggregateId",
            UUID.randomUUID(),
            "aggregateRevision",
            1,
            "correlationId",
            UUID.randomUUID(),
            "payload",
            Map.of(
                "checkId",
                UUID.randomUUID(),
                "assessmentId",
                UUID.randomUUID(),
                "findingId",
                UUID.randomUUID()));
    assertFalse(consumer.accept(s.json(event), owner));
    verify(http, never()).get(anyString());
    assertEquals("origin", s.db.sql("SHOW session_replication_role").query(String.class).single());
  }
}
