package com.bandup.gateway.security;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class RealmPolicyTest {
  @Test
  void ragWorkersHaveNarrowServiceGrantsAndBrowserAccessRemainsExplicit() throws Exception {
    var realm =
        new tools.jackson.databind.ObjectMapper()
            .readTree(Files.readString(Path.of("../infra/keycloak/realm.json")));
    assertEquals("[\"LEARNER\"]", realm.get("defaultRoles").toString());
    assertTrue(realm.get("bruteForceProtected").asBoolean());
    for (var client : realm.get("clients")) {
      boolean worker =
          java.util.Set.of(
                  "assessment-worker",
                  "ai-tutor-worker",
                  "content-indexer",
                  "profile-worker",
                  "ops-monitor")
              .contains(client.get("clientId").asString());
      assertEquals(worker, client.get("serviceAccountsEnabled").asBoolean());
      if (worker) {
        assertFalse(client.get("fullScopeAllowed").asBoolean());
        assertFalse(client.get("standardFlowEnabled").asBoolean());
        assertFalse(client.get("publicClient").asBoolean());
        assertFalse(client.get("protocolMappers").toString().contains("realm_access"));
      }
      assertFalse(client.get("directAccessGrantsEnabled").asBoolean());
      if (!worker && !client.get("clientId").asString().equals("bandup-bff")) {
        assertTrue(client.get("bearerOnly").asBoolean());
        assertFalse(client.get("fullScopeAllowed").asBoolean());
      }
    }
    for (var scope : realm.path("clientScopeMappings").path("bandup-practice")) {
      if (scope.path("client").asString().equals("ai-tutor-worker"))
        assertTrue(scope.path("roles").toString().contains("MEDIA_READ"));
      else assertFalse(scope.path("roles").toString().contains("MEDIA_READ"));
    }
    var roles = realm.get("roles").get("client");
    assertEquals(5, roles.get("bandup-admin").size());
    var owner = roles.get("bandup-admin").get(4);
    assertEquals("ADMIN", owner.path("name").asString());
    assertTrue(owner.path("composite").asBoolean());
    assertFalse(owner.path("composites").toString().contains("EMBED_INGEST"));
    assertTrue(owner.path("composites").path("realm").toString().contains("LEARNER"));
    assertTrue(roles.get("bandup-content").toString().contains("RETRIEVAL_VERIFY"));
    assertEquals("EMBED_INGEST", roles.get("bandup-ai-tutor").get(0).get("name").asString());
    var mapper = realm.get("clients").get(0).get("protocolMappers");
    assertTrue(mapper.toString().contains("resource_access.bandup-admin.roles"));
    assertTrue(mapper.toString().contains("included.client.audience\":\"bandup-content"));
    assertTrue(mapper.toString().contains("bandup-ai-tutor"));
    assertEquals(5, realm.get("users").size());
    for (var service : realm.get("users")) assertTrue(service.get("realmRoles").isEmpty());
  }
}
