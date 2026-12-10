package com.bandup.gateway.security;

import com.bandup.gateway.web.ProblemHandler;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/** Bounded per-subject app abuse cap, separate from paid AI quotas. */
@Component
public class AbuseGuard {
  // Atomic counter + TTL; denied calls never extend the window. No JVM-only replica state.
  static final RedisScript<Long> SCRIPT =
      RedisScript.of(
          """
          local n = redis.call('INCR', KEYS[1])
          if n == 1 then redis.call('EXPIRE', KEYS[1], 60) end
          if n > tonumber(ARGV[1]) then return math.max(1, redis.call('TTL', KEYS[1])) end
          return 0
          """,
          Long.class);
  private final ReactiveStringRedisTemplate redis;
  private final ProblemHandler problems;
  private final int reads, writes;

  AbuseGuard(
      ReactiveStringRedisTemplate redis,
      ProblemHandler problems,
      @Value("${bandup.abuse.reads-per-minute:120}") int reads,
      @Value("${bandup.abuse.writes-per-minute:30}") int writes) {
    if (reads < 1 || writes < 1) throw new IllegalArgumentException("Abuse caps must be positive");
    this.redis = redis;
    this.problems = problems;
    this.reads = reads;
    this.writes = writes;
  }

  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String path = exchange.getRequest().getPath().value();
    if (!path.startsWith("/api/v1/ai/")
        && !path.startsWith("/api/v1/assessments")
        && !path.startsWith("/api/v1/admin/ai/")
        && !path.startsWith("/api/v1/admin/assessment/")
        && !path.equals("/api/v1/admin/audit-events")
        && !path.startsWith("/api/v1/admin/incidents")
        && !path.startsWith("/api/v1/admin/privacy/")
        && !path.startsWith("/api/v1/admin/identity/")
        && !path.startsWith("/api/v1/profile/")
        && !path.startsWith("/api/v1/practice/")
        && !path.startsWith("/api/v1/content/")
        && !path.startsWith("/api/v1/admin/content/")
        && !path.equals("/api/v1/admin/me/permissions")) return chain.filter(exchange);
    boolean read =
        Set.of("GET", "HEAD", "OPTIONS").contains(exchange.getRequest().getMethod().name());
    return exchange
        .getPrincipal()
        .flatMap(principal ->
            redis
                .execute(
                    SCRIPT,
                    List.of(key(principal.getName(), read)),
                    List.of(Integer.toString(read ? reads : writes)))
                .single()
                .timeout(Duration.ofSeconds(2))
                .onErrorResume(error -> {
                  org.slf4j.LoggerFactory.getLogger(AbuseGuard.class)
                      .warn(
                          "Request admission unavailable: type={}",
                          error.getClass().getSimpleName());
                  return Mono.just(-1L);
                })
                .flatMap(wait -> {
                  if (wait < 0) return problems.respond(exchange, 503);
                  if (wait == 0) return chain.filter(exchange);
                  exchange.getResponse().getHeaders().set("Retry-After", Long.toString(wait));
                  return problems.respond(exchange, 429);
                }));
  }

  static String key(String subject, boolean read) {
    try {
      return "bandup:abuse:"
          + (read ? "read:" : "write:")
          + HexFormat.of()
              .formatHex(
                  MessageDigest.getInstance("SHA-256")
                      .digest(subject.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
