package com.bandup.profile.preferences;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.profile.web.ProblemHandler;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
    properties = {
      "bandup.consumer.enabled=false",
      "bandup.planner.enabled=false",
      "bandup.security.issuer=https://identity.example/realms/bandup",
      "bandup.security.jwk-set-uri=https://identity.example/certs"
    })
@AutoConfigureMockMvc
@Testcontainers
class ProfileIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Autowired MockMvc mvc;
  @Autowired ProblemHandler problems;
  @Autowired org.springframework.jdbc.core.simple.JdbcClient db;

  private org.springframework.test.web.servlet.request.RequestPostProcessor learner(String sub) {
    return jwt().jwt(j -> j.subject(sub)).authorities(new SimpleGrantedAuthority("ROLE_LEARNER"));
  }

  @Test
  void languageIsOwnedAndIndependentOfStudyRevision() throws Exception {
    String url = "/api/v1/profile/language";
    mvc.perform(
            patch(url)
                .with(learner("language-a"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"preferredLanguage\":\"fr\"}"))
        .andExpect(status().is4xxClientError());
    for (String value : List.of("vi", "en")) {
      mvc.perform(
              patch(url)
                  .with(learner("language-a"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"preferredLanguage\":\"" + value + "\"}"))
          .andExpect(status().isOk());
      mvc.perform(get("/api/v1/profile/me").with(learner("language-a")))
          .andExpect(jsonPath("$.preferredLanguage").value(value))
          .andExpect(jsonPath("$.revision").value(0));
    }
    mvc.perform(get("/api/v1/profile/me").with(learner("language-b")))
        .andExpect(jsonPath("$.preferredLanguage").doesNotExist());
  }

  @Test
  void anonymousAndWrongRoleAreDenied() throws Exception {
    mvc.perform(get("/api/v1/profile/me"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"))
        .andExpect(jsonPath("$.action").value("SIGN_IN"))
        .andExpect(jsonPath("$.traceId").isNotEmpty());
    mvc.perform(
            get("/api/v1/profile/me")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
        .andExpect(status().isForbidden());
    for (String role : List.of("CONTENT_AUTHOR", "CONTENT_REVIEWER", "UNRECOGNIZED"))
      mvc.perform(
              get("/api/v1/profile/me")
                  .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role))))
          .andExpect(status().isForbidden());
    mvc.perform(get("/internal/users").with(learner("alice"))).andExpect(status().isForbidden());
  }

  @Test
  void preferencesPersistAreIsolatedAndRejectStaleWrites() throws Exception {
    mvc.perform(get("/api/v1/profile/me").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.revision").value(0));
    String body =
        """
        {"name":"Alice","examTrack":"Academic","targetBand":7.5,"officialScore":null,
        "examDate":null,"timezone":"Asia/Ho_Chi_Minh","dailyMinutes":15,"interests":["travel"],"expectedRevision":0}
        """;
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.revision").value(1));
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("PROFILE_REVISION_CONFLICT"))
        .andExpect(jsonPath("$.action").value("RELOAD_PROFILE"));
    mvc.perform(get("/api/v1/profile/me").with(learner("alice")))
        .andExpect(jsonPath("$.name").value("Alice"));
    mvc.perform(get("/api/v1/profile/me").with(learner("bob")))
        .andExpect(jsonPath("$.name").value(""));
    mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("alice")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.onboardingCompletedAt").isNotEmpty());
    mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("alice")))
        .andExpect(status().isOk());
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("7.5", "7.3")))
        .andExpect(status().is(422))
        .andExpect(jsonPath("$.code").value("PROFILE_TARGET_BAND_INVALID"));
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("alice"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("\"name\":", "\"ownerId\":\"bob\",\"name\":")))
        .andExpect(status().is(422))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
  }

  @Test
  void malformedAndInvalidValuesAreRejected() throws Exception {
    mvc.perform(get("/api/v1/profile/does-not-exist").with(learner("unknown-route")))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    mvc.perform(post("/api/v1/profile/me").with(learner("wrong-method")))
        .andExpect(status().isMethodNotAllowed());
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("mallory"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("REQUEST_MALFORMED"));
    mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("new")))
        .andExpect(status().is(422));
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("missing-revision"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"name":"Learner","examTrack":"Academic","targetBand":7.5,"timezone":"UTC","dailyMinutes":15,"interests":[]}
                    """))
        .andExpect(status().is(422))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.fieldErrors[0].field").value("expectedRevision"))
        .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"));
  }

  @Test
  void migrationUpgradePreservesExistingPreferences() throws Exception {
    var configuration =
        org.flywaydb.core.Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .schemas("upgrade_check")
            .defaultSchema("upgrade_check");
    configuration.target("1").load().migrate();
    try (var connection =
            java.sql.DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        var statement = connection.createStatement()) {
      statement.execute(
          "INSERT INTO upgrade_check.learner_preference(owner_id,name) VALUES ('existing','Existing learner')");
      configuration.target(org.flywaydb.core.api.MigrationVersion.LATEST).load().migrate();
      try (var row =
          statement.executeQuery(
              "SELECT name,current_level,onboarding_skipped_at FROM upgrade_check.learner_preference WHERE owner_id='existing'")) {
        org.junit.jupiter.api.Assertions.assertTrue(row.next());
        org.junit.jupiter.api.Assertions.assertEquals("Existing learner", row.getString(1));
        org.junit.jupiter.api.Assertions.assertEquals("Not sure yet", row.getString(2));
        org.junit.jupiter.api.Assertions.assertNull(row.getObject(3));
      }
    }
  }

  @Test
  void skippedOnboardingIsIncompleteIdempotentAndCompletionAdvancesRevisionOnce() throws Exception {
    mvc.perform(post("/api/v1/profile/onboarding/skip").with(learner("skip")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.onboardingStatus").value("INCOMPLETE"))
        .andExpect(jsonPath("$.onboardingSkippedAt").isNotEmpty())
        .andExpect(jsonPath("$.revision").value(1));
    mvc.perform(post("/api/v1/profile/onboarding/skip").with(learner("skip")))
        .andExpect(jsonPath("$.revision").value(1));
    db.sql("UPDATE learner_preference SET name='Learner' WHERE owner_id='skip'").update();
    mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("skip")))
        .andExpect(jsonPath("$.onboardingStatus").value("COMPLETED"))
        .andExpect(jsonPath("$.revision").value(2));
    mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("skip")))
        .andExpect(jsonPath("$.revision").value(2));
    mvc.perform(post("/api/v1/profile/onboarding/skip").with(learner("skip")))
        .andExpect(jsonPath("$.onboardingStatus").value("COMPLETED"))
        .andExpect(jsonPath("$.revision").value(2));
  }

  @Test
  void expiredUnchangedExamDateDoesNotBlockOtherEditsButNewPastDateIsRejected() throws Exception {
    mvc.perform(get("/api/v1/profile/me").with(learner("date")));
    db.sql("UPDATE learner_preference SET exam_date='2020-01-01' WHERE owner_id='date'").update();
    String body =
        """
        {"name":"Date learner","examTrack":"Academic","targetBand":7.5,"examDate":"2020-01-01",
        "timezone":"UTC+14:00","dailyMinutes":15,"interests":[],"expectedRevision":0}
        """;
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("date"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.examDate").value("2020-01-01"))
        .andExpect(jsonPath("$.examDateStatus").value("EXPIRED"))
        .andExpect(jsonPath("$.daysUntilExam").value(0));
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("date"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    body.replace("2020-01-01", "2020-01-02")
                        .replace("\"expectedRevision\":0", "\"expectedRevision\":1")))
        .andExpect(status().is(422))
        .andExpect(jsonPath("$.code").value("PROFILE_EXAM_DATE_INVALID"));
    mvc.perform(
            patch("/api/v1/profile/preferences")
                .with(learner("date"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    body.replace("\"2020-01-01\"", "null")
                        .replace("\"expectedRevision\":0", "\"expectedRevision\":1")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.examDateStatus").value("NOT_BOOKED"));
  }

  @Test
  void legacyImportRequiresConsentIsAtomicOwnedAndIdempotent() throws Exception {
    String body =
        """
        {"source":"bandup_profile","schemaVersion":1,"consent":true,"preferences":
        {"name":"Imported learner","examTrack":"Academic","targetBand":7.5,"officialScore":6.5,
        "examDate":null,"timezone":"UTC","dailyMinutes":15,"interests":[],"expectedRevision":0}}
        """;
    mvc.perform(
            post("/api/v1/profile/imports")
                .with(learner("fractional-schema"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("\"schemaVersion\":1", "\"schemaVersion\":1.5")))
        .andExpect(status().is(422));
    mvc.perform(
            post("/api/v1/profile/imports")
                .with(learner("fractional-revision"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("\"expectedRevision\":0", "\"expectedRevision\":0.5")))
        .andExpect(status().is(422));
    mvc.perform(
            post("/api/v1/profile/imports")
                .with(learner("import"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("true", "false")))
        .andExpect(status().is(422));
    mvc.perform(
            post("/api/v1/profile/imports")
                .with(learner("import"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("7.5", "7.3")))
        .andExpect(status().is(422));
    org.junit.jupiter.api.Assertions.assertEquals(
        0L,
        db.sql("SELECT count(*) FROM profile_import WHERE owner_id='import'")
            .query(Long.class)
            .single());
    mvc.perform(
            post("/api/v1/profile/imports")
                .with(learner("import"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Imported learner"))
        .andExpect(jsonPath("$.revision").value(1))
        .andExpect(jsonPath("$.officialScore").value(6.5))
        .andExpect(jsonPath("$.onboardingStatus").value("INCOMPLETE"));
    mvc.perform(
            post("/api/v1/profile/imports")
                .with(learner("import"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("Imported learner", "Overwritten")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Imported learner"))
        .andExpect(jsonPath("$.revision").value(1));
    mvc.perform(get("/api/v1/profile/me").with(learner("not-imported")))
        .andExpect(jsonPath("$.name").value(""));
    mvc.perform(
            post("/api/v1/profile/imports")
                .with(learner("import-sensitive"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("\"name\":", "\"estimatedBand\":9,\"name\":")))
        .andExpect(status().is(422));
  }

  @Test
  void unexpectedFailureProvidesRecoveryAndTraceWithoutEchoingTheException() {
    var request =
        new org.springframework.mock.web.MockHttpServletRequest(
            "PATCH", "/api/v1/profile/preferences");
    request.setAttribute("requestId", "test-reference");
    var result = problems.unexpected(new IllegalStateException("private-test-payload"), request);
    org.junit.jupiter.api.Assertions.assertEquals(500, result.getStatusCode().value());
    org.junit.jupiter.api.Assertions.assertEquals(
        "UNEXPECTED_OPERATION_FAILURE", result.getBody().get("code"));
    org.junit.jupiter.api.Assertions.assertEquals(
        "CHECK_CURRENT_STATE", result.getBody().get("action"));
    org.junit.jupiter.api.Assertions.assertEquals(false, result.getBody().get("retryable"));
    org.junit.jupiter.api.Assertions.assertFalse(
        result.getBody().toString().contains("private-test-payload"));
    org.junit.jupiter.api.Assertions.assertNotNull(result.getBody().get("traceId"));
  }

  @Test
  void rollbackDoesNotHideTheOriginalUnavailableDatabaseFailure() {
    var request =
        new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/profile/me");
    request.setAttribute("requestId", "test-reference");
    var rollback =
        new org.springframework.transaction.TransactionSystemException(
            "rollback failed", new java.sql.SQLException("closed"));
    rollback.initApplicationException(
        new org.springframework.dao.DataAccessResourceFailureException("private-original-marker"));
    var result = problems.unexpected(rollback, request);
    org.junit.jupiter.api.Assertions.assertEquals(503, result.getStatusCode().value());
    org.junit.jupiter.api.Assertions.assertEquals(
        "SERVICE_TEMPORARILY_UNAVAILABLE", result.getBody().get("code"));
    org.junit.jupiter.api.Assertions.assertEquals(true, result.getBody().get("retryable"));
    org.junit.jupiter.api.Assertions.assertFalse(
        result.getBody().toString().contains("private-original-marker"));
  }
}
