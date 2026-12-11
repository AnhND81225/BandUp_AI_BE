package com.bandup.gateway.auth;

import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/** Delegated Keycloak administration. The BFF never stores an IdP administrator credential. */
@Component
class IdentityAccess {
  record Change(
      @NotBlank String role, @NotNull Boolean granted, @NotBlank @Size(max = 500) String reason) {}

  private final WebClient keycloak, audit;
  private final String realmPath, keycloakOrigin;
  static final Map<String, String> ROLES =
      Map.of(
          "ADMIN",
          "bandup-admin",
          "AI_VIEWER",
          "bandup-admin",
          "AI_OPERATOR",
          "bandup-admin",
          "AI_BUDGET_MANAGER",
          "bandup-admin",
          "KNOWLEDGE_AUTHOR",
          "bandup-content",
          "KNOWLEDGE_REVIEWER",
          "bandup-content",
          "KNOWLEDGE_PUBLISHER",
          "bandup-content");

  IdentityAccess(
      @Value("${OIDC_INTERNAL_BASE}") String internal,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai) {
    var uri = java.net.URI.create(internal);
    if (!uri.getPath().matches("/realms/[a-zA-Z0-9_-]+"))
      throw new IllegalArgumentException("An explicit realm URL is required");
    realmPath = "/admin" + uri.getPath();
    keycloakOrigin = uri.resolve("/").toString();
    var connector =
        new ReactorClientHttpConnector(
            HttpClient.create()
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, 2000)
                .responseTimeout(Duration.ofSeconds(3)));
    keycloak =
        WebClient.builder()
            .baseUrl(uri.resolve("/").toString())
            .clientConnector(connector)
            .codecs(c -> c.defaultCodecs().maxInMemorySize(128 * 1024))
            .build();
    audit = WebClient.builder().baseUrl(ai).clientConnector(connector).build();
  }

  static void authorize(Map<String, Object> claims) {
    if (!AdminController.roles(claims).contains("SECURITY_ADMIN")) throw denied();
    if (!(claims.get("scope") instanceof String scope)
        || !java.util.Arrays.asList(scope.split(" ")).contains("kc-admin-api")) throw denied();
    var time = claims.get("auth_time");
    if (!(time instanceof Number n)
        || n.longValue() > Instant.now().getEpochSecond() + 30
        || n.longValue() < Instant.now().minusSeconds(300).getEpochSecond()) throw denied();
  }

  Mono<Map<String, Object>> find(String token, Map<String, Object> actor, String email) {
    if (email.length() > 254 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
      return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST));
    return liveOperator(token, actor)
        .then(
            get(
                token,
                realmPath
                    + "/users?email="
                    + java.net.URLEncoder.encode(email, java.nio.charset.StandardCharsets.UTF_8)
                    + "&exact=true&max=2",
                List.class))
        .flatMap(rows -> {
          if (rows.size() != 1
              || !(rows.getFirst() instanceof Map<?, ?> user)
              || !email.equalsIgnoreCase(Objects.toString(user.get("email"), ""))
              || user.containsKey("serviceAccountClientId"))
            return Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND));
          return view(token, UUID.fromString(user.get("id").toString()), user);
        });
  }

  Mono<Map<String, Object>> change(
      String token, Map<String, Object> actor, UUID id, UUID key, Change input) {
    if (!ROLES.containsKey(input.role())
        || input.reason().isBlank()
        || input.reason().length() > 500)
      return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST));
    if (id.toString().equals(actor.get("sub"))) return Mono.error(denied());
    String client = ROLES.get(input.role());
    return liveOperator(token, actor)
        .then(get(token, realmPath + "/users/" + id, Map.class))
        .flatMap(user -> {
          if (user.containsKey("serviceAccountClientId")) return Mono.error(denied());
          return clientId(token, client)
              .flatMap(clientId -> {
                String mapping = realmPath + "/users/" + id + "/role-mappings/clients/" + clientId;
                return get(
                        token,
                        realmPath + "/clients/" + clientId + "/roles/" + input.role(),
                        Map.class)
                    .flatMap(role ->
                        get(token, mapping + "/composite", List.class)
                            .flatMap(before ->
                                writeAudit(
                                    token,
                                    key,
                                    id,
                                    input,
                                    "REQUESTED",
                                    roleNames(before).contains(input.role())))
                            .filter("REQUESTED"::equals)
                            .switchIfEmpty(
                                Mono.error(new ResponseStatusException(HttpStatus.CONFLICT)))
                            .then(prerequisite(token, id, input))
                            .then(
                                send(
                                    token,
                                    input.granted() ? HttpMethod.POST : HttpMethod.DELETE,
                                    mapping,
                                    List.of(role)))
                            .then(view(token, id, user))
                            .flatMap(result -> {
                              if (!(result.get("roles") instanceof List<?> actual)
                                  || actual.contains(input.role()) != input.granted())
                                return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT));
                              return writeAudit(token, key, id, input, "VERIFIED", input.granted())
                                  .thenReturn(result);
                            })
                            .onErrorResume(error ->
                                writeAudit(token, key, id, input, "CHECK_REQUIRED", null)
                                    .onErrorResume(auditError -> Mono.empty())
                                    .then(Mono.error(error))));
              });
        });
  }

  private Mono<Void> liveOperator(String token, Map<String, Object> actor) {
    return clientId(token, "bandup-admin")
        .flatMap(client ->
            get(
                token,
                realmPath
                    + "/users/"
                    + UUID.fromString(actor.get("sub").toString())
                    + "/role-mappings/clients/"
                    + client
                    + "/composite",
                List.class))
        .flatMap(roles -> {
          for (Object entry : roles)
            if (entry instanceof Map<?, ?> role && "SECURITY_ADMIN".equals(role.get("name")))
              return Mono.empty();
          return Mono.error(denied());
        });
  }

  private Mono<Void> prerequisite(String token, UUID id, Change input) {
    // Revoking the client grant is sufficient; leave unrelated realm assignments intact.
    String realmRole =
        switch (input.role()) {
          case "KNOWLEDGE_AUTHOR" -> "CONTENT_AUTHOR";
          case "KNOWLEDGE_REVIEWER" -> "CONTENT_REVIEWER";
          default -> "";
        };
    if (!input.granted() || realmRole.isEmpty()) return Mono.empty();
    return get(token, realmPath + "/roles/" + realmRole, Map.class)
        .flatMap(role ->
            send(
                token,
                HttpMethod.POST,
                realmPath + "/users/" + id + "/role-mappings/realm",
                List.of(role)));
  }

  private Mono<Map<String, Object>> view(String token, UUID id, Map<?, ?> user) {
    String mapping = realmPath + "/users/" + id + "/role-mappings";
    return Mono.zip(
            get(token, mapping, Map.class),
            get(token, mapping + "/realm/composite", List.class),
            effectiveClientRoles(token, mapping, "bandup-admin"),
            effectiveClientRoles(token, mapping, "bandup-content"))
        .map(all -> {
          var direct = new TreeSet<String>();
          if (all.getT1().get("clientMappings") instanceof Map<?, ?> clients)
            for (var entry : clients.entrySet())
              if (entry.getValue() instanceof Map<?, ?> client
                  && client.get("mappings") instanceof List<?> roles)
                for (var r : roles)
                  if (r instanceof Map<?, ?> role
                      && role.get("name") instanceof String name
                      && entry.getKey().equals(ROLES.get(name))) direct.add(name);
          var claims =
              Map.<String, Object>of(
                  "realm_access",
                  Map.of("roles", roleNames(all.getT2())),
                  "resource_access",
                  Map.of(
                      "bandup-admin",
                      Map.of("roles", roleNames(all.getT3())),
                      "bandup-content",
                      Map.of("roles", roleNames(all.getT4()))));
          return Map.<String, Object>of(
              "id",
              id.toString(),
              "email",
              Objects.toString(user.get("email"), ""),
              "enabled",
              Boolean.TRUE.equals(user.get("enabled")),
              "directRoles",
              List.copyOf(direct),
              "roles",
              AdminController.roles(claims).stream().filter(ROLES::containsKey).toList(),
              "availableRoles",
              List.of("ADMIN"));
        });
  }

  private Mono<List<?>> effectiveClientRoles(String token, String mapping, String client) {
    return clientId(token, client)
        .flatMap(id -> get(token, mapping + "/clients/" + id + "/composite", List.class))
        .map(rows -> (List<?>) rows);
  }

  private static List<String> roleNames(List<?> rows) {
    var names = new ArrayList<String>();
    for (Object row : rows)
      if (row instanceof Map<?, ?> role && role.get("name") instanceof String name) names.add(name);
    return names;
  }

  private Mono<String> clientId(String token, String name) {
    return get(token, realmPath + "/clients?clientId=" + name, List.class)
        .flatMap(rows -> {
          if (rows.size() != 1
              || !(rows.getFirst() instanceof Map<?, ?> client)
              || !name.equals(client.get("clientId"))) return Mono.error(unavailable());
          return Mono.just(client.get("id").toString());
        });
  }

  private Mono<String> writeAudit(
      String token, UUID key, UUID target, Change input, String phase, Boolean observedGranted) {
    var body =
        new LinkedHashMap<String, Object>(
            Map.of(
                "requestId",
                key,
                "target",
                target,
                "role",
                input.role(),
                "granted",
                input.granted(),
                "reason",
                input.reason(),
                "phase",
                phase));
    if (observedGranted != null) body.put("observedGranted", observedGranted);
    return audit
        .post()
        .uri("/api/v1/admin/identity-audit")
        .headers(h -> h.setBearerAuth(token))
        .bodyValue(body)
        .retrieve()
        .onStatus(HttpStatusCode::isError, response -> Mono.just(unavailable()))
        .bodyToMono(Map.class)
        .timeout(Duration.ofSeconds(4))
        .map(receipt -> Objects.toString(receipt.get("outcome"), ""));
  }

  private <T> Mono<T> get(String token, String path, Class<T> type) {
    return keycloak
        .get()
        .uri(java.net.URI.create(keycloakOrigin + path.substring(1)))
        .headers(h -> h.setBearerAuth(token))
        .retrieve()
        .onStatus(
            HttpStatusCode::isError,
            response -> Mono.just(response.statusCode().value() == 403 ? denied() : unavailable()))
        .bodyToMono(type)
        .timeout(Duration.ofSeconds(4));
  }

  private Mono<Void> send(String token, HttpMethod method, String path, Object body) {
    return keycloak
        .method(method)
        .uri(path)
        .headers(h -> h.setBearerAuth(token))
        .bodyValue(body)
        .retrieve()
        .onStatus(
            HttpStatusCode::isError,
            response -> Mono.just(response.statusCode().value() == 403 ? denied() : unavailable()))
        .toBodilessEntity()
        .timeout(Duration.ofSeconds(4))
        .then();
  }

  private static ResponseStatusException denied() {
    return new ResponseStatusException(HttpStatus.FORBIDDEN);
  }

  private static ResponseStatusException unavailable() {
    return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
  }
}
