package com.bandup.profile.preferences;

import com.bandup.profile.exception.ProfileProblem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/profile")
@PreAuthorize("hasRole('LEARNER')")
class ProfileController {
  private final JdbcClient db;
  private final tools.jackson.databind.ObjectMapper mapper;

  ProfileController(JdbcClient db, tools.jackson.databind.ObjectMapper mapper) {
    this.db = db;
    this.mapper = mapper;
  }

  @GetMapping({"/me", "/preferences"})
  @Transactional
  Map<String, Object> get(@AuthenticationPrincipal Jwt jwt) {
    String owner = jwt.getSubject();
    var existing = find(owner);
    org.slf4j.LoggerFactory.getLogger(ProfileController.class).info("Profile preferences read");
    if (existing.isPresent()) return existing.get();
    // A concurrent first visit may win the insert. Read its committed row in either case.
    createIfMissing(owner);
    return read(owner);
  }

  record Language(@NotNull @Pattern(regexp = "en|vi") String preferredLanguage) {}

  // Language is independent of study preferences and never invalidates an assigned lesson.
  @PatchMapping("/language")
  @Transactional
  Language language(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Language choice) {
    ensure(jwt.getSubject());
    db.sql(
            "UPDATE learner_preference SET preferred_language=:language, updated_at=now() WHERE owner_id=:owner")
        .param("language", choice.preferredLanguage())
        .param("owner", jwt.getSubject())
        .update();
    return choice;
  }

  // PATCH accepts a complete preference revision; explicit null clears optional fields.
  record Preferences(
      @NotBlank @Size(max = 80) String name,
      @NotBlank @Size(max = 30) String examTrack,
      @NotNull @DecimalMin("0") @DecimalMax("9") Double targetBand,
      @DecimalMin("0") @DecimalMax("9") Double officialScore,
      LocalDate examDate,
      @NotBlank @Size(max = 80) String timezone,
      @Min(5) @Max(60) int dailyMinutes,
      @NotNull @Size(max = 20) List<@NotBlank @Size(max = 80) String> interests,
      @Size(max = 80) String currentLevel,
      @NotNull @PositiveOrZero Long expectedRevision) {}

  @PatchMapping("/preferences")
  @Transactional
  Map<String, Object> update(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Preferences p) {
    String owner = jwt.getSubject();
    ensure(owner);
    var previous = read(owner);
    validate(
        p,
        previous.get("examDate") == null
            ? null
            : LocalDate.parse(previous.get("examDate").toString()));
    int changed =
        db.sql(
                """
                UPDATE learner_preference SET name=:name, exam_track=:track, target_band=:target,
                  official_score=:official, exam_date=:date, timezone=:zone, daily_minutes=:minutes,
                  interests=CAST(:interests AS jsonb), current_level=:level, revision=revision+1, updated_at=now()
                WHERE owner_id=:owner AND revision=:revision
                """)
            .param("name", p.name().trim())
            .param("track", p.examTrack())
            .param("target", p.targetBand())
            .param("official", p.officialScore())
            .param("date", p.examDate())
            .param("zone", p.timezone())
            .param("minutes", p.dailyMinutes())
            .param("interests", json(p.interests()))
            .param("level", p.currentLevel() == null ? "Not sure yet" : p.currentLevel())
            .param("owner", owner)
            .param("revision", p.expectedRevision())
            .update();
    if (changed == 0)
      throw new ProfileProblem(
          HttpStatus.CONFLICT,
          "PROFILE_REVISION_CONFLICT",
          "Your settings changed in another session. Reload the latest preferences before saving.",
          null);
    return read(owner);
  }

