package com.bandup.aitutor.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class AiMigrationCompatibilityTest {
  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12-alpine");

  @Test
  void newGenerationStoragePreservesExistingM6JobAndIdempotencyReceipt() {
    var datasource =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure().dataSource(datasource).target("1").load().migrate();
    var db = JdbcClient.create(datasource);
    UUID id = UUID.randomUUID();
    db.sql(
            "INSERT INTO ai_job(id,owner_id,feature,payload,fingerprint,state) VALUES(:id,'test-owner','COACH','{}',:hash,'COMPLETED')")
        .param("id", id)
        .param("hash", AiStore.hash("test-only"))
        .update();
    db.sql(
            "INSERT INTO ai_command(owner_id,key,fingerprint,result) VALUES('test-owner',:id,:hash,'{\"state\":\"COMPLETED\"}')")
        .param("id", id)
        .param("hash", AiStore.hash("test-only"))
        .update();
    String before =
        db.sql("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id")
            .param("id", id)
            .query(String.class)
            .single();
    var upgrade = Flyway.configure().dataSource(datasource).load();
    assertEquals(21, upgrade.migrate().migrationsExecuted);
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v6.0' AND instructions LIKE '%unrelated numbers%' AND instructions LIKE '%clarifyDraftReference%' AND instructions LIKE '%evidenceId%'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v5.4' AND instructions LIKE '%clarifyDraftReference%' AND instructions LIKE '%universal factual claim%' AND instructions LIKE '%evidenceId%' AND instructions LIKE '%quoted commands%' AND instructions LIKE '%substitution request%'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v5.3' AND instructions LIKE '%evidenceId%' AND instructions LIKE '%rewriteOnly%' AND instructions NOT LIKE '%chunkId%' AND instructions NOT LIKE '%sourceId%' AND instructions NOT LIKE '%documentVersionId%'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v5.2' AND instructions LIKE '%sourceId%' AND instructions NOT LIKE '%chunkId%' AND instructions NOT LIKE '%documentVersionId%' AND instructions NOT LIKE '%both identifiers%'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v5.1' AND instructions LIKE '%sourceExampleCitation%' AND instructions LIKE '%natural Vietnamese%'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v4.6' AND instructions LIKE '%originalDraftPhrase%' AND instructions LIKE '%same conclusion%' AND instructions LIKE '%natural Vietnamese%'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql("SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v4.2'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql("SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v4.1'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql("SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v4'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql("SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v3'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql("SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v2'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql("SELECT count(*) FROM prompt_version WHERE id='grounded-coach-v1'")
            .query(Long.class)
            .single());
    upgrade.validate();
    assertEquals(
        0L, db.sql("SELECT count(*) FROM operational_incident").query(Long.class).single());
    assertEquals(
        before,
        db.sql("SELECT to_jsonb(j)::text FROM ai_job j WHERE id=:id")
            .param("id", id)
            .query(String.class)
            .single());
    assertEquals(1L, db.sql("SELECT count(*) FROM ai_command").query(Long.class).single());
    assertEquals(
        0L, db.sql("SELECT count(*) FROM knowledge_generation_call").query(Long.class).single());
  }
}
