package com.bandup.content.curation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;

/** Existing wire contracts for content curation; independent of HTTP and persistence. */
public final class ContentRequests {
  private ContentRequests() {}

  public record SourceInput(
      @NotBlank @Size(max = 1000) String uri,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 200) String author,
      @NotEmpty @Size(max = 4)
          Set<@Pattern(regexp = "DISPLAY|TEACH|EMBED|GENERATE") String> allowedUses,
      @NotBlank @Size(max = 200) String license,
      @NotBlank @Size(max = 2000) String terms,
      @NotBlank @Size(max = 1000) String permissionRef,
      @NotBlank @Size(max = 1000) String attribution,
      @NotBlank @Size(max = 255) String reviewerId,
      Instant expiresAt) {}

  public record Command(
      @NotNull @PositiveOrZero Long expectedVersion, @NotBlank @Size(max = 2000) String reason) {}

  public record Decision(
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotNull Boolean approved,
      @NotBlank @Size(max = 2000) String evidence) {}

  public record Draft(
      @NotNull UUID sourceId,
      UUID itemId,
      @NotBlank @Size(max = 80) String skillId,
      @Pattern(regexp = "Academic|General Training") @NotNull String track,
      @Pattern(regexp = "WRITING_TASK_1|WRITING_TASK_2") @NotNull String type,
      @NotBlank @Size(max = 20) String language,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 1000) String objective,
      @NotBlank @Size(max = 30) String difficulty,
      @NotBlank @Size(max = 16000) String prompt,
      @Min(1) @Max(120) @NotNull Integer minutes,
      @Min(1) @Max(2000) @NotNull Integer minWords,
      @NotBlank @Size(max = 255) String reviewerId) {}

  public record Chunk(
      @NotBlank @Size(max = 200) String section, @NotBlank @Size(max = 8000) String text) {}

  public record Knowledge(
      @NotNull UUID sourceId,
      UUID documentId,
      @NotBlank @Size(max = 80) String skillId,
      @NotNull @Pattern(regexp = "Academic|General Training") String track,
      @NotBlank @Size(max = 20) String language,
      @NotBlank @Size(max = 200) String title,
      @NotBlank @Size(max = 1000) String objective,
      @NotBlank @Size(max = 255) String reviewerId,
      @NotEmpty @Size(max = 20) List<@Valid Chunk> chunks) {}
}
