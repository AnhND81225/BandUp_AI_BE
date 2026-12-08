package com.bandup.aitutor.config;

import java.net.URI;
import java.util.*;
import org.springframework.core.env.Environment;

/** Explicit personal-local opt-in never supplies production quality/release approval. */
public final class LocalDevelopment {
  private LocalDevelopment() {}

  public static boolean allowed(Environment env) {
    var profiles = Set.of(env.getActiveProfiles());
    if (!Boolean.parseBoolean(env.getProperty("BANDUP_LOCAL_DEVELOPMENT", "false"))
        || !profiles.contains("local")
        || profiles.stream().anyMatch(p -> Set.of("prod", "production", "staging").contains(p)))
      return false;
    try {
      URI origin = URI.create(env.getProperty("PUBLIC_ORIGIN", ""));
      return Set.of("http", "https").contains(Objects.toString(origin.getScheme(), ""))
          && Set.of("localhost", "127.0.0.1", "[::1]", "::1")
              .contains(Objects.toString(origin.getHost(), ""))
          && origin.getUserInfo() == null
          && origin.getQuery() == null
          && origin.getFragment() == null;
    } catch (IllegalArgumentException ex) {
      return false;
    }
  }
}
