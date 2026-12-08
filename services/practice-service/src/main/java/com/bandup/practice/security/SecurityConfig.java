package com.bandup.practice.security;

import com.bandup.practice.web.ProblemHandler;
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
                        && jwt.getAudience().contains("bandup-practice")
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
          && realm.get("roles") instanceof Collection<?> roles
          && roles.contains("LEARNER")) grants.add(new SimpleGrantedAuthority("ROLE_LEARNER"));
      if (jwt.getClaim("resource_access") instanceof Map<?, ?> resources
          && resources.get("bandup-practice") instanceof Map<?, ?> resource
          && resource.get("roles") instanceof Collection<?> roles
          && roles.contains("READ_SUBMISSION")
          && Set.of("assessment-worker", "ai-tutor-worker").contains(jwt.getClaimAsString("azp")))
        grants.add(new SimpleGrantedAuthority("PERM_READ_SUBMISSION"));
      if (jwt.getClaim("resource_access") instanceof Map<?, ?> resources
          && resources.get("bandup-practice") instanceof Map<?, ?> resource
          && resource.get("roles") instanceof Collection<?> roles
          && "profile-worker".equals(jwt.getClaimAsString("azp"))) {
        for (String role : List.of("READ_RELATIONSHIP", "READ_CORRECTION", "PRIVACY_EXPORT"))
          if (roles.contains(role)) grants.add(new SimpleGrantedAuthority("PERM_" + role));
      }
      if ("ai-tutor-worker".equals(jwt.getClaimAsString("azp"))
          && jwt.getClaim("resource_access") instanceof Map<?, ?> resources
          && resources.get("bandup-practice") instanceof Map<?, ?> resource
          && resource.get("roles") instanceof Collection<?> roles
          && roles.contains("MEDIA_READ"))
        grants.add(new SimpleGrantedAuthority("PERM_MEDIA_READ"));
      return grants;
    });
    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a ->
            a.requestMatchers("/actuator/prometheus")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        context.getRequest().getLocalPort() == 9090))
                .requestMatchers("/internal/practice/privacy/export")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_PRIVACY_EXPORT"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "profile-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers(
                    "/actuator/health/liveness", "/actuator/health/readiness", "/readyz", "/livez")
                .permitAll()
                .requestMatchers("/internal/practice/relationships/*")
                .hasAuthority("PERM_READ_RELATIONSHIP")
                .requestMatchers("/internal/practice/corrections/*")
                .hasAuthority("PERM_READ_CORRECTION")
                .requestMatchers(
                    "/internal/practice/media/**", "/internal/practice/voice-snapshots/*")
                .hasAuthority("PERM_MEDIA_READ")
                .requestMatchers("/internal/practice/attempts/*")
                .hasAuthority("PERM_READ_SUBMISSION")
                .requestMatchers("/api/v1/practice/**")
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
