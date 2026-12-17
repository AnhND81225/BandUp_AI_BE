package com.bandup.gateway.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.web.DefaultReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.server.*;
import org.springframework.security.oauth2.core.*;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Configuration
public class OidcConfig {
  @Bean
  ServerOAuth2AuthorizedClientRepository authorizedClients() {
    return new WebSessionServerOAuth2AuthorizedClientRepository();
  }

  @Bean
  ReactiveOAuth2AuthorizedClientManager clientManager(
      ReactiveClientRegistrationRepository registrations,
      ServerOAuth2AuthorizedClientRepository clients) {
    var manager = new DefaultReactiveOAuth2AuthorizedClientManager(registrations, clients);
    manager.setAuthorizedClientProvider(
        ReactiveOAuth2AuthorizedClientProviderBuilder.builder()
            .authorizationCode()
            .refreshToken(config -> config.clockSkew(java.time.Duration.ofSeconds(5)))
            .build());
    return oncePerExchange(manager);
  }

  // Introspection and TokenRelay must use the same authorization, even at the expiry boundary.
  static ReactiveOAuth2AuthorizedClientManager oncePerExchange(
      ReactiveOAuth2AuthorizedClientManager delegate) {
    return request -> {
      ServerWebExchange exchange = request.getAttribute(ServerWebExchange.class.getName());
      if (exchange == null || request.getAuthorizedClient() != null)
        return delegate.authorize(request);
      String key =
          OidcConfig.class.getName()
              + "."
              + request.getClientRegistrationId()
              + ":"
              + request.getPrincipal().getName();
      synchronized (exchange.getAttributes()) {
        Mono<OAuth2AuthorizedClient> cached = exchange.getAttribute(key);
        if (cached != null) return cached;
        var authorization = delegate.authorize(request).cache();
        exchange.getAttributes().put(key, authorization);
        return authorization;
      }
    };
  }

  @Bean
  ReactiveClientRegistrationRepository registrations(
      @Value("${bandup.security.issuer}") String issuer,
      @Value("${OIDC_INTERNAL_BASE}") String internal,
      @Value("${BFF_CLIENT_SECRET}") String secret,
      @Value("${bandup.public-origin}") String origin) {
    // Explicit backchannel URLs keep public issuer validation without container-local discovery.
    return new InMemoryReactiveClientRegistrationRepository(
        ClientRegistration.withRegistrationId("bandup")
            .clientId("bandup-bff")
            .clientSecret(secret)
            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri(origin + "/login/oauth2/code/bandup")
            .scope("openid", "profile", "email")
            .issuerUri(issuer)
            .authorizationUri(issuer + "/protocol/openid-connect/auth")
            .tokenUri(internal + "/protocol/openid-connect/token")
            .jwkSetUri(internal + "/protocol/openid-connect/certs")
            .userInfoUri(internal + "/protocol/openid-connect/userinfo")
            .userNameAttributeName("sub")
            .providerConfigurationMetadata(
                java.util.Map.of(
                    "end_session_endpoint", issuer + "/protocol/openid-connect/logout"))
            .clientName("BandUp")
            .build());
  }
}
