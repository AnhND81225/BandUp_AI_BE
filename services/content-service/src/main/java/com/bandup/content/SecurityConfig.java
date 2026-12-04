package com.bandup.content;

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
class SecurityConfig {
    @Bean JwtDecoder decoder(@Value("${bandup.security.jwk-set-uri}") String jwks, @Value("${bandup.security.issuer}") String issuer) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(jwks).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), jwt ->
            jwt.getSubject()!=null && !jwt.getSubject().isBlank() && jwt.getAudience().contains("bandup-content")
            ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        return decoder;
    }
    @Bean SecurityFilterChain security(HttpSecurity http, ProblemHandler problems) throws Exception {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            var grants = new ArrayList<org.springframework.security.core.GrantedAuthority>();
            if (jwt.getClaim("realm_access") instanceof Map<?,?> realm && realm.get("roles") instanceof Collection<?> roles)
                roles.stream().filter(r -> Set.of("LEARNER","CONTENT_AUTHOR","CONTENT_REVIEWER","ADMIN").contains(r))
                    .forEach(r -> grants.add(new SimpleGrantedAuthority("ROLE_"+r)));
            if (jwt.getClaim("resource_access") instanceof Map<?,?> resources
                && resources.get("bandup-content") instanceof Map<?,?> resource && resource.get("roles") instanceof Collection<?> roles)
                roles.stream().filter(r -> Set.of("KNOWLEDGE_AUTHOR","KNOWLEDGE_REVIEWER","KNOWLEDGE_PUBLISHER").contains(r))
                    .forEach(r -> grants.add(new SimpleGrantedAuthority("PERM_"+r)));
            return grants;
        });
        return http.csrf(c -> c.disable()).sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.requestMatchers("/actuator/health/liveness","/actuator/health/readiness").permitAll()
                .requestMatchers("/api/v1/content/**").hasAnyRole("LEARNER","CONTENT_AUTHOR","CONTENT_REVIEWER","ADMIN")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/v1/admin/content/items/*/versions/*/review","/api/v1/admin/content/knowledge/documents/*/versions/*/review","/api/v1/admin/content/knowledge/sources/*/review").hasAuthority("PERM_KNOWLEDGE_REVIEWER")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/v1/admin/content/items/*/versions/*/publish","/api/v1/admin/content/items/*/versions/*/retire").hasAuthority("PERM_KNOWLEDGE_PUBLISHER")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/v1/admin/content/**").hasAuthority("PERM_KNOWLEDGE_AUTHOR")
                .requestMatchers("/api/v1/admin/content/**").hasAnyAuthority("PERM_KNOWLEDGE_AUTHOR","PERM_KNOWLEDGE_REVIEWER","PERM_KNOWLEDGE_PUBLISHER").anyRequest().denyAll())
            .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter))
                .authenticationEntryPoint((req,res,ex)->problems.security(req,res,401))
                .accessDeniedHandler((req,res,ex)->problems.security(req,res,403))).build();
    }
}
