package com.bandup.aitutor.security;

import com.bandup.aitutor.web.ProblemHandler;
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
    var d = NimbusJwtDecoder.withJwkSetUri(jwks).build();
    d.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer),
            j ->
                j.getSubject() != null
                        && !j.getSubject().isBlank()
                        && j.getAudience().contains("bandup-ai-tutor")
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
    return d;
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http, ProblemHandler problems) throws Exception {
    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(jwt -> {
      var out = new ArrayList<org.springframework.security.core.GrantedAuthority>();
      if (jwt.getClaim("realm_access") instanceof Map<?, ?> r
          && r.get("roles") instanceof Collection<?> roles
          && roles.contains("LEARNER")) out.add(new SimpleGrantedAuthority("ROLE_LEARNER"));
      if (jwt.getClaim("resource_access") instanceof Map<?, ?> resources) {
        for (String client : List.of("bandup-ai-tutor", "bandup-admin"))
          if (resources.get(client) instanceof Map<?, ?> r
              && r.get("roles") instanceof Collection<?> roles)
            for (Object role : roles)
              if (Set.of(
                      "EVALUATE",
                      "PRIVACY_EXPORT",
                      "CONTEXT_VERIFY",
                      "INCIDENT_WRITE",
                      "EMBED_INGEST",
                      "KNOWLEDGE_GENERATE",
                      "AI_VIEWER",
                      "AI_OPERATOR",
                      "AI_BUDGET_MANAGER",
                      "SECURITY_ADMIN")
                  .contains(role)) out.add(new SimpleGrantedAuthority("PERM_" + role));
      }
      return out;
    });
    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a ->
            a.requestMatchers("/actuator/prometheus")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        context.getRequest().getLocalPort() == 9090))
                .requestMatchers("/internal/ai/privacy/export")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_PRIVACY_EXPORT"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "profile-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers(
                    "/actuator/health/liveness", "/actuator/health/readiness", "/readyz", "/livez")
                .permitAll()
                .requestMatchers("/internal/ai/incidents")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_INCIDENT_WRITE"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "ops-monitor".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/internal/ai/jobs/*/context-binding")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_CONTEXT_VERIFY"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "profile-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers(
                    "/internal/ai/knowledge-generations", "/internal/ai/rag-evaluations")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_KNOWLEDGE_GENERATE"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "content-indexer".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/internal/ai/embeddings")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_EMBED_INGEST"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "content-indexer".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/internal/ai/**")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_EVALUATE"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "assessment-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/api/v1/admin/**")
                .hasAnyAuthority(
                    "PERM_AI_VIEWER",
                    "PERM_AI_OPERATOR",
                    "PERM_AI_BUDGET_MANAGER",
                    "PERM_SECURITY_ADMIN")
                .requestMatchers("/api/v1/assessments/**", "/api/v1/ai/**")
                .hasRole("LEARNER")
                .anyRequest()
                .denyAll())
        .oauth2ResourceServer(o ->
            o.jwt(j -> j.jwtAuthenticationConverter(converter))
                .authenticationEntryPoint((req, res, e) -> problems.security(req, res, 401))
                .accessDeniedHandler((req, res, e) -> problems.security(req, res, 403)))
        .build();
  }
}
