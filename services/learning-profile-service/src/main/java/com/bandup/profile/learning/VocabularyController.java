package com.bandup.profile.learning;

import com.bandup.profile.client.ServiceHttp;
import com.bandup.profile.exception.ProfileProblem;
import com.bandup.profile.persistence.AdaptiveStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/profile/vocabulary")
@PreAuthorize("hasRole('LEARNER')")
class VocabularyController {
  private final AdaptiveStore store;
  private final ServiceHttp http;
  private final String assessment;
  private final VocabularyReviews reviews;

  VocabularyController(
      AdaptiveStore store,
      VocabularyReviews reviews,
      ServiceHttp http,
      @Value("${ASSESSMENT_URL:http://assessment-service:8084}") String assessment) {
    this.store = store;
    this.reviews = reviews;
    this.http = http;
    this.assessment = assessment;
  }

  record Save(@NotNull UUID evaluationId, @NotNull @Min(0) @Max(39) Integer index) {}

  @PostMapping
  Map<String, Object> save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Save input) {
    String owner = jwt.getSubject();
    var projection =
        store.json.valueToTree(
            http.get(
                assessment
                    + "/internal/assessments/"
                    + input.evaluationId()
                    + "/projection?ownerId="
                    + ServiceHttp.encode(owner)));
    var context = projection.path("context");
    var word = projection.path("feedback").path("vocabulary").path(input.index());
    if (!owner.equals(projection.path("owner_id").asString(""))
        || !input.evaluationId().toString().equals(projection.path("id").asString(""))
        || !"COMPLETED".equals(projection.path("status").asString(""))
        || !"READING".equals(context.path("contentType").asString(""))
        || !word.isObject())
      throw new ProfileProblem(
          HttpStatus.NOT_FOUND,
          "RESOURCE_NOT_FOUND",
          "Select vocabulary from your completed Reading review.",
          null);
    var args =
        Map.of(
            "owner",
            owner,
            "lemma",
            word.path("lemma").asString().strip().toLowerCase(Locale.ROOT),
            "sense",
            word.path("sense").asString().strip(),
            "context",
            word.path("context").asString(),
            "evaluation",
            input.evaluationId(),
            "version",
            UUID.fromString(context.path("contentVersionId").asString()));
    var fields = new HashMap<String, Object>(args);
    for (String name : List.of("topic", "ipa", "collocation"))
      fields.put(name, word.path(name).asString(""));
    return store.tx.execute(tx -> {
      store.lock(owner);
      var existing =
          store.rows(
              "SELECT jsonb_build_object('id',id,'contentVersionId',content_version_id)::text FROM vocabulary_card WHERE owner_id=:owner AND lemma=:lemma AND sense=:sense AND language='en' AND retired_at IS NULL AND content_version_id IS NOT NULL FOR UPDATE",
              args);
      if (reviews.keepExisting(args.get("version").toString(), existing))
        return Map.of("id", existing.getFirst().get("id"), "created", false);
      if (!existing.isEmpty())
        store
            .db
            .sql(
                "UPDATE vocabulary_card SET retired_at=now() WHERE owner_id=:owner AND id=:id AND retired_at IS NULL")
            .param("owner", owner)
            .param("id", UUID.fromString(existing.getFirst().get("id").toString()))
            .update();
      var id =
          store
              .db
              .sql(
                  "INSERT INTO vocabulary_card(owner_id,lemma,sense,language,context,evaluation_id,content_version_id,topic,ipa,collocation) VALUES(:owner,:lemma,:sense,'en',:context,:evaluation,:version,:topic,:ipa,:collocation) RETURNING id")
              .params(fields)
              .query(UUID.class)
              .single();
      return Map.of("id", id, "created", true);
    });
  }

  enum Origin {
    READING,
    LISTENING,
    SPEAKING,
    WRITING
  }

  record Note(
      @NotNull Origin origin,
      @NotBlank @Size(max = 80) String lemma,
      @NotBlank @Size(max = 200) String sense,
      @NotBlank @Size(max = 500) String context,
      @Size(max = 80) String topic,
      @Size(max = 100) String ipa,
      @Size(max = 160) String collocation) {}

  @PostMapping("/notes")
  Map<String, Object> note(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Note note) {
    return reviews.saveNote(jwt.getSubject(), note);
  }

  @GetMapping("/stats")
  Map<String, Object> stats(@AuthenticationPrincipal Jwt jwt) {
    return reviews.stats(jwt.getSubject());
  }

  @GetMapping
  Map<String, Object> list(
      @AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID cursor) {
    var rows = reviews.cards(jwt.getSubject(), cursor, false);
    var page = new LinkedHashMap<String, Object>();
    page.put("items", rows.subList(0, Math.min(50, rows.size())));
    page.put("nextCursor", rows.size() > 50 ? rows.get(49).get("id") : null);
    return page;
  }

  record Review(
      @NotNull @PositiveOrZero Long expectedRevision,
      @NotNull @Pattern(regexp = "AGAIN|HARD|GOOD|EASY") String rating) {}

  @GetMapping("/due")
  Map<String, Object> due(@AuthenticationPrincipal Jwt jwt) {
    return Map.of("items", reviews.cards(jwt.getSubject(), null, true));
  }

  @PostMapping("/{id}/review")
  Map<String, Object> review(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Review request) {
    return reviews.review(jwt.getSubject(), id, key, request);
  }
}
