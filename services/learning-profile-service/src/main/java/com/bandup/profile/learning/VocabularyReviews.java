package com.bandup.profile.learning;

import static com.bandup.profile.persistence.AdaptiveStore.error;

import com.bandup.profile.client.ServiceHttp;
import com.bandup.profile.persistence.AdaptiveStore;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class VocabularyReviews {
  private final AdaptiveStore store;
  private final ServiceHttp http;
  private final String content;

  VocabularyReviews(
      AdaptiveStore store,
      ServiceHttp http,
      @Value("${CONTENT_URL:http://content-service:8082}") String content) {
    this.store = store;
    this.http = http;
    this.content = content;
  }

  enum Rating {
    AGAIN,
    HARD,
    GOOD,
    EASY
  }

  record Schedule(int repetitions, int ease, int days) {
    Schedule rate(Rating rating) {
      int next = rating == Rating.AGAIN ? 0 : repetitions + 1;
      int adjustment =
          switch (rating) {
            case AGAIN -> -54;
            case HARD -> -14;
            case GOOD -> 0;
            case EASY -> 10;
          };
      int interval =
          switch (next) {
            case 0, 1 -> 1;
            case 2 -> rating == Rating.HARD ? 3 : 6;
            default ->
                (int)
                    Math.min(
                        36500, ((long) days * (rating == Rating.HARD ? 120 : ease) + 99) / 100);
          };
      return new Schedule(next, Math.max(130, ease + adjustment), interval);
    }
  }

  Map<String, Object> saveNote(String owner, VocabularyController.Note note) {
    String lemma = note.lemma().strip().toLowerCase(Locale.ROOT);
    if (lemma.length() > 80 || !note.context().toLowerCase(Locale.ROOT).contains(lemma))
      throw error(422, "VALIDATION_FAILED", "Include the word or phrase in your example.");
    var args =
        Map.of(
            "owner",
            owner,
            "origin",
            note.origin().name(),
            "lemma",
            lemma,
            "sense",
            note.sense().strip(),
            "context",
            note.context().strip(),
            "topic",
            Objects.toString(note.topic(), "").strip(),
            "ipa",
            Objects.toString(note.ipa(), "").strip(),
            "collocation",
            Objects.toString(note.collocation(), "").strip());
    return store.tx.execute(tx -> {
      store.lock(owner);
      return store.one(
          """
          WITH inserted AS (
            INSERT INTO vocabulary_card(owner_id,origin,lemma,sense,language,context,topic,ipa,collocation)
            VALUES(:owner,:origin,:lemma,:sense,'en',:context,:topic,:ipa,:collocation)
            ON CONFLICT DO NOTHING RETURNING id
          )
          SELECT jsonb_build_object('id',id,'created',true)::text FROM inserted
          UNION ALL
          SELECT jsonb_build_object('id',id,'created',false)::text FROM vocabulary_card
          WHERE owner_id=:owner AND lemma=:lemma AND sense=:sense AND language='en'
            AND retired_at IS NULL AND content_version_id IS NULL
          """,
          args);
    });
  }

  Map<String, Object> stats(String owner) {
    return store.one(
        """
        WITH cards AS (SELECT id,repetitions,due_at FROM vocabulary_card WHERE owner_id=:owner AND retired_at IS NULL),
        ratings AS (SELECT rating FROM srs_review_log JOIN cards ON cards.id=card_id)
        SELECT jsonb_build_object('total',count(*),'due',count(*) FILTER(WHERE due_at<=now()),
          'retained',count(*) FILTER(WHERE repetitions>=3),
          'reviews',(SELECT count(*) FROM ratings),'recalled',(SELECT count(*) FROM ratings WHERE rating IN ('GOOD','EASY')))::text
        FROM cards
        """,
        Map.of("owner", owner));
  }

  // Only send version IDs to Content. An incomplete lookup must never retire a card.
  private Set<String> inactive(List<Map<String, Object>> rows) {

    var ids =
        rows.stream()
            .map(r -> r.get("contentVersionId"))
            .filter(Objects::nonNull)
            .map(Object::toString)
            .distinct()
            .toList();
    if (ids.isEmpty()) return Set.of();
    var states = http.call("POST", content + "/internal/content/reading-availability", ids);
    var invalid = new HashSet<String>();
    for (var id : ids) {
      if (!(states.get(id) instanceof Boolean valid))
        throw error(503, "CONTENT_NOT_AVAILABLE", "Could not verify vocabulary sources.");
      if (!valid) invalid.add(id);
    }
    return invalid;
  }

  boolean keepExisting(String version, List<Map<String, Object>> existing) {
    var sources = new ArrayList<>(existing);
    sources.add(Map.of("contentVersionId", version));
    var retired = inactive(sources);
    if (retired.contains(version))
      throw error(409, "CONTENT_NOT_AVAILABLE", "This Reading version is no longer available.");
    return !existing.isEmpty() && retired.isEmpty();
  }

  void verifySource(Map<String, Object> card) {
    if (!inactive(List.of(card)).isEmpty())
      throw error(409, "CONTENT_NOT_AVAILABLE", "This Reading version is no longer available.");
  }

  List<Map<String, Object>> cards(String owner, UUID cursor, boolean due) {
    var args = new HashMap<String, Object>();
    args.put("owner", owner);
    if (cursor != null) args.put("cursor", cursor);
    for (int batch = 0; batch < 4; batch++) {
      var rows =
          store.rows(
              """
              SELECT jsonb_build_object('id',id,'lemma',lemma,'sense',sense,'context',context,'language',language,
               'origin',origin,'ipa',ipa,'collocation',collocation,'topic',topic,'repetitions',repetitions,
               'lastRating',(SELECT r.rating FROM srs_review_log r
                   WHERE r.card_id=vocabulary_card.id AND r.revision=vocabulary_card.revision),
               'contentVersionId',content_version_id,'revision',revision,'nextReviewAt',due_at,'intervalDays',interval_days)::text
              FROM vocabulary_card WHERE owner_id=:owner AND retired_at IS NULL
              """
                  + (cursor == null ? "" : " AND id>:cursor ")
                  + (due
                      ? " AND due_at<=now() ORDER BY due_at,id LIMIT 20"
                      : " ORDER BY id LIMIT 51"),
              args);
      var invalid = inactive(rows);
      for (var version : invalid)
        store
            .db
            .sql(
                "UPDATE vocabulary_card SET retired_at=now() WHERE owner_id=:owner AND content_version_id=:version AND retired_at IS NULL")
            .param("owner", owner)
            .param("version", UUID.fromString(version))
            .update();
      if (invalid.isEmpty()) return rows;
    }
    throw error(
        409, "CONTENT_NOT_AVAILABLE", "Some sources have retired. Reload the remaining cards.");
  }

  Map<String, Object> review(String owner, UUID id, UUID key, VocabularyController.Review request) {
    return store.command(
        owner,
        key,
        "vocabulary-review:" + id,
        request,
        () -> {
          var args = Map.of("owner", owner, "id", id);
          var card =
              store.one(
                  """
                  SELECT jsonb_build_object('contentVersionId',content_version_id,'revision',revision,'due',due_at<=now(),
                    'repetitions',repetitions,'ease',ease_hundredths,'days',interval_days)::text
                  FROM vocabulary_card WHERE owner_id=:owner AND id=:id AND retired_at IS NULL FOR UPDATE
                  """,
                  args);
          if (((Number) card.get("revision")).longValue() != request.expectedRevision()
              || !Boolean.TRUE.equals(card.get("due")))
            throw error(
                409, "PROFILE_VERSION_CONFLICT", "Reload your due cards before rating again.");
          verifySource(card);
          var next =
              new Schedule(
                      (int) card.get("repetitions"), (int) card.get("ease"), (int) card.get("days"))
                  .rate(Rating.valueOf(request.rating()));
          return store.one(
              """
              WITH saved AS (
                UPDATE vocabulary_card SET revision=revision+1,repetitions=:reps,ease_hundredths=:ease,
                  interval_days=:days,due_at=now()+make_interval(hours=>:hours)
                WHERE id=:id AND owner_id=:owner RETURNING *
              )
              INSERT INTO srs_review_log(card_id,revision,rating,scheduler,reviewed_at,interval_days,next_review_at)
              SELECT id,revision,:rating,'sm2-v2',now(),interval_days,due_at FROM saved
              RETURNING jsonb_build_object('id',card_id,'revision',revision,'rating',rating,'scheduler',scheduler,
                'nextReviewAt',next_review_at,'intervalDays',interval_days)::text
              """,
              Map.of(
                  "owner",
                  owner,
                  "id",
                  id,
                  "reps",
                  next.repetitions(),
                  "ease",
                  next.ease(),
                  "days",
                  next.days(),
                  "hours",
                  next.days() * 24,
                  "rating",
                  request.rating()));
        });
  }
}
