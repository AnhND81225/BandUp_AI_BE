package com.bandup.gateway.security;

import com.bandup.gateway.web.ProblemHandler;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.client.oidc.web.server.logout.OidcClientInitiatedServerLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.server.DefaultServerOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.csrf.CookieServerCsrfTokenRepository;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

@Configuration
@org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity
public class SecurityConfig {
  @Bean
  ReactiveJwtDecoder jwtDecoder(
      @Value("${bandup.security.jwk-set-uri}") String jwks,
      @Value("${bandup.security.issuer}") String issuer,
      @Value("${bandup.security.audience}") String audience) {
    var decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwks).build();
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer),
            jwt ->
                jwt.getSubject() != null
                        && !jwt.getSubject().isBlank()
                        && jwt.getAudience().contains(audience)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
    return decoder;
  }

  @Bean
  SecurityWebFilterChain security(
      ServerHttpSecurity http,
      ReactiveClientRegistrationRepository registrations,
      ProblemHandler problems,
      @Value("${bandup.public-origin}") String origin,
      @Value("${bandup.security.issuer}") String issuer,
      AbuseGuard abuse) {
    var logout = new OidcClientInitiatedServerLogoutSuccessHandler(registrations);
    logout.setPostLogoutRedirectUri(origin);
    var cors = new CorsConfiguration();
    cors.setAllowedOrigins(List.of(origin));
    cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    cors.setAllowedHeaders(
        List.of(
            "Content-Type", "Authorization", "X-XSRF-TOKEN", "Idempotency-Key", "X-Request-Id"));
    cors.setAllowCredentials(true);
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", cors);
    var resolver = new DefaultServerOAuth2AuthorizationRequestResolver(registrations);
    resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
    var passwordResolver = new DefaultServerOAuth2AuthorizationRequestResolver(registrations);
    passwordResolver.setAuthorizationRequestCustomizer(request -> {
      OAuth2AuthorizationRequestCustomizers.withPkce().accept(request);
      request.additionalParameters(parameters -> parameters.put("kc_action", "UPDATE_PASSWORD"));
    });
    var privacyResolver = new DefaultServerOAuth2AuthorizationRequestResolver(registrations);
    privacyResolver.setAuthorizationRequestCustomizer(request -> {
      OAuth2AuthorizationRequestCustomizers.withPkce().accept(request);
      request.additionalParameters(parameters -> {
        parameters.put("prompt", "login");
        parameters.put("max_age", "0");
      });
    });
    var accessResolver = new DefaultServerOAuth2AuthorizationRequestResolver(registrations);
    accessResolver.setAuthorizationRequestCustomizer(request -> {
      OAuth2AuthorizationRequestCustomizers.withPkce().accept(request);
      request.scope("openid", "profile", "email", "kc-admin-api");
      request.additionalParameters(parameters -> {
        parameters.put("prompt", "login");
        parameters.put("max_age", "0");
      });
    });
    var registrationResolver = new DefaultServerOAuth2AuthorizationRequestResolver(registrations);
    registrationResolver.setAuthorizationRequestCustomizer(request -> {
      OAuth2AuthorizationRequestCustomizers.withPkce().accept(request);
      request.authorizationUri(issuer + "/protocol/openid-connect/registrations");
    });
    var actions =
        new org.springframework.security.oauth2.client.web.server
            .ServerOAuth2AuthorizationRequestResolver() {
          private boolean password(org.springframework.web.server.ServerWebExchange exchange) {
            return "password".equals(exchange.getRequest().getQueryParams().getFirst("action"));
          }

          public reactor.core.publisher.Mono<
                  org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest>
              resolve(org.springframework.web.server.ServerWebExchange exchange) {
            String action = exchange.getRequest().getQueryParams().getFirst("action");
            return ("register".equals(action)
                    ? registrationResolver
                    : "access".equals(action)
                        ? accessResolver
                        : "privacy".equals(action)
                            ? privacyResolver
                            : password(exchange) ? passwordResolver : resolver)
                .resolve(exchange);
          }

          public reactor.core.publisher.Mono<
                  org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest>
              resolve(
                  org.springframework.web.server.ServerWebExchange exchange, String registration) {
            String action = exchange.getRequest().getQueryParams().getFirst("action");
            return ("register".equals(action)
                    ? registrationResolver
                    : "access".equals(action)
                        ? accessResolver
                        : "privacy".equals(action)
                            ? privacyResolver
                            : password(exchange) ? passwordResolver : resolver)
                .resolve(exchange, registration);
          }
        };
    return http.addFilterAfter(
            abuse::filter,
            org.springframework.security.config.web.server.SecurityWebFiltersOrder.AUTHORIZATION)
        .cors(c -> c.configurationSource(source))
        .csrf(c ->
            c.csrfTokenRepository(CookieServerCsrfTokenRepository.withHttpOnlyFalse())
                .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler()))
        .authorizeExchange(a ->
            a.pathMatchers("/actuator/prometheus")
                .access((auth, context) ->
                    reactor.core.publisher.Mono.just(
                        new org.springframework.security.authorization.AuthorizationDecision(
                            context.getExchange().getRequest().getLocalAddress() != null
                                && context.getExchange().getRequest().getLocalAddress().getPort()
                                    == 9090)))
                .pathMatchers(
                    "/actuator/health/liveness",
                    "/actuator/health/readiness",
                    "/readyz",
                    "/livez",
                    "/api/v1/auth/session",
                    "/api/v1/auth/csrf",
                    "/oauth2/**",
                    "/login/**")
                .permitAll()
                .pathMatchers("/internal/**", "/actuator/**")
                .denyAll()
                .pathMatchers(
                    org.springframework.http.HttpMethod.GET, "/api/v1/admin/me/permissions")
                .authenticated()
                .pathMatchers(
                    org.springframework.http.HttpMethod.GET, "/api/v1/admin/identity/users")
                .authenticated()
                .pathMatchers(
                    org.springframework.http.HttpMethod.POST,
                    "/api/v1/admin/identity/users/*/roles")
                .authenticated()
                .pathMatchers(
                    "/api/v1/ai/**",
                    "/api/v1/assessments/**",
                    "/api/v1/admin/ai/usage/rag",
                    "/api/v1/admin/ai/usage/summary",
                    "/api/v1/admin/ai/usage/timeseries",
                    "/api/v1/admin/ai/usage/calls",
                    "/api/v1/admin/ai/jobs",
                    "/api/v1/admin/ai/jobs/*",
                    "/api/v1/admin/ai/jobs/*/retry",
                    "/api/v1/admin/ai/jobs/*/cancel",
                    "/api/v1/admin/ai/quotas",
                    "/api/v1/admin/ai/quotas/*",
                    "/api/v1/admin/ai/emergency-pause",
                    "/api/v1/admin/ai/emergency-resume",
                    "/api/v1/admin/ai/rate-cards",
                    "/api/v1/admin/ai/reservations",
                    "/api/v1/admin/ai/reservations/*/reconcile",
                    "/api/v1/admin/ai/reservations/*/reconcile-audio",
                    "/api/v1/admin/assessment/jobs",
                    "/api/v1/admin/assessment/jobs/*/retry",
                    "/api/v1/admin/assessment/jobs/*/cancel",
                    "/api/v1/admin/audit-events",
                    "/api/v1/admin/incidents",
                    "/api/v1/admin/privacy/requests",
                    "/api/v1/admin/privacy/requests/*/approve",
                    "/api/v1/admin/incidents/*/acknowledge",
                    "/api/v1/admin/incidents/*/resolve",
                    "/api/v1/profile/**",
                    "/api/v1/practice/**",
                    "/api/v1/content/**",
                    "/api/v1/admin/content/**")
                .authenticated()
                .anyExchange()
                .denyAll())
        .exceptionHandling(e ->
            e.authenticationEntryPoint((exchange, error) -> problems.respond(exchange, 401))
                .accessDeniedHandler((exchange, error) -> problems.respond(exchange, 403)))
        .oauth2Login(o -> o.authorizationRequestResolver(actions))
        .oauth2ResourceServer(o ->
            o.jwt(Customizer.withDefaults())
                .authenticationEntryPoint((exchange, error) -> problems.respond(exchange, 401)))
        .logout(l -> l.logoutUrl("/api/v1/auth/logout").logoutSuccessHandler(logout))
        .build();
  }
}
