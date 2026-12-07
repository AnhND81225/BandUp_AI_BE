package com.bandup.assessment.persistence;

import com.bandup.assessment.exception.DomainProblem;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
public class AssessmentStore {
  public final JdbcClient db;
  public final ObjectMapper json;
  public final TransactionTemplate tx;

  AssessmentStore(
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
      throw new DomainProblem(
          org.springframework.http.HttpStatus.NOT_FOUND,
          "RESOURCE_NOT_FOUND",
          "This assessment is unavailable for your account.",
          null);
    return rows.getFirst();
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
