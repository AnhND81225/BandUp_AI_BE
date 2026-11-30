package com.bandup.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.*;

@WebFluxTest(properties={"bandup.public-origin=http://localhost:3000","bandup.security.issuer=https://identity.example/realms/bandup",
    "bandup.security.jwk-set-uri=https://identity.example/certs","bandup.security.audience=bandup-api",
    "OIDC_INTERNAL_BASE=https://identity.example/realms/bandup","BFF_CLIENT_SECRET=test-only-not-a-real-secret"})
@Import({SecurityConfig.class,OidcConfig.class,RequestFilter.class,ProblemHandler.class})
class GatewaySecurityTest {
    @Autowired WebTestClient client;
    @Autowired org.springframework.context.ApplicationContext context;
    @MockitoBean ReactiveJwtDecoder decoder;
    @org.junit.jupiter.api.BeforeEach void configureSecurityClient() {
        client = WebTestClient.bindToApplicationContext(context).apply(springSecurity()).configureClient().build();
    }
    @Test void sessionIsPublicButDomainAndInternalPathsAreProtected() {
        client.get().uri("/api/v1/auth/session").exchange().expectStatus().isOk().expectBody().jsonPath("$.authenticated").isEqualTo(false);
        client.get().uri("/api/v1/profile/me").exchange().expectStatus().isUnauthorized().expectHeader().exists("X-Request-Id")
            .expectBody().jsonPath("$.code").isEqualTo("AUTH_REQUIRED").jsonPath("$.action").isEqualTo("SIGN_IN")
            .jsonPath("$.traceId").isNotEmpty().jsonPath("$.retryable").isEqualTo(false);
        client.mutateWith(mockJwt()).get().uri("/internal/secrets").exchange().expectStatus().isForbidden();
        client.mutateWith(mockJwt()).get().uri("/actuator/env").exchange().expectStatus().isForbidden();
    }
    @Test void csrfProtectsBrowserMutationsAndLogout() {
        client.mutateWith(mockOidcLogin()).post().uri("/api/v1/auth/logout").exchange().expectStatus().isForbidden();
        client.get().uri("/api/v1/auth/csrf").exchange().expectStatus().isOk().expectBody().jsonPath("$.token").isNotEmpty();
    }
    @Test void loginRequiresPkceAndExactCallback() {
        client.get().uri("/oauth2/authorization/bandup").exchange().expectStatus().is3xxRedirection()
            .expectHeader().value("Location", location -> {
                org.assertj.core.api.Assertions.assertThat(location).contains("code_challenge=", "code_challenge_method=S256", "redirect_uri=http://localhost:3000/login/oauth2/code/bandup");
            });
    }
    @Test void passwordChangeUsesHostedRequiredActionWithPkceAndCorsRejectsOtherOrigin() {
        client.get().uri("/oauth2/authorization/bandup?action=password").exchange().expectStatus().is3xxRedirection()
            .expectHeader().value("Location", location -> org.assertj.core.api.Assertions.assertThat(location)
                .contains("kc_action=UPDATE_PASSWORD", "code_challenge_method=S256"));
        client.options().uri("/api/v1/profile/preferences").header("Origin", "https://evil.example")
            .header("Access-Control-Request-Method", "PATCH").exchange().expectStatus().isForbidden();
    }

}
