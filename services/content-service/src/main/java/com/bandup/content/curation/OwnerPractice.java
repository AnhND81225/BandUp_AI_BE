package com.bandup.content.curation;

import static com.bandup.content.persistence.ContentStore.*;

import com.bandup.content.persistence.ContentStore;
import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owner-confirmed practice remains separate from independently reviewed measurement banks. */
@Service
@Transactional
@PreAuthorize(ContentPermissions.OWNER)
class OwnerPractice {
  record Task(
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 1000) String objective,
      @NotNull @Pattern(regexp = "WRITING_TASK_1|WRITING_TASK_2") String type,
      @NotNull @Pattern(regexp = "writing.task1|writing.task2") String skillId,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 20) String language,
      @NotBlank @Size(max = 16000) String prompt,
      @NotNull @Min(1) @Max(120) Integer minutes,
      @NotNull @Min(1) @Max(2000) Integer minWords) {}

  record Import(
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 1000) @Pattern(regexp = "https://[^\\s]+|urn:[^\\s]+") String sourceUri,
      @NotBlank @Size(max = 1000) String attribution,
      @NotEmpty @Size(max = 20) List<@NotNull @Valid Task> tasks) {}

  // Accept legacy reason fields, but generate authoritative confirmation evidence on the server.
  record Publication(
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotNull @AssertTrue Boolean contentReviewed,
      @NotNull @AssertTrue Boolean permittedDisplay,
      @Size(max = 2000) String reason) {}

  private final ContentStore store;
  private final JdbcClient db;

  OwnerPractice(ContentStore store, JdbcClient db) {
    this.store = store;
    this.db = db;
  }

  Map<String, Object> importDrafts(Jwt actor, UUID key, Import input) {
    return store.command(
        actor,
        key,
        "owner-practice-import",
        input,
        () -> {
          String fingerprint = "owner-practice-v1:" + hash(store.json(input));
          db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
              .param("key", actor.getSubject() + ":" + fingerprint)
              .query(Object.class)
              .single();
          var prior =
              store.rows(
                  "SELECT jsonb_build_object('id',s.id)::text FROM source s WHERE s.created_by=:actor AND s.permission_ref=:hash",
                  Map.of("actor", actor.getSubject(), "hash", fingerprint));
          if (!prior.isEmpty())
            return result(UUID.fromString(prior.getFirst().get("id").toString()));
          UUID source = UUID.randomUUID();
          db.sql(
                  "INSERT INTO source(id,uri,title,author,rights_status,license,terms,allowed_uses,permission_ref,attribution,reviewer_id,created_by) VALUES(:id,:uri,:title,'Administrator supplied practice','UNKNOWN','Owner confirmation pending','Owner must explicitly confirm permitted display and content before publication. No independent review or calibration is claimed.','[\"DISPLAY\"]'::jsonb,:hash,:attribution,:actor,:actor)")
              .param("id", source)
              .param("uri", input.sourceUri())
              .param("title", input.title())
              .param("hash", fingerprint)
              .param("attribution", input.attribution())
              .param("actor", actor.getSubject())
              .update();
          for (var task : input.tasks()) {
            boolean task1 = task.type().equals("WRITING_TASK_1");
            if (!task.skillId().equals(task1 ? "writing.task1" : "writing.task2")
                || task.minutes() != (task1 ? 20 : 40)
                || task.minWords() != (task1 ? 150 : 250))
              throw problem(
                  422,
                  "VALIDATION_FAILED",
                  "Use matching Writing task/skill, 20 minutes/150 words for Task 1 or 40 minutes/250 words for Task 2.");
            store.checkSkill(task.skillId());
            UUID item = UUID.randomUUID(), version = UUID.randomUUID();
            db.sql("INSERT INTO content_item(id) VALUES(:id)").param("id", item).update();
            var body =
                Map.of(
                    "prompt",
                    task.prompt(),
                    "minutes",
                    task.minutes(),
                    "minWords",
                    task.minWords());
            db.sql(
                    "INSERT INTO content_version(id,item_id,revision,source_id,skill_id,type,track,language,title,objective,difficulty,body,content_hash,state,author_id,reviewer_id,approval_policy) VALUES(:id,:item,1,:source,:skill,:type,:track,:language,:title,:objective,'uncalibrated-practice',CAST(:body AS jsonb),:hash,'DRAFT',:actor,:actor,'OWNER_APPROVAL')")
                .param("id", version)
                .param("item", item)
                .param("source", source)
                .param("skill", task.skillId())
                .param("type", task.type())
                .param("track", task.track())
                .param("language", task.language())
                .param("title", task.title())
                .param("objective", task.objective())
                .param("body", store.json(body))
                .param("hash", hash(store.json(task)))
                .param("actor", actor.getSubject())
                .update();
            db.sql(
                    "INSERT INTO question(id,version_id,ordinal,prompt) VALUES(:id,:version,0,:prompt)")
                .param("id", UUID.randomUUID())
                .param("version", version)
                .param("prompt", task.prompt())
                .update();
            store.audit(
                actor,
                "OWNER_PRACTICE_DRAFT",
                version,
                "Imported immutable owner draft; confirmation pending");
          }
          return result(source);
        });
  }

  private Map<String, Object> result(UUID source) {
    return Map.of(
        "sourceId",
        source,
        "approvalPolicy",
        "OWNER_APPROVAL",
        "drafts",
        store.rows(
            "SELECT jsonb_build_object('id',v.item_id,'versionId',v.id,'title',v.title,'state',v.state,'version',v.version)::text FROM content_version v WHERE v.source_id=:source AND v.approval_policy='OWNER_APPROVAL' ORDER BY v.created_at,v.id",
            Map.of("source", source)));
  }

  Map<String, Object> publish(Jwt actor, UUID item, UUID version, UUID key, Publication input) {
    // Serialize with source revocation; no provider I/O or review automation is involved.
    db.sql("SELECT id FROM rag_control FOR UPDATE").query(Boolean.class).single();
    return store.command(
        actor,
        key,
        "owner-practice-publish:" + version,
        input,
        () -> {
          var draft = store.lockedContent(item, version);
          if (!"OWNER_APPROVAL".equals(draft.get("approval_policy"))
              || !actor.getSubject().equals(draft.get("author_id")))
            throw problem(404, "RESOURCE_NOT_FOUND", "Owner practice draft unavailable.");
          store.version(draft, "version", input.expectedVersion());
          store.state(draft, "DRAFT");
          String evidence =
              store.json(
                  Map.of(
                      "approvalPolicy", "OWNER_APPROVAL",
                      "contentReviewed", input.contentReviewed(),
                      "permittedDisplay", input.permittedDisplay(),
                      "contentVersionId", version,
                      "contentHash", draft.get("content_hash"),
                      "expectedVersion", input.expectedVersion()));
          UUID source = UUID.fromString(draft.get("source_id").toString());
          var rights =
              store.one(
                  "SELECT to_jsonb(s)::text FROM source s WHERE id=:id FOR UPDATE",
                  Map.of("id", source));
          if (!actor.getSubject().equals(rights.get("created_by"))
              || !actor.getSubject().equals(rights.get("reviewer_id"))
              || !Objects.toString(rights.get("permission_ref"), "")
                  .startsWith("owner-practice-v1:")
              || !Set.of("UNKNOWN", "OWNER_CONFIRMED").contains(rights.get("rights_status")))
            throw problem(
                422,
                "CONTENT_RIGHTS_NOT_VERIFIED",
                "This source cannot receive owner confirmation. Revoked sources remain unavailable.");
          if ("UNKNOWN".equals(rights.get("rights_status"))) {
            db.sql(
                    "UPDATE source SET rights_status='OWNER_CONFIRMED',checked_at=now(),revision=revision+1 WHERE id=:id")
                .param("id", source)
                .update();
            store.audit(actor, "OWNER_DISPLAY_CONFIRMATION", source, evidence);
          }
          db.sql(
                  "INSERT INTO review(id,target_id,kind,reviewer_id,decision,evidence,content_hash,approval_policy) VALUES(:id,:target,'CONTENT',:actor,'APPROVED',:reason,:hash,'OWNER_APPROVAL')")
              .param("id", UUID.randomUUID())
              .param("target", version)
              .param("actor", actor.getSubject())
              .param("reason", evidence)
              .param("hash", draft.get("content_hash"))
              .update();
          db.sql("SELECT id FROM content_item WHERE id=:id FOR UPDATE")
              .param("id", item)
              .query(UUID.class)
              .single();
          db.sql("UPDATE content_item SET active_version_id=:version WHERE id=:id")
              .param("id", item)
              .param("version", version)
              .update();
          db.sql("UPDATE content_version SET state='PUBLISHED',version=version+1 WHERE id=:id")
              .param("id", version)
              .update();
          store.audit(actor, "OWNER_PRACTICE_PUBLISH", version, evidence);
          return Map.of(
              "id",
              item,
              "versionId",
              version,
              "version",
              input.expectedVersion() + 1,
              "state",
              "PUBLISHED",
              "approvalPolicy",
              "OWNER_APPROVAL");
        });
  }
}
