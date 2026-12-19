package com.bandup.content.bank;

import com.bandup.content.curation.PublishedCatalog;
import com.bandup.content.knowledge.KnowledgeDrafts;
import com.bandup.content.knowledge.KnowledgeGeneration;
import com.bandup.content.persistence.ContentStore;
import com.bandup.content.security.ContentPermissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;

@org.springframework.stereotype.Service
public class BankService {
  private final KnowledgeGeneration generation;
  private final ContentStore c;
  private final PublishedCatalog catalog;
  private final JdbcClient db;
  private final tools.jackson.databind.ObjectMapper json;

  BankService(
      ContentStore c,
      KnowledgeGeneration generation,
      PublishedCatalog catalog,
      JdbcClient db,
      tools.jackson.databind.ObjectMapper json) {
    this.c = c;
    this.generation = generation;
    this.catalog = catalog;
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

  record Grammar(
      @NotBlank
          @Pattern(
              regexp =
                  "(present|past|future)-(simple|continuous|perfect|perfect-continuous)|agreement|articles")
          String topic,
      @NotBlank @Size(max = 800) String rule,
      @NotBlank @Size(max = 500) String example,
      @NotBlank @Size(max = 500) String sentence,
      @NotBlank @Size(max = 500) String correction,
      @NotBlank @Size(max = 800) String explanation) {
    String skill() {
      return switch (topic) {
        case "agreement", "articles" -> "grammar." + topic;
        default -> "grammar.tense";
      };
    }
  }

  record Bank(
      @NotNull UUID sourceId,
      @NotBlank @Size(max = 255) String reviewerId,
      @NotNull @Pattern(regexp = "DIAGNOSTIC|TRANSFER|READING|LISTENING") String type,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 80) String skillId,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 1000) String objective,
      @NotBlank @Size(max = 30) String difficulty,
      @Min(1) @Max(60) int minutes,
      @NotBlank @Size(max = 1000) String coverageReviewRef,
      @NotNull @Min(1) @Max(365) Integer reviewAfterDays,
      @NotNull @Size(max = 10) List<@NotBlank @Size(max = 80) String> prerequisites,
      @NotEmpty @Size(max = 30) List<@NotNull @Valid Item> questions,
      @Valid Writing writingTask,
      @com.fasterxml.jackson.annotation.JsonInclude(
              com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          @Valid
          Reading reading,
      @Valid
          @com.fasterxml.jackson.annotation.JsonInclude(
              com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          Listening listening,
      @Valid
          @com.fasterxml.jackson.annotation.JsonInclude(
              com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          Grammar grammar,
      @com.fasterxml.jackson.annotation.JsonInclude(
              com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          UUID generationId) {}

  List<Map<String, Object>> evidence(UUID source, String track, String skill) {
    return c.rows(
        """
        SELECT jsonb_build_object('id',k.id,'title',v.title,'section',k.section,'text',k.text)::text
        FROM knowledge_chunk k JOIN knowledge_document_version v ON v.id=k.version_id
        JOIN knowledge_document d ON d.id=v.document_id JOIN index_revision r ON r.id=d.active_index_id
        JOIN source s ON s.id=d.source_id JOIN skill t ON t.id=v.skill_id
        WHERE %s AND %s AND s.allowed_uses @> '["GENERATE"]'::jsonb AND t.objective_measurement_eligible
          AND s.id=:source AND v.track=:track AND v.skill_id=:skill AND v.language='en' AND length(k.text)<=4000
        ORDER BY v.id,k.ordinal LIMIT 50
        """
            .formatted(ContentStore.ELIGIBLE, ContentStore.RIGHTS),
        Map.of("source", source, "track", track, "skill", skill));
  }

  @Transactional
  Map<String, Object> proposal(Jwt actor, UUID id) {
    return generation.proposal(actor.getSubject(), id);
  }

  List<Map<String, Object>> coverage(String track) {
    return c.rows(
        """
        WITH active AS (
          SELECT DISTINCT v.id,v.type,v.difficulty,(v.body->>'minutes')::int minutes,q->>'skillId' AS skill
          FROM content_item i JOIN content_version v ON v.id=i.active_version_id
          JOIN source s ON s.id=v.source_id
          CROSS JOIN LATERAL jsonb_array_elements(v.body->'questions') q
          WHERE v.track=:track AND v.state='PUBLISHED' AND v.type IN ('DIAGNOSTIC','TRANSFER')
            AND v.approval_policy='INDEPENDENT_REVIEW' AND %s AND s.allowed_uses @> '["DISPLAY"]'::jsonb
        )
        SELECT jsonb_build_object('skillId',k.id,'label',k.label,
          'diagnostics',count(a.id) FILTER (WHERE a.type='DIAGNOSTIC'),
          'transfers',count(a.id) FILTER (WHERE a.type='TRANSFER'),
          'shortest',min(a.minutes) FILTER (WHERE a.type='DIAGNOSTIC'),
          'levels',coalesce(jsonb_agg(DISTINCT a.difficulty ORDER BY a.difficulty) FILTER (WHERE a.id IS NOT NULL),'[]'::jsonb))::text
        FROM skill k LEFT JOIN active a ON a.skill=k.id
        WHERE k.objective_measurement_eligible GROUP BY k.id,k.label ORDER BY k.id
        """
            .formatted(ContentStore.RIGHTS),
        Map.of("track", track));
  }

  private static String normalized(String text) {
    return text.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
  }

  private void verifyDiagnostic(Jwt actor, Bank input) {
    if (!input.type().equals("DIAGNOSTIC")) {
      if (input.generationId() != null)
        throw ContentStore.problem(422, "VALIDATION_FAILED", "Proposals are for diagnostics only.");
      return;
    }
    c.rights(input.sourceId(), "DISPLAY");
    if (input.generationId() != null) {
      var suggestion = proposal(actor, input.generationId());
      var meta = (KnowledgeDrafts.Metadata) suggestion.get("metadata");
      if (!meta.track().equals(input.track())
          || !meta.sourceId().equals(input.sourceId())
          || !meta.skillId().equals(input.skillId())
          || !meta.reviewerId().equals(input.reviewerId())
          || input.questions().stream().noneMatch(q -> q.skillId().equals(meta.skillId()))
          || !"OPENAI".equals(suggestion.get("mode")))
        throw ContentStore.problem(
            422,
            "VALIDATION_FAILED",
            "Use a live proposal with its original source, track, reviewer and skill.");
    }
    var prompts = new HashSet<String>();
    for (var q : input.questions()) {
      if (!prompts.add(normalized(q.prompt()))
          || q.choices().stream().map(BankService::normalized).distinct().count()
              != q.choices().size())
        throw ContentStore.problem(
            422, "VALIDATION_FAILED", "Use distinct prompts and answer choices.");
    }
  }

  @PreAuthorize(ContentPermissions.AUTHOR)
  @Transactional
  Map<String, Object> draft(Jwt jwt, UUID key, @Valid Bank input) {
    return c.command(
        jwt,
        key,
        "bank-draft",
        input,
        () -> {
          if (jwt.getSubject().equals(input.reviewerId()))
            throw ContentStore.problem(
                422, "CONTENT_REVIEW_CONFLICT", "Assign an independent reviewer.");
          c.one(
              "SELECT to_jsonb(s)::text FROM source s WHERE id=:id",
              Map.of("id", input.sourceId()));
          verifyDiagnostic(jwt, input);
          boolean listening = "LISTENING".equals(input.type());
          if (listening != (input.listening() != null)
              || listening && (!"listening".equals(input.skillId()) || input.writingTask() != null))
            throw ContentStore.problem(
                422, "VALIDATION_FAILED", "Listening requires a recording and listening skill.");
          boolean reading = "READING".equals(input.type());
          if (reading != (input.reading() != null)
              || reading && (!"reading".equals(input.skillId()) || input.writingTask() != null))
            throw ContentStore.problem(
                422,
                "VALIDATION_FAILED",
                "Reading requires a passage, reading skill and no writing task.");
          if (reading) input.reading().verify(input.questions());
          var ids = new HashSet<String>();
          for (var q : input.questions()) {
            if (!ids.add(q.id()) || q.answer() >= q.choices().size())
              throw ContentStore.problem(
                  422, "VALIDATION_FAILED", "Question IDs and answer indices must be valid.");
            skill(q.skillId());
            if (!reading
                && !listening
                && !db.sql("SELECT objective_measurement_eligible FROM skill WHERE id=:id")
                    .param("id", q.skillId())
                    .query(Boolean.class)
                    .single())
              throw ContentStore.problem(
                  422,
                  "VALIDATION_FAILED",
                  "Objective baseline/mastery is limited to explicitly supported micro-skills.");
          }
          skill(input.skillId());
          input.prerequisites().forEach(this::skill);
          if (input.type().equals("TRANSFER")
              && input.questions().stream().anyMatch(q -> !q.skillId().equals(input.skillId())))
            throw ContentStore.problem(
                422, "VALIDATION_FAILED", "A transfer task measures one comparable micro-skill.");
          if (input.writingTask() != null) {
            var w = catalog.item(input.writingTask().id(), input.writingTask().versionId());
            if (!"INDEPENDENT_REVIEW".equals(w.get("approvalPolicy"))
                || !Set.of("WRITING_TASK_1", "WRITING_TASK_2").contains(w.get("type"))
                || !input.track().equals(w.get("track"))
                || input.minutes() < ((Number) w.get("minutes")).intValue())
              throw ContentStore.problem(
                  422, "VALIDATION_FAILED", "Select an eligible writing task in the same track.");
          }
          var body = new LinkedHashMap<String, Object>();
          if (input.generationId() != null) body.put("generationId", input.generationId());
          body.put("prompt", reading ? input.reading().passage() : input.objective());
          if (reading) {
            body.put("evidence", input.reading().evidence());
            body.put("vocabulary", input.reading().vocabulary());
          }
          if (listening) {
            var audio = input.listening().verify(input.questions());
            body.put("wave", input.listening().wave());
            body.put("audioHash", ContentStore.hash(input.listening().wave()));
            body.put("durationMs", (audio.length - 44) / 32);
            body.put("transcript", input.listening().transcript());
            body.put("cueByQuestion", input.listening().evidence());
          }
          var lesson = input.grammar();
          if (lesson != null) {
            if (!db.sql(
                    "SELECT EXISTS (SELECT 1 FROM source s WHERE s.id=:id AND "
                        + ContentStore.RIGHTS
                        + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb)")
                .param("id", input.sourceId())
                .query(Boolean.class)
                .single())
              throw ContentStore.problem(
                  422,
                  "VALIDATION_FAILED",
                  "Choose a verified source with current display rights for this lesson.");
            if (!input.type().equals("TRANSFER")
                || input.writingTask() != null
                || !input.skillId().equals(lesson.skill())
                || lesson.sentence().strip().equals(lesson.correction().strip())
                || input.questions().stream()
                    .anyMatch(q ->
                        q.prompt().equalsIgnoreCase(lesson.sentence())
                            || q.prompt().equalsIgnoreCase(lesson.example())))
              throw ContentStore.problem(
                  422,
                  "VALIDATION_FAILED",
                  "Pair the lesson with a separate transfer check for the same grammar skill.");
            body.put("grammar", lesson);
          }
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
              .param("hash", ContentStore.hash(c.json(input)))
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

  Map<String, Object> key(UUID version) {
    var result =
        c.one(
            "SELECT jsonb_build_object('versionId',v.id,'contentHash',v.content_hash,'difficulty',v.difficulty,'track',v.track,'type',v.type,'body',v.body-'wave'-'grammar','reviewRef',r.id)::text FROM content_version v JOIN content_item i ON i.active_version_id=v.id JOIN source s ON s.id=v.source_id JOIN review r ON r.target_id=v.id AND r.decision='APPROVED' AND r.content_hash=v.content_hash WHERE v.id=:id AND v.type IN ('DIAGNOSTIC','TRANSFER','READING','LISTENING') AND v.state='PUBLISHED' AND "
                + ContentStore.RIGHTS
                + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb",
            Map.of("id", version));
    var body = json.valueToTree(result.get("body"));
    var delivery = new LinkedHashMap<String, Object>();
    delivery.put("type", result.get("type"));
    delivery.put("prompt", body.path("prompt"));
    delivery.put("questions", body.path("questions"));
    delivery.put("audioHash", body.path("audioHash"));
    catalog.fingerprinted(delivery);
    result.put("revisionHash", result.get("contentHash"));
    result.put("contentHash", delivery.get("taskFingerprint"));
    return result;
  }

  Map<String, Object> bank(String track) {
    return Map.of(
        "skills",
        catalog.skills(),
        "items",
        c
            .rows(
                "SELECT jsonb_build_object('id',v.item_id,'versionId',v.id,'revision',v.revision,'contentHash',v.content_hash,'type',v.type,'skillId',v.skill_id,'title',v.title,'minutes',(v.body->>'minutes')::int,'difficulty',v.difficulty,'prerequisites',COALESCE(v.body->'prerequisites','[]'::jsonb),'prompt',v.body->>'prompt','questions',(SELECT jsonb_agg(q-'answer'-'explanation') FROM jsonb_array_elements(COALESCE(v.body->'questions','[]'::jsonb)) q))::text FROM content_version v JOIN content_item i ON i.active_version_id=v.id JOIN source s ON s.id=v.source_id WHERE v.state='PUBLISHED' AND v.track=:track AND v.type NOT IN ('READING','LISTENING') AND "
                    + ContentStore.RIGHTS
                    + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb ORDER BY v.id LIMIT 200",
                Map.of("track", track))
            .stream()
            .map(item -> {
              catalog.fingerprinted(item);
              item.remove("questions");
              item.remove("prompt");
              return item;
            })
            .toList());
  }

  Map<String, Boolean> availability(List<UUID> versions) {
    if (versions.isEmpty() || versions.size() > 51 || versions.stream().anyMatch(Objects::isNull))
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Select 1 to 51 Reading versions.");
    var available =
        new HashSet<>(
            db.sql(
                    "SELECT v.id FROM content_version v JOIN content_item i ON i.active_version_id=v.id JOIN source s ON s.id=v.source_id WHERE v.id IN (:versions) AND v.type='READING' AND v.state='PUBLISHED' AND "
                        + ContentStore.RIGHTS
                        + " AND s.allowed_uses @> '[\"DISPLAY\"]'::jsonb")
                .param("versions", versions)
                .query(UUID.class)
                .list());
    var states = new HashMap<String, Boolean>();
    for (UUID id : versions) states.put(id.toString(), available.contains(id));
    return states;
  }

  List<Map<String, Object>> grammar(String track) {
    return c.rows(
        """
        SELECT jsonb_build_object('id',v.item_id,'versionId',v.id,'title',v.title,'track',v.track,
          'skillId',v.skill_id,'difficulty',v.difficulty,'lesson',v.body->'grammar','attribution',s.attribution)::text
        FROM content_version v JOIN content_item i ON i.active_version_id=v.id JOIN source s ON s.id=v.source_id
        WHERE v.type='TRANSFER' AND v.state='PUBLISHED' AND v.track=:track AND v.body->'grammar' IS NOT NULL
        AND v.approval_policy='INDEPENDENT_REVIEW'
        AND EXISTS(SELECT FROM review r WHERE r.target_id=v.id AND r.decision='APPROVED' AND r.content_hash=v.content_hash)
        AND s.allowed_uses @> '["DISPLAY"]'::jsonb AND
        """
            + ContentStore.RIGHTS
            + " ORDER BY v.created_at DESC,v.id LIMIT 100",
        Map.of("track", track));
  }
}
