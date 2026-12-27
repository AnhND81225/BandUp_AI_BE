package com.bandup.content.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class ContentMigrationCompatibilityTest {
  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer(
              org.testcontainers.utility.DockerImageName.parse(
                      new org.testcontainers.images.builder.ImageFromDockerfile(
                              "bandup/postgres-vector:test-m5", false)
                          .withDockerfile(
                              java.nio.file.Path.of("../../infra/postgres-vector/Dockerfile"))
                          .get())
                  .asCompatibleSubstituteFor("postgres"))
          .withInitScript("vector-init.sql");

  @Test
  void populatedM6UpgradesWithoutChangingImmutablePayloadOrActiveIndex() {
    var datasource =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    var old = Flyway.configure().dataSource(datasource).target("4").load();
    assertEquals(4, old.migrate().migrationsExecuted);
    var db = JdbcClient.create(datasource);
    UUID source = UUID.randomUUID(),
        doc = UUID.randomUUID(),
        version = UUID.randomUUID(),
        chunk = UUID.randomUUID(),
        index = UUID.randomUUID();
    db.sql(
            "INSERT INTO source(id,uri,title,author,rights_status,license,terms,allowed_uses,permission_ref,attribution,checked_at,created_by) VALUES(:id,'urn:test:upgrade','Synthetic upgrade fixture','test','VERIFIED','test-only','test-only','[\"DISPLAY\",\"TEACH\",\"EMBED\"]','test-only','test-only',now(),'author')")
        .param("id", source)
        .update();
    db.sql("INSERT INTO knowledge_document(id,source_id) VALUES(:id,:source)")
        .param("id", doc)
        .param("source", source)
        .update();
    db.sql(
            "INSERT INTO knowledge_document_version(id,document_id,revision,skill_id,track,language,title,objective,markdown,content_hash,state,author_id,reviewer_id) VALUES(:id,:doc,1,'grammar.agreement','Academic','en','Upgrade fixture','Test preservation','Plural subjects take plural verbs.',:hash,'PUBLISHED','author','reviewer')")
        .param("id", version)
        .param("doc", doc)
        .param("hash", ContentStore.hash("test-only"))
        .update();
    db.sql(
            "INSERT INTO knowledge_chunk(id,version_id,ordinal,section,text,start_offset,end_offset,text_hash) VALUES(:id,:version,0,'Rule','Plural subjects take plural verbs.',0,33,:hash)")
        .param("id", chunk)
        .param("version", version)
        .param("hash", ContentStore.hash("test-only"))
        .update();
    db.sql(
            "INSERT INTO index_revision(id,version_id,model,dimension,chunker_version,state) VALUES(:id,:version,'text-embedding-3-small',1536,'curated-v1','ACTIVE')")
        .param("id", index)
        .param("version", version)
        .update();
    var vector = new ArrayList<>(Collections.nCopies(1536, 0.0));
    vector.set(0, 1.0);
    db.sql(
            "INSERT INTO chunk_embedding(chunk_id,index_revision_id,fingerprint,embedding,call_id) VALUES(:chunk,:index,:hash,CAST(:vector AS vector),:call)")
        .param("chunk", chunk)
        .param("index", index)
        .param("hash", ContentStore.hash("test-only"))
        .param("vector", vector.toString())
        .param("call", UUID.randomUUID())
        .update();
    db.sql("UPDATE knowledge_document SET active_index_id=:index WHERE id=:id")
        .param("id", doc)
        .param("index", index)
        .update();
    String before =
        db.sql(
                "SELECT (to_jsonb(v)-'publication_policy'-'general_context')::text FROM knowledge_document_version v WHERE id=:id")
            .param("id", version)
            .query(String.class)
            .single();
    var upgrade = Flyway.configure().dataSource(datasource).load();
    assertEquals(11, upgrade.migrate().migrationsExecuted);
    upgrade.validate();
    assertEquals(0, upgrade.migrate().migrationsExecuted);
    assertEquals(
        before,
        db.sql(
                "SELECT (to_jsonb(v)-'publication_policy'-'general_context')::text FROM knowledge_document_version v WHERE id=:id")
            .param("id", version)
            .query(String.class)
            .single());
    assertEquals(
        index,
        db.sql("SELECT active_index_id FROM knowledge_document WHERE id=:id")
            .param("id", doc)
            .query(UUID.class)
            .single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM chunk_embedding e JOIN index_revision r ON r.id=e.index_revision_id WHERE r.state='ACTIVE' AND r.model='text-embedding-3-small'")
            .query(Long.class)
            .single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM knowledge_chunk WHERE search_vector @@ websearch_to_tsquery('simple','plural subjects')")
            .query(Long.class)
            .single());
    assertEquals(
        "exact-v1", db.sql("SELECT active_policy FROM rag_control").query(String.class).single());
  }

  @Test
  void populatedV8WritingAndDirectUploadsKeepTheirPayloadsAndReviewPolicy() {
    String schema = "owner_upgrade_" + UUID.randomUUID().toString().replace("-", "");
    var admin =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    JdbcClient.create(admin).sql("CREATE SCHEMA " + schema).update();
    var datasource =
        new DriverManagerDataSource(
            postgres.getJdbcUrl() + "&currentSchema=" + schema + ",public",
            postgres.getUsername(),
            postgres.getPassword());
    var old =
        Flyway.configure()
            .dataSource(datasource)
            .schemas(schema)
            .defaultSchema(schema)
            .target("8")
            .load();
    assertEquals(8, old.migrate().migrationsExecuted);
    var db = JdbcClient.create(datasource);
    UUID source = UUID.randomUUID(),
        item = UUID.randomUUID(),
        version = UUID.randomUUID(),
        upload = UUID.randomUUID(),
        doc = UUID.randomUUID(),
        docVersion = UUID.randomUUID();
    db.sql(
            "INSERT INTO source(id,uri,title,author,rights_status,license,terms,allowed_uses,permission_ref,attribution,checked_at,created_by) VALUES(:id,'urn:test:old-writing','Old writing','Fixture','VERIFIED','test','test','[\"DISPLAY\"]','test','test',now(),'author')")
        .param("id", source)
        .update();
    db.sql("INSERT INTO content_item(id) VALUES(:id)").param("id", item).update();
    db.sql(
            "INSERT INTO content_version(id,item_id,revision,source_id,skill_id,type,track,language,title,objective,difficulty,body,content_hash,state,author_id,reviewer_id) VALUES(:id,:item,1,:source,'writing.task2','WRITING_TASK_2','Academic','en','Old writing','Preserve history','uncalibrated-practice','{\"prompt\":\"Old immutable prompt\",\"minutes\":40,\"minWords\":250}',:hash,'PUBLISHED','author','reviewer')")
        .param("id", version)
        .param("item", item)
        .param("source", source)
        .param("hash", ContentStore.hash("immutable fixture"))
        .update();
    db.sql("UPDATE content_item SET active_version_id=:version WHERE id=:id")
        .param("version", version)
        .param("id", item)
        .update();
    db.sql(
            "INSERT INTO review(id,target_id,kind,reviewer_id,decision,evidence,content_hash) VALUES(:id,:target,'CONTENT','reviewer','APPROVED','Synthetic old fixture',:hash)")
        .param("id", UUID.randomUUID())
        .param("target", version)
        .param("hash", ContentStore.hash("immutable fixture"))
        .update();
    db.sql(
            "INSERT INTO source(id,uri,title,author,rights_status,license,terms,allowed_uses,permission_ref,attribution,created_by) VALUES(:id,'urn:test:old-upload','Old upload','Administrator','ADMIN_UPLOADED','Not verified','Admin upload','[\"DISPLAY\",\"TEACH\",\"EMBED\"]','owner-policy:admin-upload-v1','test','owner')")
        .param("id", upload)
        .update();
    db.sql("INSERT INTO knowledge_document(id,source_id) VALUES(:id,:source)")
        .param("id", doc)
        .param("source", upload)
        .update();
    db.sql(
            "INSERT INTO knowledge_document_version(id,document_id,revision,skill_id,track,language,title,objective,markdown,content_hash,state,author_id,reviewer_id,publication_policy,general_context) VALUES(:id,:doc,1,NULL,'Academic','und','Old upload','General context','Old uploaded text',:hash,'PUBLISHED','owner',NULL,'ADMIN_UPLOAD',true)")
        .param("id", docVersion)
        .param("doc", doc)
        .param("hash", ContentStore.hash("uploaded text"))
        .update();
    String beforeWriting =
        db.sql("SELECT to_jsonb(v)::text FROM content_version v WHERE id=:id")
            .param("id", version)
            .query(String.class)
            .single();
    String beforeUpload =
        db.sql("SELECT to_jsonb(v)::text FROM knowledge_document_version v WHERE id=:id")
            .param("id", docVersion)
            .query(String.class)
            .single();
    var upgrade =
        Flyway.configure().dataSource(datasource).schemas(schema).defaultSchema(schema).load();
    assertEquals(7, upgrade.migrate().migrationsExecuted);
    upgrade.validate();
    assertEquals(
        beforeWriting,
        db.sql("SELECT (to_jsonb(v)-'approval_policy')::text FROM content_version v WHERE id=:id")
            .param("id", version)
            .query(String.class)
            .single());
    assertEquals(
        beforeUpload,
        db.sql("SELECT to_jsonb(v)::text FROM knowledge_document_version v WHERE id=:id")
            .param("id", docVersion)
            .query(String.class)
            .single());
    assertEquals(
        "INDEPENDENT_REVIEW",
        db.sql("SELECT approval_policy FROM content_version WHERE id=:id")
            .param("id", version)
            .query(String.class)
            .single());
    assertEquals(
        "INDEPENDENT_REVIEW",
        db.sql("SELECT approval_policy FROM review WHERE target_id=:id")
            .param("id", version)
            .query(String.class)
            .single());
    assertEquals(
        version,
        db.sql("SELECT active_version_id FROM content_item WHERE id=:id")
            .param("id", item)
            .query(UUID.class)
            .single());
    assertEquals(
        "ADMIN_UPLOADED",
        db.sql("SELECT rights_status FROM source WHERE id=:id")
            .param("id", upload)
            .query(String.class)
            .single());
  }
}
