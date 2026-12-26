package com.bandup.content.security;

import com.bandup.content.web.ProblemHandler;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  @Bean
  JwtDecoder decoder(
      @Value("${bandup.security.jwk-set-uri}") String jwks,
      @Value("${bandup.security.issuer}") String issuer) {
    var decoder = NimbusJwtDecoder.withJwkSetUri(jwks).build();
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer),
            jwt ->
                jwt.getSubject() != null
                        && !jwt.getSubject().isBlank()
                        && jwt.getAudience().contains("bandup-content")
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
    return decoder;
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http, ProblemHandler problems) throws Exception {
    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(jwt -> {
      var grants = new ArrayList<org.springframework.security.core.GrantedAuthority>();
      if (jwt.getClaim("realm_access") instanceof Map<?, ?> realm
          && realm.get("roles") instanceof Collection<?> roles)
        roles.stream()
            .filter(
                r -> Set.of("LEARNER", "CONTENT_AUTHOR", "CONTENT_REVIEWER", "ADMIN").contains(r))
            .forEach(r -> grants.add(new SimpleGrantedAuthority("ROLE_" + r)));
      if (jwt.getClaim("resource_access") instanceof Map<?, ?> resources
          && resources.get("bandup-content") instanceof Map<?, ?> resource
          && resource.get("roles") instanceof Collection<?> roles)
        roles.stream()
            .filter(r ->
                Set.of(
                        "KNOWLEDGE_AUTHOR",
                        "KNOWLEDGE_REVIEWER",
                        "KNOWLEDGE_PUBLISHER",
                        "RETRIEVE",
                        "RETRIEVAL_VERIFY",
                        "PLAN_READ",
                        "PRIVACY_EXPORT",
                        "GRADE_BANK")
                    .contains(r))
            .forEach(r -> grants.add(new SimpleGrantedAuthority("PERM_" + r)));
      if (jwt.getClaim("resource_access") instanceof Map<?, ?> resources
          && resources.get("bandup-admin") instanceof Map<?, ?> admin
          && admin.get("roles") instanceof Collection<?> roles) {
        roles.stream()
            .filter(
                r -> Set.of("ADMIN", "AI_VIEWER", "AI_OPERATOR", "AI_BUDGET_MANAGER").contains(r))
            .forEach(r -> grants.add(new SimpleGrantedAuthority("PERM_" + r)));
      }
      return grants;
    });
    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a ->
            a.requestMatchers("/actuator/prometheus")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        context.getRequest().getLocalPort() == 9090))
                .requestMatchers("/internal/content/privacy/export")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_PRIVACY_EXPORT"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "profile-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers(
                    "/actuator/health/liveness", "/actuator/health/readiness", "/readyz", "/livez")
                .permitAll()
                .requestMatchers("/internal/content/bank/*/key")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_GRADE_BANK"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "assessment-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers(
                    "/internal/content/plan-bank", "/internal/content/reading-availability")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_PLAN_READ"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "profile-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers(
                    "/internal/content/retrieval/verify",
                    "/internal/content/retrieval/verify-batch")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_RETRIEVAL_VERIFY"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "ai-tutor-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/internal/content/retrieval", "/internal/content/items/*")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_RETRIEVE"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "ai-tutor-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/api/v1/admin/content/practice/**")
                .hasAuthority("PERM_ADMIN")
                .requestMatchers(
                    org.springframework.http.HttpMethod.GET,
                    "/api/v1/admin/content/rag/reports/*",
                    "/api/v1/admin/content/rag/reports/*/export")
                .authenticated()
                .requestMatchers("/api/v1/admin/content/rag/metrics")
                .hasAnyAuthority(
                    "PERM_KNOWLEDGE_PUBLISHER",
                    "PERM_AI_VIEWER",
                    "PERM_AI_OPERATOR",
                    "PERM_AI_BUDGET_MANAGER")
                .requestMatchers(
                    "/api/v1/admin/content/knowledge/ingestion-jobs",
                    "/api/v1/admin/content/knowledge/ingestion-jobs/*/retry")
                .hasAnyAuthority("PERM_KNOWLEDGE_PUBLISHER", "PERM_AI_OPERATOR")
                .requestMatchers("/api/v1/content/**")
                .hasAnyRole("LEARNER", "CONTENT_AUTHOR", "CONTENT_REVIEWER", "ADMIN")
                .requestMatchers(
                    org.springframework.http.HttpMethod.POST,
                    "/api/v1/admin/content/exams/review",
                    "/api/v1/admin/content/items/*/versions/*/review",
                    "/api/v1/admin/content/knowledge/documents/*/versions/*/review",
                    "/api/v1/admin/content/knowledge/sources/*/review",
                    "/api/v1/admin/content/rag/cases/*/review",
                    "/api/v1/admin/content/rag/reports/*/results/*/review",
                    "/api/v1/admin/content/rag/reports/*/review")
                .hasAuthority("PERM_KNOWLEDGE_REVIEWER")
                .requestMatchers(
                    org.springframework.http.HttpMethod.POST,
                    "/api/v1/admin/content/exams/*/publish",
                    "/api/v1/admin/content/exams/*/retire",
                    "/api/v1/admin/content/items/*/versions/*/publish",
                    "/api/v1/admin/content/items/*/versions/*/retire",
                    "/api/v1/admin/content/knowledge/documents/*/versions/*/index",
                    "/api/v1/admin/content/knowledge/uploads",
                    "/api/v1/admin/content/knowledge/documents/*/versions/*/publish",
                    "/api/v1/admin/content/knowledge/sources/*/revoke",
                    "/api/v1/admin/content/knowledge/documents/*/versions/*/reindex",
                    "/api/v1/admin/content/rag/preview",
                    "/api/v1/admin/content/rag/indexes/**",
                    "/api/v1/admin/content/rag/policies/**",
                    "/api/v1/admin/content/rag/reports",
                    "/api/v1/admin/content/rag/gates/**")
                .hasAuthority("PERM_KNOWLEDGE_PUBLISHER")
                .requestMatchers(
                    org.springframework.http.HttpMethod.POST, "/api/v1/admin/content/**")
                .hasAuthority("PERM_KNOWLEDGE_AUTHOR")
                .requestMatchers("/api/v1/admin/content/**")
                .hasAnyAuthority(
                    "PERM_KNOWLEDGE_AUTHOR", "PERM_KNOWLEDGE_REVIEWER", "PERM_KNOWLEDGE_PUBLISHER")
                .anyRequest()
                .denyAll())
        .oauth2ResourceServer(o ->
            o.jwt(j -> j.jwtAuthenticationConverter(converter))
                .authenticationEntryPoint((req, res, ex) -> problems.security(req, res, 401))
                .accessDeniedHandler((req, res, ex) -> problems.security(req, res, 403)))
        .build();
  }
}
