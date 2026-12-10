package com.bandup.content.knowledge;

import com.bandup.content.persistence.ContentStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Creates immutable drafts. Independent review/index/publish remains the existing workflow. */
@Service
public class KnowledgeDrafts {
  public record Import(
      @NotNull @Valid KnowledgeDrafts.Metadata metadata,
      @NotNull @Pattern(regexp = "txt|md|pdf") String format,
      @NotBlank @Size(max = 6990510) String base64) {}

  public record Metadata(
      @NotNull UUID sourceId,
      @NotBlank @Size(max = 80) String skillId,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 20) String language,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 1000) String objective,
      @NotBlank @Size(max = 255) String reviewerId) {}

  private final ContentStore store;
  private final JdbcClient db;

  KnowledgeDrafts(ContentStore store, JdbcClient db) {
    this.store = store;
    this.db = db;
  }

  void eligible(String actor, Metadata input) {
    if (actor.equals(input.reviewerId()))
      throw ContentStore.problem(403, "ACCESS_DENIED", "Choose an independent reviewer.");
    for (String use : List.of("DISPLAY", "TEACH", "EMBED")) store.rights(input.sourceId(), use);
    if (db.sql("SELECT count(*) FROM skill WHERE id=:id")
            .param("id", input.skillId())
            .query(Long.class)
            .single()
        != 1) throw ContentStore.problem(422, "VALIDATION_FAILED", "Choose a registered skill.");
  }

  Map<String, Object> create(
      String actor, Metadata input, KnowledgeParser.Parsed parsed, String provenance) {
    eligible(actor, input);
    UUID doc = UUID.randomUUID(), version = UUID.randomUUID();
    db.sql("INSERT INTO knowledge_document(id,source_id) VALUES(:id,:source)")
        .param("id", doc)
        .param("source", input.sourceId())
        .update();
    db.sql(
            """
            INSERT INTO knowledge_document_version(id,document_id,revision,skill_id,track,language,title,objective,markdown,content_hash,chunker_version,state,author_id,reviewer_id)
            VALUES(:id,:doc,1,:skill,:track,:language,:title,:objective,:text,:hash,'semantic-v1','DRAFT',:actor,:reviewer)
            """)
        .param("id", version)
        .param("doc", doc)
        .param("skill", input.skillId())
        .param("track", input.track())
        .param("language", input.language())
        .param("title", input.title())
        .param("objective", input.objective())
        .param("text", parsed.text())
        .param("hash", ContentStore.hash(store.json(input) + ":" + parsed.text()))
        .param("actor", actor)
        .param("reviewer", input.reviewerId())
        .update();
    storeChunks(version, parsed);
    audit(actor, "KNOWLEDGE_DRAFT", version, provenance);
    return Map.of(
        "id",
        doc,
        "versionId",
        version,
        "revision",
        1,
        "state",
        "DRAFT",
        "version",
        0,
        "chunkCount",
        parsed.chunks().size());
  }

  void storeChunks(UUID version, KnowledgeParser.Parsed parsed) {
    int ordinal = 0;
    for (var chunk : parsed.chunks())
      db.sql(
              """
              INSERT INTO knowledge_chunk(id,version_id,ordinal,section,text,start_offset,end_offset,text_hash)
              VALUES(:id,:version,:ordinal,:section,:text,:start,:end,:hash)
              """)
          .param("id", UUID.randomUUID())
          .param("version", version)
          .param("ordinal", ordinal++)
          .param("section", chunk.section())
          .param("text", chunk.text())
          .param("start", chunk.start())
          .param("end", chunk.end())
          .param("hash", ContentStore.hash(chunk.text()))
          .update();
  }

  void audit(String actor, String action, UUID id, String reason) {
    db.sql(
            "INSERT INTO content_audit(id,actor_id,operation,target_id,reason) VALUES(:id,:actor,:op,:target,:reason)")
        .param("id", UUID.randomUUID())
        .param("actor", actor)
        .param("op", action)
        .param("target", id)
        .param("reason", reason)
        .update();
  }
}
