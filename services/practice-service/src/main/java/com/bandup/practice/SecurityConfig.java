package com.bandup.practice;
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
@Configuration @EnableMethodSecurity
class SecurityConfig {
    @Bean JwtDecoder decoder(@Value("${bandup.security.jwk-set-uri}") String jwks,@Value("${bandup.security.issuer}") String issuer){
        var decoder=NimbusJwtDecoder.withJwkSetUri(jwks).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),jwt->
            jwt.getSubject()!=null&&!jwt.getSubject().isBlank()&&jwt.getAudience().contains("bandup-practice")?OAuth2TokenValidatorResult.success():OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));return decoder;
    }
    @Bean SecurityFilterChain security(HttpSecurity http,ProblemHandler problems) throws Exception {
        var converter=new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt->jwt.getClaim("realm_access") instanceof Map<?,?> realm&&realm.get("roles") instanceof Collection<?> roles&&roles.contains("LEARNER")?List.of(new SimpleGrantedAuthority("ROLE_LEARNER")):List.of());
        return http.csrf(c->c.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a->a.requestMatchers("/actuator/health/liveness","/actuator/health/readiness").permitAll().requestMatchers("/api/v1/practice/**").hasRole("LEARNER").anyRequest().denyAll())
            .oauth2ResourceServer(o->o.jwt(j->j.jwtAuthenticationConverter(converter)).authenticationEntryPoint((req,res,e)->problems.security(req,res,401)).accessDeniedHandler((req,res,e)->problems.security(req,res,403))).build();
    }
}
