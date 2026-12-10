package com.bandup.gateway.auth;

import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.*;

import com.bandup.gateway.security.AbuseGuard;
import com.bandup.gateway.security.ActiveSessionFilter;
import com.bandup.gateway.security.OidcConfig;
import com.bandup.gateway.security.SecurityConfig;
import com.bandup.gateway.web.ProblemHandler;
import com.bandup.gateway.web.RequestFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

@WebFluxTest(
    properties = {
      "bandup.public-origin=http://localhost:3000",
      "bandup.security.issuer=https://identity.example/realms/bandup",
      "bandup.security.jwk-set-uri=https://identity.example/certs",
      "bandup.security.audience=bandup-api",
      "OIDC_INTERNAL_BASE=https://identity.example/realms/bandup",
      "BFF_CLIENT_SECRET=test-only-not-a-real-secret"
    })
@Import({SecurityConfig.class, OidcConfig.class, RequestFilter.class, ProblemHandler.class})
class GatewaySecurityTest {
  @Autowired WebTestClient client;
  @Autowired org.springframework.context.ApplicationContext context;
  @MockitoBean ReactiveJwtDecoder decoder;
  @MockitoBean AbuseGuard abuse;
  @MockitoBean ActiveSessionFilter identity;
  @MockitoBean IdentityAccess access;

