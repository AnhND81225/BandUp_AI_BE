package com.bandup.content.bank;

import static com.bandup.content.persistence.ContentStore.problem;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;

record Reading(
    @NotBlank @Size(max = 16000) String passage,
    @NotEmpty @Size(max = 30) Map<String, @NotNull @Valid Evidence> evidence,
    @NotEmpty @Size(max = 40) List<@NotNull @Valid Word> vocabulary) {
  record Evidence(
      @NotBlank @Size(max = 500) String quote,
      @NotNull @Pattern(regexp = "PARAPHRASE|DISTRACTOR") String kind) {}

  record Word(
      @NotBlank @Size(max = 80) String lemma,
      @NotBlank @Size(max = 200) String sense,
      @NotBlank @Size(max = 500) String context,
      @Size(max = 80) String topic,
      @Size(max = 100) String ipa,
      @Size(max = 160) String collocation) {}

  void verify(List<BankService.Item> questions) {
    if (evidence.size() != questions.size()) throw invalid();
    for (var q : questions) {
      var span = evidence.get(q.id());
      if (!"reading".equals(q.skillId())
          || span == null
          || !passage.contains(span.quote())
          || passage.indexOf(span.quote()) != passage.lastIndexOf(span.quote())
          || q.choices().stream().map(v -> v.strip().toLowerCase(Locale.ROOT)).distinct().count()
              != q.choices().size()) throw invalid();
    }
    for (var word : vocabulary) {
      if (!passage.contains(word.context())
          || !word.context()
              .toLowerCase(Locale.ROOT)
              .contains(word.lemma().strip().toLowerCase(Locale.ROOT))) throw invalid();
    }
  }

  private static RuntimeException invalid() {
    return problem(
        422,
        "VALIDATION_FAILED",
        "Check Reading choices, unique evidence quotes and vocabulary in the passage.");
  }
}
