package com.bandup.gateway.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class IdentityAccessTest {
  HttpServer server;
  IdentityAccess access;
  final ObjectMapper json = new ObjectMapper();
  final UUID actor = UUID.randomUUID(), target = UUID.randomUUID();
  final Set<String> grants = new HashSet<>(), adminGrants = new HashSet<>();
  final List<String> operations = new ArrayList<>();
  boolean operator = true, auditAvailable = true, inherited = false, finalized = false;

  Map<String, Object> actor() {
    return Map.of(
        "sub",
        actor.toString(),
        "scope",
        "openid kc-admin-api",
        "auth_time",
        Instant.now().getEpochSecond(),
        "resource_access",
        Map.of("bandup-admin", Map.of("roles", List.of("SECURITY_ADMIN"))));
  }

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getPath(), method = exchange.getRequestMethod();
          Object body = Map.of();
          int status = 200;
          if (path.endsWith("identity-audit")) {
            var input = json.readTree(exchange.getRequestBody().readAllBytes());
            operations.add("AUDIT:" + input.path("phase").asString());
            body = Map.of("outcome", finalized ? "VERIFIED" : input.path("phase").asString());
            status = auditAvailable ? 200 : 503;
          } else if (!method.equals("GET")) {
            operations.add(method + ":" + path);
            if (path.endsWith("/role-mappings/clients/content")
                || path.endsWith("/role-mappings/clients/admin")) {
              var input = json.readTree(exchange.getRequestBody().readAllBytes());
              String name = input.get(0).path("name").asString();
              var targetGrants = path.endsWith("/admin") ? adminGrants : grants;
              if (method.equals("POST")) targetGrants.add(name);
              else targetGrants.remove(name);
            }
            status = 204;
          } else if (path.endsWith("/clients")) {
            boolean admin = exchange.getRequestURI().getQuery().contains("bandup-admin");
            body =
                List.of(
                    Map.of(
                        "id",
                        admin ? "admin" : "content",
                        "clientId",
                        admin ? "bandup-admin" : "bandup-content"));
          } else if (path.endsWith("/clients/admin/composite") && path.contains(actor.toString())) {
            body = operator ? List.of(Map.of("name", "SECURITY_ADMIN")) : List.of();
          } else if (path.endsWith("/clients/admin/composite")) {
            body = adminGrants.stream().map(n -> Map.of("name", n)).toList();
          } else if (path.endsWith("/clients/content/composite")) {
            var names = new HashSet<>(grants);
            if (inherited) names.add("KNOWLEDGE_PUBLISHER");
            body = names.stream().map(n -> Map.of("name", n)).toList();
          } else if (path.endsWith("/realm/composite")) {
            body = List.of(Map.of("name", "CONTENT_AUTHOR"));
          } else if (path.endsWith("/role-mappings")) {
            body =
                Map.of(
                    "clientMappings",
                    Map.of(
                        "bandup-content",
                        Map.of("mappings", grants.stream().map(n -> Map.of("name", n)).toList()),
                        "bandup-admin",
                        Map.of(
                            "mappings",
                            adminGrants.stream().map(n -> Map.of("name", n)).toList())));
          } else if (path.contains("/roles/")) {
            String name = path.substring(path.lastIndexOf('/') + 1);
            body = Map.of("id", UUID.randomUUID().toString(), "name", name);
          } else if (path.endsWith("/users")) {
            assertTrue(
                exchange
                    .getRequestURI()
                    .getRawQuery()
                    .contains("synthetic%2Brag%40example.invalid"));
            body =
                List.of(
                    Map.of(
                        "id",
                        target.toString(),
                        "email",
                        "synthetic+rag@example.invalid",
                        "enabled",
                        true));
          } else if (path.endsWith(target.toString())) {
            body =
                Map.of(
                    "id",
                    target.toString(),
                    "email",
                    "synthetic+rag@example.invalid",
                    "enabled",
                    true);
          } else status = 404;
          byte[] bytes = json.writeValueAsBytes(body);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
          if (status != 204) exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    String origin = "http://127.0.0.1:" + server.getAddress().getPort();
    access = new IdentityAccess(origin + "/realms/bandup", origin);
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void explicitGrantAndRevokeAreVerifiedAfterDurableIntent() {
    var grant = new IdentityAccess.Change("KNOWLEDGE_PUBLISHER", true, "Synthetic local check");
    var result =
        access.change("synthetic-token", actor(), target, UUID.randomUUID(), grant).block();
    assertEquals(List.of("KNOWLEDGE_PUBLISHER"), result.get("roles"));
    assertEquals("AUDIT:REQUESTED", operations.getFirst());
    assertEquals("AUDIT:VERIFIED", operations.getLast());
    var revoke = new IdentityAccess.Change("KNOWLEDGE_PUBLISHER", false, "Synthetic local check");
    assertEquals(
        List.of(),
        access
            .change("synthetic-token", actor(), target, UUID.randomUUID(), revoke)
            .block()
            .get("roles"));
    assertTrue(grants.isEmpty());
    assertEquals(
        "synthetic+rag@example.invalid",
        access
            .find("synthetic-token", actor(), "synthetic+rag@example.invalid")
            .block()
            .get("email"));
  }

  @Test
  void compositeAdminGrantUsesTheSameObservedAuditAndSelfProtection() {
    var change = new IdentityAccess.Change("ADMIN", true, "Synthetic solo Admin assignment");
    var result =
        access.change("synthetic-token", actor(), target, UUID.randomUUID(), change).block();
    assertTrue(((List<?>) result.get("roles")).contains("ADMIN"));
    assertEquals(List.of("ADMIN"), result.get("availableRoles"));
    assertEquals("AUDIT:REQUESTED", operations.getFirst());
    assertEquals("AUDIT:VERIFIED", operations.getLast());
    access
        .change(
            "synthetic-token",
            actor(),
            target,
            UUID.randomUUID(),
            new IdentityAccess.Change("ADMIN", false, "Synthetic solo Admin removal"))
        .block();
    assertTrue(adminGrants.isEmpty());
    assertThrows(
        ResponseStatusException.class,
        () -> access.change("synthetic-token", actor(), actor, UUID.randomUUID(), change).block());
  }

  @Test
  void revokedOperatorUnavailableAuditAndSelfChangesNeverMutateIdentity() {
    var change = new IdentityAccess.Change("KNOWLEDGE_PUBLISHER", true, "Synthetic local check");
    operator = false;
    assertThrows(
        ResponseStatusException.class,
        () -> access.change("synthetic-token", actor(), target, UUID.randomUUID(), change).block());
    assertTrue(operations.isEmpty());
    operator = true;
    auditAvailable = false;
    assertThrows(
        ResponseStatusException.class,
        () -> access.change("synthetic-token", actor(), target, UUID.randomUUID(), change).block());
    assertTrue(operations.stream().noneMatch(op -> op.startsWith("POST:")));
    operations.clear();
    assertThrows(
        ResponseStatusException.class,
        () -> access.change("synthetic-token", actor(), actor, UUID.randomUUID(), change).block());
    assertTrue(operations.isEmpty());
  }

  @Test
  void inheritedRoleCannotProduceFalseSuccessfulRevocation() {
    inherited = true;
    var change = new IdentityAccess.Change("KNOWLEDGE_PUBLISHER", false, "Synthetic local check");
    var error =
        assertThrows(
            ResponseStatusException.class,
            () ->
                access
                    .change("synthetic-token", actor(), target, UUID.randomUUID(), change)
                    .block());
    assertEquals(409, error.getStatusCode().value());
    assertEquals("AUDIT:CHECK_REQUIRED", operations.getLast());
    assertFalse(operations.contains("AUDIT:VERIFIED"));
  }

  @Test
  void staleIdentityAndUnlistedRolesAreRejected() {
    var stale = new HashMap<>(actor());
    stale.put("auth_time", Instant.now().minusSeconds(301).getEpochSecond());
    assertThrows(ResponseStatusException.class, () -> IdentityAccess.authorize(stale));
    assertThrows(ResponseStatusException.class, () -> IdentityAccess.authorize(Map.of()));
    assertDoesNotThrow(() -> IdentityAccess.authorize(actor()));
    assertThrows(
        ResponseStatusException.class,
        () ->
            access
                .change(
                    "synthetic-token",
                    actor(),
                    target,
                    UUID.randomUUID(),
                    new IdentityAccess.Change("SECURITY_ADMIN", true, "Unlisted grant"))
                .block());
    assertTrue(operations.isEmpty());
  }

  @Test
  void finalizedRequestCannotReapplyAnOldGrant() {
    finalized = true;
    var input = new IdentityAccess.Change("KNOWLEDGE_PUBLISHER", true, "Synthetic local check");
    var error =
        assertThrows(
            ResponseStatusException.class,
            () ->
                access
                    .change("synthetic-token", actor(), target, UUID.randomUUID(), input)
                    .block());
    assertEquals(409, error.getStatusCode().value());
    assertTrue(operations.stream().noneMatch(op -> op.startsWith("POST:")));
  }
}
