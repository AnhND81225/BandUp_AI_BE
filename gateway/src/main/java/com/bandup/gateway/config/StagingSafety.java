package com.bandup.gateway.config;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile({"staging", "prod"})
class StagingSafety {
  StagingSafety(
      @Value("${bandup.public-origin}") String origin,
      @Value("${bandup.security.issuer}") String issuer,
      @Value("${server.reactive.session.cookie.secure}") boolean secure) {
    if (!secure
        || !"https".equals(URI.create(origin).getScheme())
        || !"https".equals(URI.create(issuer).getScheme()))
      throw new IllegalStateException(
          "Staging/prod requires HTTPS public origin and issuer plus secure session cookies");
  }
}
