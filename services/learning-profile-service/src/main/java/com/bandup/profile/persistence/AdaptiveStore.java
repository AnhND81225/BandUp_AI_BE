package com.bandup.profile.persistence;

import com.bandup.profile.exception.ProfileProblem;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
public class AdaptiveStore {
  public final JdbcClient db;
  public final ObjectMapper json;
  public final TransactionTemplate tx;

  AdaptiveStore(
      JdbcClient db,
      ObjectMapper json,
      org.springframework.transaction.PlatformTransactionManager manager) {
    this.db = db;
    this.json = json;
    this.tx = new TransactionTemplate(manager);
  }

  public String json(Object body) {
    return json.writeValueAsString(body);
  }

  public Map<String, Object> parse(String text) {
    return json.readValue(
        text, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  public List<Map<String, Object>> rows(String sql, Map<String, ?> args) {
    return db.sql(sql).params(args).query(String.class).list().stream().map(this::parse).toList();
  }

  public Map<String, Object> one(String sql, Map<String, ?> args) {
    var rows = rows(sql, args);
    if (rows.isEmpty())
      throw new ProfileProblem(
          org.springframework.http.HttpStatus.NOT_FOUND,
          "RESOURCE_NOT_FOUND",
          "This learning record is unavailable for your account.",
          null);
    return rows.getFirst();
  }

  public void lock(String owner) {
    db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
        .param("key", "adaptive:" + owner)
        .query(Object.class)
        .single();
    db.sql("INSERT INTO learner_preference(owner_id) VALUES(:owner) ON CONFLICT DO NOTHING")
        .param("owner", owner)
        .update();
  }

  public Map<String, Object> command(
      String owner,
      UUID key,
      String operation,
      Object body,
      java.util.function.Supplier<Map<String, Object>> work) {
    return tx.execute(status -> {
      lock(owner);
      String fingerprint = hash(operation + ":" + json(body));
      var old =
          rows(
              "SELECT to_jsonb(c)::text FROM adaptive_command c WHERE owner_id=:owner AND key=:key",
              Map.of("owner", owner, "key", key));
      if (!old.isEmpty()) {
        if (!fingerprint.equals(old.getFirst().get("fingerprint")))
          throw error(
              409,
              "PROFILE_IDEMPOTENCY_CONFLICT",
              "This command key was already used for different data. Check its saved state.");
        return parse(json(old.getFirst().get("result")));
      }
      var result = work.get();
      db.sql("INSERT INTO adaptive_command VALUES(:owner,:key,:hash,CAST(:body AS jsonb))")
          .param("owner", owner)
          .param("key", key)
          .param("hash", fingerprint)
          .param("body", json(result))
          .update();
      return result;
    });
  }

  public static ProfileProblem error(int status, String code, String detail) {
    return new ProfileProblem(
        org.springframework.http.HttpStatus.valueOf(status), code, detail, null);
  }

  public static String hash(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              java.security.MessageDigest.getInstance("SHA-256")
                  .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
