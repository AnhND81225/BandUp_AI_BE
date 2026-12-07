package com.bandup.aitutor.persistence;

import com.bandup.aitutor.exception.DomainProblem;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
public class AiStore {
  public final JdbcClient db;
  public final ObjectMapper json;
  public final TransactionTemplate tx;

  AiStore(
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
      throw error(
          404,
          "RESOURCE_NOT_FOUND",
          "This owned AI resource is unavailable. Return to your saved work.");
    return rows.getFirst();
  }

  public Map<String, Object> command(
      String owner,
      UUID key,
      String operation,
      Object input,
      Supplier<Map<String, Object>> action) {
    return tx.execute(status -> {
      db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
          .param("key", owner + ":" + key)
          .query(Object.class)
          .single();
      String hash = hash(operation + ":" + json(input));
      var old =
          rows(
              "SELECT to_jsonb(c)::text FROM ai_command c WHERE owner_id=:owner AND key=:key",
              Map.of("owner", owner, "key", key));
      if (!old.isEmpty()) {
        if (!hash.equals(old.getFirst().get("fingerprint")))
          throw error(
              409,
              "IDEMPOTENCY_CONFLICT",
              "This key was used for different data. Check the saved job before submitting again.");
        return parse(json(old.getFirst().get("result")));
      }
      var result = action.get();
      db.sql("INSERT INTO ai_command VALUES(:owner,:key,:hash,CAST(:result AS jsonb))")
          .param("owner", owner)
          .param("key", key)
          .param("hash", hash)
          .param("result", json(result))
          .update();
      return result;
    });
  }

  public void audit(String actor, String action, Object id, String reason, Object metadata) {
    db.sql(
            "INSERT INTO admin_audit_event(id,actor_id,action,target_id,reason,metadata) VALUES(:id,:actor,:action,:target,:reason,CAST(:metadata AS jsonb))")
        .param("id", UUID.randomUUID())
        .param("actor", actor)
        .param("action", action)
        .param("target", id.toString())
        .param("reason", reason)
        .param("metadata", json(metadata))
        .update();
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

  public static DomainProblem error(int status, String code, String message) {
    return new DomainProblem(HttpStatus.valueOf(status), code, message, null);
  }
}
