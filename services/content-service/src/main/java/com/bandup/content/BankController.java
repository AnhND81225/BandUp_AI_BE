package com.bandup.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class BankController {
  private final ContentController c;
  private final JdbcClient db;
  private final tools.jackson.databind.ObjectMapper json;

  BankController(ContentController c, JdbcClient db, tools.jackson.databind.ObjectMapper json) {
    this.c = c;
    this.db = db;
    this.json = json;
  }

  record Item(
      @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]{1,40}") String id,
      @NotBlank @Size(max = 80) String skillId,
      @NotBlank @Pattern(regexp = "[a-z0-9_.-]{1,80}") String patternKey,
      @NotBlank @Size(max = 4000) String prompt,
      @Size(min = 2, max = 6) @NotNull List<@NotBlank @Size(max = 1000) String> choices,
      @NotNull @Min(0) @Max(5) Integer answer,
      @NotBlank @Size(max = 2000) String explanation,
      @NotNull Boolean critical) {}

  record Writing(@NotNull UUID id, @NotNull UUID versionId) {}

  record Bank(
      @NotNull UUID sourceId,
      @NotBlank @Size(max = 255) String reviewerId,
      @NotNull @Pattern(regexp = "DIAGNOSTIC|TRANSFER") String type,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 80) String skillId,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 1000) String objective,
      @NotBlank @Size(max = 30) String difficulty,
      @Min(1) @Max(60) int minutes,
      @NotBlank @Size(max = 1000) String coverageReviewRef,
      @NotNull @Min(1) @Max(365) Integer reviewAfterDays,
      @NotNull @Size(max = 10) List<@NotBlank @Size(max = 80) String> prerequisites,
      @NotEmpty @Size(max = 30) List<@Valid Item> questions,
      @Valid Writing writingTask) {}

  @PostMapping("/api/v1/admin/content/bank")
  @PreAuthorize(ContentController.AUTHOR)
  @Transactional
  Map<String, Object> draft(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Bank input) {
    return c.command(
        jwt,
        key,
        "bank-draft",
        input,
        () -> {
          if (jwt.getSubject().equals(input.reviewerId()))
            throw ContentController.problem(
                422, "CONTENT_REVIEW_CONFLICT", "Assign an independent reviewer.");
          c.one(
              "SELECT to_jsonb(s)::text FROM source s WHERE id=:id",
              Map.of("id", input.sourceId()));
          var ids = new HashSet<String>();
          for (var q : input.questions()) {
            if (!ids.add(q.id()) || q.answer() >= q.choices().size())
              throw ContentController.problem(
                  422, "VALIDATION_FAILED", "Question IDs and answer indices must be valid.");
            skill(q.skillId());
            if (!db.sql("SELECT objective_measurement_eligible FROM skill WHERE id=:id")
                .param("id", q.skillId())
                .query(Boolean.class)
                .single())
              throw ContentController.problem(
                  422,
                  "VALIDATION_FAILED",
                  "Objective baseline/mastery is limited to explicitly supported micro-skills.");
          }
          skill(input.skillId());
          input.prerequisites().forEach(this::skill);
          if (input.type().equals("TRANSFER")
              && input.questions().stream().anyMatch(q -> !q.skillId().equals(input.skillId())))
            throw ContentController.problem(
                422, "VALIDATION_FAILED", "A transfer task measures one comparable micro-skill.");
          if (input.writingTask() != null) {
            var w = c.item(input.writingTask().id(), input.writingTask().versionId());
            if (!Set.of("WRITING_TASK_1", "WRITING_TASK_2").contains(w.get("type"))
                || !input.track().equals(w.get("track"))
                || input.minutes() < ((Number) w.get("minutes")).intValue())
              throw ContentController.problem(
                  422, "VALIDATION_FAILED", "Select an eligible writing task in the same track.");
          }
          var body = new LinkedHashMap<String, Object>();
          body.put("prompt", input.objective());
          body.put("minutes", input.minutes());
          body.put("minWords", 0);
          body.put("policyVersion", "exact-choice-v1");
          body.put("coverageReviewRef", input.coverageReviewRef());
          body.put("reviewAfterDays", input.reviewAfterDays());
          body.put("prerequisites", input.prerequisites());
          body.put("questions", input.questions());
          body.put("writingTask", input.writingTask());
          UUID id = UUID.randomUUID(), version = UUID.randomUUID();
          db.sql("INSERT INTO content_item(id) VALUES(:id)").param("id", id).update();
          db.sql(
                  "INSERT INTO content_version(id,item_id,revision,source_id,skill_id,type,track,language,title,objective,difficulty,body,content_hash,state,author_id,reviewer_id) VALUES(:id,:item,1,:source,:skill,:type,:track,'en',:title,:objective,:difficulty,CAST(:body AS jsonb),:hash,'DRAFT',:author,:reviewer)")
              .param("id", version)
              .param("item", id)
              .param("source", input.sourceId())
              .param("skill", input.skillId())
              .param("type", input.type())
              .param("track", input.track())
              .param("title", input.title())
              .param("objective", input.objective())
              .param("difficulty", input.difficulty())
              .param("body", c.json(body))
              .param("hash", ContentController.hash(c.json(input)))
              .param("author", jwt.getSubject())
              .param("reviewer", input.reviewerId())
              .update();
          c.audit(jwt, "BANK_DRAFT", version, "Pending independent answer-key and coverage review");
          return Map.of(
              "id", id, "versionId", version, "revision", 1, "state", "DRAFT", "version", 0);
        });
  }

  private void skill(String id) {
    c.one("SELECT to_jsonb(s)::text FROM skill s WHERE id=:id", Map.of("id", id));
  }

  @GetMapping("/internal/content/bank/{version}/key")
  Map<String, Object> key(@PathVariable UUID version) {
    var result =
        c.one(
            "SELECT jsonb_build_object('versionId',v.id,'contentHash',v.content_hash,'difficulty',v.difficulty,'track',v.track,'type',v.type,'body',v.body,'reviewRef',r.id)::text FROM content_version v JOIN content_item i ON i.active_version_id=v.id JOIN source s ON s.id=v.source_id JOIN review r ON r.target_id=v.id AND r.decision='APPROVED' AND r.content_hash=v.content_hash WHERE v.id=:id AND v.type IN ('DIAGNOSTIC','TRANSFER') AND v.state='PUBLISHED' AND "
                + ContentController.RIGHTS
                + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb",
            Map.of("id", version));
    var body = json.valueToTree(result.get("body"));
    var delivery = new LinkedHashMap<String, Object>();
    delivery.put("type", result.get("type"));
    delivery.put("prompt", body.path("prompt"));
    delivery.put("questions", body.path("questions"));
    c.fingerprinted(delivery);
    result.put("revisionHash", result.get("contentHash"));
    result.put("contentHash", delivery.get("taskFingerprint"));
    return result;
  }

  @GetMapping("/internal/content/plan-bank")
  Map<String, Object> bank(@RequestParam String track) {
    return Map.of(
        "skills",
        c.skills(),
        "items",
        c
            .rows(
                "SELECT jsonb_build_object('id',v.item_id,'versionId',v.id,'revision',v.revision,'contentHash',v.content_hash,'type',v.type,'skillId',v.skill_id,'title',v.title,'minutes',(v.body->>'minutes')::int,'difficulty',v.difficulty,'prerequisites',COALESCE(v.body->'prerequisites','[]'::jsonb),'prompt',v.body->>'prompt','questions',(SELECT jsonb_agg(q-'answer'-'explanation') FROM jsonb_array_elements(COALESCE(v.body->'questions','[]'::jsonb)) q))::text FROM content_version v JOIN content_item i ON i.active_version_id=v.id JOIN source s ON s.id=v.source_id WHERE v.state='PUBLISHED' AND v.track=:track AND "
                    + ContentController.RIGHTS
                    + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb ORDER BY v.id LIMIT 200",
                Map.of("track", track))
            .stream()
            .map(item -> {
              c.fingerprinted(item);
              item.remove("questions");
              item.remove("prompt");
              return item;
            })
            .toList());
  }
}
