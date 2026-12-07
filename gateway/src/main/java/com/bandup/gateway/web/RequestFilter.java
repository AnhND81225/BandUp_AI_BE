package com.bandup.gateway.web;

import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.server.WebFilter;

@Configuration
public class RequestFilter {
  @Bean
  @org.springframework.core.annotation.Order(-200)
  WebFilter requestId() {
    return (exchange, chain) -> {
      // ponytail: generate IDs at the boundary instead of accepting arbitrary log input.
      String id = UUID.randomUUID().toString();
      exchange.getResponse().getHeaders().set("X-Request-Id", id);
      return chain.filter(
          exchange
              .mutate()
              .request(r ->
                  r.headers(h -> {
                    h.set("X-Request-Id", id);
                    h.remove("X-User-Id");
                    h.remove("X-Owner-Id");
                    h.remove("X-Roles");
                  }))
              .build());
    };
  }
}