  @org.junit.jupiter.api.BeforeEach
  void configureSecurityClient() {
    org.mockito.Mockito.when(
            abuse.filter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenAnswer(call ->
            ((org.springframework.web.server.WebFilterChain) call.getArgument(1))
                .filter(call.getArgument(0)));
    org.mockito.Mockito.when(identity.claims(org.mockito.ArgumentMatchers.any()))
        .thenAnswer(call ->
            ((org.springframework.web.server.ServerWebExchange) call.getArgument(0))
                .getPrincipal()
                .cast(
                    org.springframework.security.oauth2.server.resource.authentication
                        .JwtAuthenticationToken.class)
                .map(auth -> auth.getToken().getClaims()));
    client =
        WebTestClient.bindToApplicationContext(context)
            .apply(springSecurity())
            .configureClient()
            .build();
  }

  @Test
  void sessionIsPublicButDomainAndInternalPathsAreProtected() {
    client
        .get()
        .uri("/api/v1/auth/session")
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.authenticated")
        .isEqualTo(false);
    client
        .get()
        .uri("/api/v1/profile/me")
        .exchange()
        .expectStatus()
        .isUnauthorized()
        .expectHeader()
        .exists("X-Request-Id")
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("AUTH_REQUIRED")
        .jsonPath("$.action")
        .isEqualTo("SIGN_IN")
        .jsonPath("$.traceId")
        .isNotEmpty()
        .jsonPath("$.retryable")
        .isEqualTo(false);
    client
        .mutateWith(mockJwt())
        .get()
        .uri("/internal/secrets")
        .exchange()
        .expectStatus()
        .isForbidden();
    client.mutateWith(mockJwt()).get().uri("/actuator/env").exchange().expectStatus().isForbidden();
  }

  @Test
  void csrfProtectsBrowserMutationsAndLogout() {
    client
        .mutateWith(mockOidcLogin())
        .post()
        .uri("/api/v1/auth/logout")
        .exchange()
        .expectStatus()
        .isForbidden();
    client
        .get()
        .uri("/api/v1/auth/csrf")
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.token")
        .isNotEmpty();
  }

  @Test
  void loginRequiresPkceAndExactCallback() {
    client
        .get()
        .uri("/oauth2/authorization/bandup")
        .exchange()
        .expectStatus()
        .is3xxRedirection()
        .expectHeader()
        .value(
            "Location",
            location -> {
              org.assertj.core.api.Assertions.assertThat(location)
                  .contains(
                      "code_challenge=",
                      "code_challenge_method=S256",
                      "redirect_uri=http://localhost:3000/login/oauth2/code/bandup")
                  .doesNotContain("kc-admin-api");
            });
  }

  @Test
  void registrationAndAccessVerificationKeepNativePkce() {
    client
        .get()
        .uri("/oauth2/authorization/bandup?action=register")
        .exchange()
        .expectStatus()
        .is3xxRedirection()
        .expectHeader()
        .value(
            "Location",
            location ->
                org.assertj.core.api.Assertions.assertThat(location)
                    .contains(
                        "/protocol/openid-connect/registrations?", "code_challenge_method=S256"));
    client
        .get()
        .uri("/oauth2/authorization/bandup?action=access")
        .exchange()
        .expectStatus()
        .is3xxRedirection()
        .expectHeader()
        .value(
            "Location",
            location ->
                org.assertj.core.api.Assertions.assertThat(location)
                    .contains(
                        "prompt=login", "max_age=0", "code_challenge_method=S256", "kc-admin-api"));
  }

  @Test
  void identityManagementRejectsLearnersMissingCsrfAndPublicAudit() {
    client
        .get()
        .uri("/api/v1/admin/identity/users?email=synthetic@example.invalid")
        .exchange()
        .expectStatus()
        .isUnauthorized();
    client
        .mutateWith(mockJwt())
        .get()
        .uri("/api/v1/admin/identity/users?email=synthetic@example.invalid")
        .exchange()
        .expectStatus()
        .isForbidden();
    client
        .mutateWith(mockJwt())
        .post()
        .uri("/api/v1/admin/identity/users/00000000-0000-0000-0000-000000000001/roles")
        .bodyValue(
            java.util.Map.of(
                "role", "KNOWLEDGE_PUBLISHER", "granted", true, "reason", "Synthetic test"))
        .exchange()
        .expectStatus()
        .isForbidden();
    client
        .mutateWith(mockJwt())
        .post()
        .uri("/api/v1/admin/identity-audit")
        .exchange()
        .expectStatus()
        .isForbidden();
    org.mockito.Mockito.verifyNoInteractions(access);
  }

  @Test
  void passwordChangeUsesHostedRequiredActionWithPkceAndCorsRejectsOtherOrigin() {
    client
        .get()
        .uri("/oauth2/authorization/bandup?action=password")
        .exchange()
        .expectStatus()
        .is3xxRedirection()
        .expectHeader()
        .value(
            "Location",
            location ->
                org.assertj.core.api.Assertions.assertThat(location)
                    .contains("kc_action=UPDATE_PASSWORD", "code_challenge_method=S256"));
    client
        .options()
        .uri("/api/v1/profile/preferences")
        .header("Origin", "https://evil.example")
        .header("Access-Control-Request-Method", "PATCH")
        .exchange()
        .expectStatus()
        .isForbidden();
  }

  @Test
  void adminRequiresExplicitClientGrantsAndUnknownAdminRoutesRemainDenied() {
    client.get().uri("/api/v1/admin/me/permissions").exchange().expectStatus().isUnauthorized();
    for (String role : java.util.List.of("LEARNER", "ADMIN", "CONTENT_REVIEWER", "AI_VIEWER")) {
      client
          .mutateWith(
              mockJwt()
                  .jwt(jwt ->
                      jwt.claim(
                          "realm_access", java.util.Map.of("roles", java.util.List.of(role)))))
          .get()
          .uri("/api/v1/admin/me/permissions")
          .header("X-Role", "AI_VIEWER")
          .exchange()
          .expectStatus()
          .isForbidden();
    }
    for (String role : AdminController.GRANTS.keySet()) {
      var authorized =
          client.mutateWith(
              mockJwt()
                  .jwt(jwt ->
                      jwt.claim(
                          "resource_access",
                          java.util.Map.of(
                              "bandup-admin",
                              java.util.Map.of("roles", java.util.List.of(role, "UNKNOWN"))))));
      authorized
          .get()
          .uri("/api/v1/admin/me/permissions")
          .exchange()
          .expectStatus()
          .isOk()
          .expectHeader()
          .valueEquals("Cache-Control", "no-store")
          .expectBody()
          .jsonPath("$.roles.length()")
          .isEqualTo(1)
          .jsonPath("$.roles[0]")
          .isEqualTo(role)
          .jsonPath("$.permissions")
          .value(value ->
              org.assertj.core.api.Assertions.assertThat((java.util.List<?>) value)
                  .hasSize(AdminController.GRANTS.get(role).size()));
      authorized.get().uri("/api/v1/admin/ai/usage").exchange().expectStatus().isForbidden();
      authorized.post().uri("/internal/ai/embeddings").exchange().expectStatus().isForbidden();
    }
    org.junit.jupiter.api.Assertions.assertTrue(
        AdminController.roles(
                java.util.Map.of(
                    "resource_access",
                    java.util.Map.of(
                        "other-client", java.util.Map.of("roles", java.util.List.of("AI_VIEWER")))))
            .isEmpty());
  }

  @Test
  void privateAudioPutAllowsOnlyConfiguredOriginAndStillRequiresCsrf() {
    String path =
        "http://localhost:8080/api/v1/practice/media/00000000-0000-0000-0000-000000000001/content";
    client
        .options()
        .uri(path)
        .header("Origin", "http://localhost:3000")
        .header("Access-Control-Request-Method", "PUT")
        .header("Access-Control-Request-Headers", "Content-Type,X-XSRF-TOKEN")
        .exchange()
        .expectStatus()
        .isOk()
        .expectHeader()
        .valueEquals("Access-Control-Allow-Origin", "http://localhost:3000");
    client
        .options()
        .uri(path)
        .header("Origin", "https://evil.example")
        .header("Access-Control-Request-Method", "PUT")
        .exchange()
        .expectStatus()
        .isForbidden();
    client
        .mutateWith(mockJwt())
        .put()
        .uri(path)
        .header("Origin", "http://localhost:3000")
        .header("Content-Type", "audio/wav")
        .bodyValue(new byte[] {1, 2})
        .exchange()
        .expectStatus()
        .isForbidden();
  }
}
