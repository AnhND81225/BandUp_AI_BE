package com.bandup.profile;

import java.util.List;
import java.util.Map;
import java.util.Collection;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.http.SessionCreationPolicy;

@Configuration
@org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
@EnableMethodSecurity
class SecurityConfig {
    @Bean
    JwtDecoder jwtDecoder(@Value("${bandup.security.jwk-set-uri}") String jwks,
                          @Value("${bandup.security.issuer}") String issuer) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(jwks).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), jwt ->
            jwt.getSubject()!=null && !jwt.getSubject().isBlank() && jwt.getAudience().contains("bandup-api") ? OAuth2TokenValidatorResult.success() :
                OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        return decoder;
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Map<String, Object> realm = jwt.getClaimAsMap("realm_access");
            Object value = realm == null ? null : realm.get("roles");
            if (!(value instanceof Collection<?> roles)) return List.of();
            return roles.stream().filter(r -> List.of("LEARNER", "ADMIN", "CONTENT_AUTHOR", "CONTENT_REVIEWER").contains(r))
                .<org.springframework.security.core.GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList();
        });
        // Only bearer-authenticated internal services are stateless; browser CSRF is enforced at BFF.
        return http.csrf(c -> c.disable()).sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                .requestMatchers("/api/v1/profile/**").hasRole("LEARNER").anyRequest().denyAll())
            .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter))
                .authenticationEntryPoint((req, res, ex) -> { res.setStatus(401); res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE); res.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Invalid access token\",\"status\":401}"); })
                .accessDeniedHandler((req, res, ex) -> { res.setStatus(403); res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE); res.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Access denied\",\"status\":403}"); })).build();
    }
}
