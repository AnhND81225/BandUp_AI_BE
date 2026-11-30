package com.bandup.profile;

import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"bandup.security.issuer=https://identity.example/realms/bandup", "bandup.security.jwk-set-uri=https://identity.example/certs"})
@AutoConfigureMockMvc
@Testcontainers
class ProfileIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");
    @Autowired MockMvc mvc;
    private org.springframework.test.web.servlet.request.RequestPostProcessor learner(String sub) {
        return jwt().jwt(j -> j.subject(sub)).authorities(new SimpleGrantedAuthority("ROLE_LEARNER"));
    }

    @Test void anonymousAndWrongRoleAreDenied() throws Exception {
        mvc.perform(get("/api/v1/profile/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/profile/me").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
            .andExpect(status().isForbidden());
        mvc.perform(get("/internal/users").with(learner("alice"))).andExpect(status().isForbidden());
    }
    @Test void preferencesPersistAreIsolatedAndRejectStaleWrites() throws Exception {
        mvc.perform(get("/api/v1/profile/me").with(learner("alice")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(0));
        String body = """
          {"name":"Alice","examTrack":"Academic","targetBand":7.5,"officialScore":null,
          "examDate":null,"timezone":"Asia/Ho_Chi_Minh","dailyMinutes":15,"interests":["travel"],"expectedRevision":0}
          """;
        mvc.perform(patch("/api/v1/profile/preferences").with(learner("alice")).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(patch("/api/v1/profile/preferences").with(learner("alice")).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isConflict()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(get("/api/v1/profile/me").with(learner("alice"))).andExpect(jsonPath("$.name").value("Alice"));
        mvc.perform(get("/api/v1/profile/me").with(learner("bob"))).andExpect(jsonPath("$.name").value(""));
        mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("alice"))).andExpect(status().isOk()).andExpect(jsonPath("$.onboardingCompletedAt").isNotEmpty());
        mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("alice"))).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/profile/preferences").with(learner("alice")).contentType(MediaType.APPLICATION_JSON).content(body.replace("7.5", "7.3")))
            .andExpect(status().isUnprocessableEntity());
        mvc.perform(patch("/api/v1/profile/preferences").with(learner("alice")).contentType(MediaType.APPLICATION_JSON).content(body.replace("\"name\":", "\"ownerId\":\"bob\",\"name\":")))
            .andExpect(status().isBadRequest());
    }
    @Test void malformedAndInvalidValuesAreRejected() throws Exception {
        mvc.perform(get("/api/v1/profile/does-not-exist").with(learner("unknown-route")))
            .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(post("/api/v1/profile/me").with(learner("wrong-method")))
            .andExpect(status().isMethodNotAllowed());
        mvc.perform(patch("/api/v1/profile/preferences").with(learner("mallory")).contentType(MediaType.APPLICATION_JSON).content("{"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/profile/onboarding/complete").with(learner("new"))).andExpect(status().isUnprocessableEntity());
        mvc.perform(patch("/api/v1/profile/preferences").with(learner("missing-revision"))
            .contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Learner","examTrack":"Academic","targetBand":7.5,"timezone":"UTC","dailyMinutes":15,"interests":[]}
            """)).andExpect(status().isBadRequest());
    }
    @Test void migrationUpgradePreservesExistingPreferences() throws Exception {
        var configuration = org.flywaydb.core.Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword())
            .schemas("upgrade_check").defaultSchema("upgrade_check");
        configuration.target("1").load().migrate();
        try (var connection = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("INSERT INTO upgrade_check.learner_preference(owner_id,name) VALUES ('existing','Existing learner')");
            configuration.target(org.flywaydb.core.api.MigrationVersion.LATEST).load().migrate();
            try (var row = statement.executeQuery("SELECT name,current_level FROM upgrade_check.learner_preference WHERE owner_id='existing'")) {
                org.junit.jupiter.api.Assertions.assertTrue(row.next());
                org.junit.jupiter.api.Assertions.assertEquals("Existing learner",row.getString(1));
                org.junit.jupiter.api.Assertions.assertEquals("Not sure yet",row.getString(2));
            }
        }
    }
}
