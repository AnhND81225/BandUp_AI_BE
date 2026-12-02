package com.bandup.gateway;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RealmPolicyTest {
    @Test void ragCapabilitiesAreDeclaredButCannotBeMintedByDefaultOrBrowserClients() throws Exception {
        var realm = new tools.jackson.databind.ObjectMapper().readTree(Files.readString(Path.of("../infra/keycloak/realm.json")));
        assertEquals("[\"LEARNER\"]", realm.get("defaultRoles").toString());
        assertTrue(realm.get("bruteForceProtected").asBoolean());
        for (var client : realm.get("clients")) {
            assertFalse(client.get("serviceAccountsEnabled").asBoolean());
            assertFalse(client.get("directAccessGrantsEnabled").asBoolean());
            if (!client.get("clientId").asString().equals("bandup-bff")) {
                assertTrue(client.get("bearerOnly").asBoolean());
                assertFalse(client.get("fullScopeAllowed").asBoolean());
            }
        }
        var roles = realm.get("roles").get("client");
        assertEquals(4, roles.get("bandup-admin").size());
        assertTrue(roles.get("bandup-content").toString().contains("RETRIEVAL_VERIFY"));
        assertEquals("EMBED_INGEST", roles.get("bandup-ai-tutor").get(0).get("name").asString());
        var mapper = realm.get("clients").get(0).get("protocolMappers");
        assertTrue(mapper.toString().contains("resource_access.bandup-admin.roles"));
        assertFalse(mapper.toString().contains("included.client.audience\":\"bandup-content"));
        assertFalse(mapper.toString().contains("included.client.audience\":\"bandup-ai-tutor"));
    }
}
