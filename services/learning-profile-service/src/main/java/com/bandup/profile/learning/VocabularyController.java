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

  VocabularyController(
      AdaptiveStore store,
      ServiceHttp http,
      @Value("${ASSESSMENT_URL:http://assessment-service:8084}") String assessment) {
    this.store = store;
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
    return store.tx.execute(tx -> {
      int created =
          store
              .db
              .sql(
                  "INSERT INTO vocabulary_card(owner_id,lemma,sense,language,context,evaluation_id,content_version_id) VALUES(:owner,:lemma,:sense,'en',:context,:evaluation,:version) ON CONFLICT DO NOTHING")
              .params(args)
              .update();
      UUID id =
          store
              .db
              .sql(
                  "SELECT id FROM vocabulary_card WHERE owner_id=:owner AND lemma=:lemma AND sense=:sense AND language='en'")
              .params(args)
              .query(UUID.class)
              .single();
      return Map.of("id", id, "created", created == 1);
    });
  }

  @GetMapping
  Map<String, Object> list(
      @AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID cursor) {
    var args = new HashMap<String, Object>();
    args.put("owner", jwt.getSubject());
    if (cursor != null) args.put("cursor", cursor);
    var rows =
        store.rows(
            "SELECT jsonb_build_object('id',id,'lemma',lemma,'sense',sense,'context',context,'language',language,'contentVersionId',content_version_id)::text FROM vocabulary_card WHERE owner_id=:owner "
                + (cursor == null ? "" : "AND id>:cursor ")
                + "ORDER BY id LIMIT 51",
            args);
    var page = new LinkedHashMap<String, Object>();
    page.put("items", rows.subList(0, Math.min(50, rows.size())));
    page.put("nextCursor", rows.size() > 50 ? rows.get(49).get("id") : null);
    return page;
  }
}