  @PostMapping("/onboarding/complete")
  @Transactional
  Map<String, Object> complete(@AuthenticationPrincipal Jwt jwt) {
    ensure(jwt.getSubject());
    var p = read(jwt.getSubject());
    if (((String) p.get("name")).isBlank())
      throw new ProfileProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "VALIDATION_FAILED",
          "Enter your name and save preferences before completing onboarding.",
          "name");
    db.sql(
            "UPDATE learner_preference SET onboarding_completed_at=now(), revision=revision+1, updated_at=now() WHERE owner_id=:owner AND onboarding_completed_at IS NULL")
        .param("owner", jwt.getSubject())
        .update();
    return read(jwt.getSubject());
  }

  @PostMapping("/onboarding/skip")
  @Transactional
  Map<String, Object> skip(@AuthenticationPrincipal Jwt jwt) {
    ensure(jwt.getSubject());
    db.sql(
            "UPDATE learner_preference SET onboarding_skipped_at=now(), revision=revision+1, updated_at=now() WHERE owner_id=:owner AND onboarding_completed_at IS NULL AND onboarding_skipped_at IS NULL")
        .param("owner", jwt.getSubject())
        .update();
    return read(jwt.getSubject());
  }

  record LegacyImport(
      @NotBlank @Pattern(regexp = "bandup_profile") String source,
      @NotNull @Min(1) @Max(1) Integer schemaVersion,
      @NotNull @AssertTrue Boolean consent,
      @NotNull @Valid Preferences preferences) {}

  @PostMapping("/imports")
  @Transactional
  Map<String, Object> importLegacy(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody LegacyImport input) {
    String owner = jwt.getSubject();
    ensure(owner);
    // One consented import per owner/source/schema. Row lock serializes concurrent imports and
    // edits.
    if (db.sql(
                "SELECT count(*) FROM profile_import WHERE owner_id=:owner AND source=:source AND schema_version=:version")
            .param("owner", owner)
            .param("source", input.source())
            .param("version", input.schemaVersion())
            .query(Long.class)
            .single()
        > 0) return read(owner);
    update(jwt, input.preferences());
    db.sql(
            "INSERT INTO profile_import(owner_id,source,schema_version) VALUES (:owner,:source,:version)")
        .param("owner", owner)
        .param("source", input.source())
        .param("version", input.schemaVersion())
        .update();
    return read(owner);
  }

  private void createIfMissing(String owner) {
    db.sql("INSERT INTO learner_preference(owner_id) VALUES (:owner) ON CONFLICT DO NOTHING")
        .param("owner", owner)
        .update();
  }

  private void ensure(String owner) {
    createIfMissing(owner);
    db.sql("SELECT owner_id FROM learner_preference WHERE owner_id=:owner FOR UPDATE")
        .param("owner", owner)
        .query(String.class)
        .single();
  }

  private Map<String, Object> read(String owner) {
    return find(owner).orElseThrow();
  }

  private java.util.Optional<Map<String, Object>> find(String owner) {
    var rows =
        db.sql(
                """
                SELECT owner_id AS "ownerId", preferred_language AS "preferredLanguage", name, exam_track AS "examTrack", target_band AS "targetBand",
                official_score AS "officialScore", exam_date::text AS "examDate", timezone, daily_minutes AS "dailyMinutes",
                interests::text AS interests, current_level AS "currentLevel", revision, onboarding_completed_at AS "onboardingCompletedAt", onboarding_skipped_at AS "onboardingSkippedAt",
                CASE WHEN onboarding_completed_at IS NULL THEN 'INCOMPLETE' ELSE 'COMPLETED' END AS "onboardingStatus"
                FROM learner_preference WHERE owner_id=:owner
                """)
            .param("owner", owner)
            .query()
            .listOfRows();
    if (rows.isEmpty()) return java.util.Optional.empty();
    var p = rows.getFirst();
    try {
      p.put("interests", mapper.readValue((String) p.get("interests"), List.class));
    } catch (tools.jackson.core.JacksonException e) {
      throw new IllegalStateException("Invalid persisted preferences", e);
    }
    LocalDate date = p.get("examDate") == null ? null : LocalDate.parse((String) p.get("examDate"));
    LocalDate today = LocalDate.now(ZoneId.of((String) p.get("timezone")));
    p.put(
        "examDateStatus",
        date == null ? "NOT_BOOKED" : date.isBefore(today) ? "EXPIRED" : "SCHEDULED");
    p.put(
        "daysUntilExam",
        date == null ? 0 : Math.max(0, java.time.temporal.ChronoUnit.DAYS.between(today, date)));
    return java.util.Optional.of(p);
  }

  static void validate(Preferences p, LocalDate previousDate) {
    try {
      ZoneId.of(p.timezone());
    } catch (java.time.DateTimeException ex) {
      throw new ProfileProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "VALIDATION_FAILED",
          "Choose a valid timezone before saving.",
          "timezone");
    }
    if (!List.of("Academic", "General Training").contains(p.examTrack()))
      throw new ProfileProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "VALIDATION_FAILED",
          "Choose Academic or General Training.",
          "examTrack");
    if (!List.of(5, 15, 30, 60).contains(p.dailyMinutes()))
      throw new ProfileProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "VALIDATION_FAILED",
          "Choose 5, 15, 30 or 60 study minutes.",
          "dailyMinutes");
    if (p.targetBand() * 2 != Math.rint(p.targetBand() * 2))
      throw new ProfileProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "PROFILE_TARGET_BAND_INVALID",
          "Enter a target band from 0 to 9 in half-band steps.",
          "targetBand");
    if (p.officialScore() != null && p.officialScore() * 2 != Math.rint(p.officialScore() * 2))
      throw new ProfileProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "VALIDATION_FAILED",
          "Enter a self-reported score in half-band steps, or leave it empty.",
          "officialScore");
    if (p.examDate() != null
        && !p.examDate().equals(previousDate)
        && p.examDate().isBefore(LocalDate.now(ZoneId.of(p.timezone()))))
      throw new ProfileProblem(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "PROFILE_EXAM_DATE_INVALID",
          "Choose today or a future date, or select Not booked.",
          "examDate");
  }

  private String json(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (tools.jackson.core.JacksonException e) {
      throw new IllegalArgumentException(e);
    }
  }
}
