package com.bandup.profile;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
@EnableMethodSecurity
class SecurityConfig {
  @Bean
  JwtDecoder jwtDecoder(
      @Value("${bandup.security.jwk-set-uri}") String jwks,
      @Value("${bandup.security.issuer}") String issuer) {
    var decoder = NimbusJwtDecoder.withJwkSetUri(jwks).build();
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer),
            jwt ->
                jwt.getSubject() != null
                        && !jwt.getSubject().isBlank()
                        && (jwt.getAudience().contains("bandup-api")
                            || jwt.getAudience().contains("bandup-profile"))
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
    return decoder;
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http, ProblemHandler problems) throws Exception {
    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(jwt -> {
      var grants = new java.util.ArrayList<org.springframework.security.core.GrantedAuthority>();
      if (jwt.getAudience().contains("bandup-api")
          && jwt.getClaim("realm_access") instanceof Map<?, ?> realm
          && realm.get("roles") instanceof Collection<?> roles
          && roles.contains("LEARNER")) grants.add(new SimpleGrantedAuthority("ROLE_LEARNER"));
      if (jwt.getAudience().contains("bandup-profile")
          && jwt.getClaim("resource_access") instanceof Map<?, ?> resources
          && resources.get("bandup-profile") instanceof Map<?, ?> resource
          && resource.get("roles") instanceof Collection<?> roles)
        for (Object role : roles)
          if (List.of("LEARNER_CONTEXT", "PROJECTION_STATUS").contains(role))
            grants.add(new SimpleGrantedAuthority("PERM_" + role));
      return grants;
    });
    // Only bearer-authenticated internal services are stateless; browser CSRF is enforced at BFF.
    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a ->
            a.requestMatchers("/actuator/health/liveness", "/actuator/health/readiness")
                .permitAll()
                .requestMatchers("/internal/profile/learner-context")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_LEARNER_CONTEXT"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "ai-tutor-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/internal/profile/projection-status")
                .access((auth, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        auth.get().getAuthorities().stream()
                                .anyMatch(g -> g.getAuthority().equals("PERM_PROJECTION_STATUS"))
                            && auth.get().getPrincipal() instanceof Jwt j
                            && "assessment-worker".equals(j.getClaimAsString("azp"))))
                .requestMatchers("/api/v1/profile/**")
                .hasRole("LEARNER")
                .anyRequest()
                .denyAll())
        .oauth2ResourceServer(o ->
            o.jwt(j -> j.jwtAuthenticationConverter(converter))
                .authenticationEntryPoint((req, res, ex) -> problems.security(req, res, 401))
                .accessDeniedHandler((req, res, ex) -> problems.security(req, res, 403)))
        .build();
  }
}
